package com.droidscan.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.droidscan.DroidScanApp
import com.droidscan.analysis.Analysis
import com.droidscan.analysis.Analyzer
import com.droidscan.data.*
import com.droidscan.data.db.DiagnosisEntity
import com.droidscan.data.db.EquipmentWithStats
import com.droidscan.data.db.RepairStatusEntity
import com.droidscan.data.db.TestResultEntity
import com.droidscan.i18n.Lang
import com.droidscan.report.ShareTarget
import com.droidscan.tests.PhysicalTests
import com.droidscan.tests.TestDef
import com.droidscan.tests.TestStatus
import com.droidscan.transport.AgentInstaller
import com.droidscan.transport.AgentServer
import com.droidscan.transport.BleKeyboard
import com.droidscan.transport.HidPhase
import com.droidscan.transport.KbLayout
import com.droidscan.transport.KeyboardLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class Loaded(val entity: DiagnosisEntity, val diag: Diagnosis, val analysis: Analysis, val tests: List<TestResultEntity>)
data class LiveTest(val running: Boolean = false, val message: String? = null, val data: JSONObject? = null)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val a = app as DroidScanApp
    val repo = a.repo
    val usb = a.usb.state
    val agentAlive = a.server.agentAlive
    val agentSession = a.server.agentSession
    val serverRunning = a.server.running
    val settings = a.settings.state
    val draft = repo.draft
    val ingested = repo.ingested
    val lang: Lang get() = Lang.resolve(settings.value.language)

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toast: SharedFlow<String> = _toast

    // --------------------------------------------------------------- pruebas físicas
    private val _live = MutableStateFlow<Map<String, LiveTest>>(emptyMap())
    val live: StateFlow<Map<String, LiveTest>> = _live
    private val pending = mutableMapOf<String, Pair<String, Boolean>>()     // requestId -> (testId, esReferencia)
    private val usbBaseline = mutableMapOf<String, Set<String>>()            // diagnosisId -> ids
    private var activeDiagnosis: String? = null
    private var testsPageOpened = false
    private val webToTest = mapOf("screen" to "screen", "keyboard" to "keyboard", "mouse" to "mouse", "touch" to "touch", "audio" to "speakers")

    init {
        viewModelScope.launch {
            a.server.results.collect { r ->
                val (testId, isBaseline) = pending.remove(r.requestId) ?: return@collect
                val diag = activeDiagnosis ?: return@collect
                if (testId == "usb" && isBaseline && r.ok) {
                    val devs = r.data?.optJSONArray("devices")
                    usbBaseline[diag] = (0 until (devs?.length() ?: 0)).map { devs!!.getJSONObject(it).optString("id") }.toSet()
                }
                val (sugg, note) = PhysicalTests.suggest(testId, r.data, r.ok, r.message, if (testId == "usb" && !isBaseline) usbBaseline[diag] else null)
                setLive(testId, LiveTest(false, note.ifBlank { r.message }, r.data))
                if (sugg != null) save(diag, testId, sugg, note, r.data?.toString() ?: "{}")
            }
        }
        viewModelScope.launch {
            a.server.webResults.collect { w ->
                val testId = webToTest[w.test] ?: return@collect
                val diag = activeDiagnosis ?: return@collect
                val sugg = w.suggested?.let { TestStatus.of(it) }?.takeIf { it != TestStatus.PENDING }
                val note = metricsNote(w.test, w.metrics)
                setLive(testId, LiveTest(false, note, w.metrics))
                if (sugg != null) save(diag, testId, sugg, note, w.metrics.toString())
            }
        }
    }

    private fun metricsNote(test: String, m: JSONObject): String = when (test) {
        "keyboard" -> "${m.optInt("pressed")}/${m.optInt("total")} " + lang.t("teclas", "keys") + (m.optJSONArray("missing")?.takeIf { it.length() > 0 }?.let { a -> " · " + lang.t("faltan", "missing") + ": " + (0 until minOf(a.length(), 12)).joinToString { a.getString(it) } } ?: "")
        "mouse" -> listOf("left", "right", "middle", "dbl", "wheel").filter { m.optBoolean(it) }.joinToString() + " · ${m.optInt("dist")} px"
        "touch" -> if (!m.optBoolean("supported")) lang.t("Sin pantalla táctil", "No touchscreen") else "${m.optInt("cellsTouched")}/${m.optInt("cells")} " + lang.t("celdas", "cells")
        "screen" -> "${m.optInt("colorsShown")}/${m.optInt("total")} " + lang.t("patrones mostrados", "patterns shown") + " · ${m.optString("resolution")}"
        "audio" -> "L ${m.optInt("left")} · R ${m.optInt("right")} · sweep ${m.optInt("sweep")}"
        else -> m.toString()
    }

    private fun setLive(id: String, t: LiveTest) { _live.value = _live.value + (id to t) }

    fun enterTests(diagnosisId: String) { if (activeDiagnosis != diagnosisId) { _live.value = emptyMap(); testsPageOpened = false }; activeDiagnosis = diagnosisId }

    fun runTest(def: TestDef, baseline: Boolean = false) {
        if (!agentAlive.value) { _toast.tryEmit(lang.t("El agente no está conectado por Anclaje USB", "Agent is not connected via USB tethering")); return }
        def.webTest?.let { a.server.webTest.value = it
            if (!testsPageOpened) { a.server.send("open_tests"); testsPageOpened = true } }
        def.agentCmd?.let { cmd ->
            val args = when (cmd) { "charger_watch", "cpu_stress" -> JSONObject().put("seconds", 30); "battery_runtime" -> JSONObject().put("seconds", 180); else -> null }
            pending[a.server.send(cmd, args)] = def.id to baseline
        }
        setLive(def.id, LiveTest(running = def.agentCmd != null, message = def.how(lang)))
    }
    fun reopenTestsPage() { if (agentAlive.value) a.server.send("open_tests") }

    fun save(diagnosisId: String, testId: String, status: TestStatus, note: String, metrics: String = "{}") = viewModelScope.launch {
        val old = repo.tests(diagnosisId).firstOrNull { it.testId == testId }
        repo.saveTest(TestResultEntity(diagnosisId, testId, status.name, note, if (metrics == "{}" && old != null) old.metrics else metrics, System.currentTimeMillis()))
    }
    fun markNotApplicable(diagnosisId: String, d: Diagnosis?) = viewModelScope.launch {
        val existing = repo.tests(diagnosisId).associateBy { it.testId }
        PhysicalTests.all.filter { PhysicalTests.notApplicable(it.id, d) && existing[it.id] == null }
            .forEach { repo.saveTest(TestResultEntity(diagnosisId, it.id, TestStatus.NOT_AVAILABLE.name, lang.t("Componente no presente", "Component not present"), "{}", System.currentTimeMillis())) }
        if (d != null && !d.elevated) existing["sfc"] ?: repo.saveTest(TestResultEntity(diagnosisId, "sfc", TestStatus.RESTRICTED.name, lang.t("Requiere administrador", "Requires administrator"), "{}", System.currentTimeMillis()))
    }

    fun rescan() { if (agentAlive.value) a.server.send("rescan") }
    fun finishAgent() { if (agentAlive.value) a.server.send("finish") }

    // --------------------------------------------------------------- resultados
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeLoaded(id: String): Flow<Loaded?> = repo.observe(id).combine(repo.observeTests(id)) { e, t -> e to t }
        .mapLatest { (e, t) -> e?.let { runCatching { val d = DiagnosisParser.parse(it.rawJson); Loaded(it, d, Analyzer(lang).analyze(d, t), t) }.getOrNull() } }
        .flowOn(Dispatchers.Default)

    fun updateMeta(id: String, client: String, tech: String, order: String, obs: String) = viewModelScope.launch { repo.updateMeta(id, client, tech, order, obs) }

    private fun export(kind: String, id: String, then: (Uri) -> Unit) = viewModelScope.launch {
        val uri = withContext(Dispatchers.IO) { runCatching { when (kind) { "pdf" -> repo.exportPdf(id); "json" -> repo.exportJson(id); else -> repo.exportCsv(id) } }.getOrNull() }
        if (uri == null) _toast.tryEmit(lang.t("No se pudo guardar el archivo", "Could not save the file"))
        else { _toast.tryEmit(lang.t("Guardado en ", "Saved to ") + AgentInstaller.REPORT_DIR); then(uri) }
    }
    private fun mime(kind: String) = when (kind) { "pdf" -> "application/pdf"; "json" -> "application/json"; else -> "text/csv" }
    fun exportAndOpen(kind: String, id: String) = export(kind, id) { repo.export.open(it, mime(kind)) }
    fun exportAndShare(kind: String, id: String, target: ShareTarget) = export(kind, id) { repo.export.share(it, mime(kind), target, "DroidScan $id") }

    // --------------------------------------------------------------- ajustes
    fun updateSettings(block: (AppSettings) -> AppSettings) = a.settings.update(block)
    fun setLogo(uri: Uri?) = viewModelScope.launch(Dispatchers.IO) { a.settings.setLogo(uri) }
    fun reinstallAgent() = viewModelScope.launch(Dispatchers.IO) {
        val ok = a.installer.install(force = true)
        _toast.tryEmit(if (ok) lang.t("Agente copiado a ", "Agent copied to ") + AgentInstaller.AGENT_DIR else lang.t("No se pudo copiar el agente", "Could not copy the agent"))
    }
    fun setInbox(uri: Uri) {
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        a.settings.update { it.copy(inboxTreeUri = uri.toString()) }
    }
    fun setDraft(d: Draft) { draft.value = d }

    // --------------------------------------------------------------- historial
    val query = MutableStateFlow("")
    @OptIn(ExperimentalCoroutinesApi::class)
    val history: StateFlow<List<DiagnosisEntity>> = query.flatMapLatest { repo.observeAll(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun delete(id: String) = viewModelScope.launch { repo.delete(id) }

    // --------------------------------------------------------------- fichas de equipo
    @OptIn(ExperimentalCoroutinesApi::class)
    val equipment: StateFlow<List<EquipmentWithStats>> = query.flatMapLatest { repo.observeEquipment(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun observeEquipmentOne(key: String) = repo.observeEquipmentOne(key)
    fun observeVisits(key: String) = repo.observeVisits(key)
    fun updateEquipmentNotes(key: String, notes: String) = viewModelScope.launch { repo.updateEquipmentNotes(key, notes) }
    suspend fun returnInfo(id: String): ReturnInfo? = withContext(Dispatchers.IO) { repo.returnInfo(id) }
    suspend fun loadOnce(id: String): Loaded? = withContext(Dispatchers.Default) { repo.load(id)?.let { (e, d, an) -> Loaded(e, d, an, repo.tests(id)) } }

    // --------------------------------------------------------------- qué reparar
    fun observeRepairs(id: String) = repo.observeRepairs(id)
    fun setRepair(id: String, findingKey: String, done: Boolean) = viewModelScope.launch { repo.setRepair(id, findingKey, done) }

    // --------------------------------------------------------------- modo automático (teclado Bluetooth)
    val ble = a.bleKeyboard
    val bleState = ble.state
    fun bleAvailable() = ble.available()
    fun bleHasPermission() = ble.hasPermission()
    fun bleBondedDevices() = ble.bondedDevices()
    fun bleConnect(device: android.bluetooth.BluetoothDevice) = ble.connect(device)
    fun bleDisconnect() = ble.disconnect()

    /** Comando que abre PowerShell oculto, descarga el agente desde el propio teléfono por el cable y lo ejecuta. */
    fun buildAgentCommand(): String? {
        val ip = usb.value.tetherIp ?: return null
        return "powershell -w hidden -c iwr http://$ip:${AgentServer.PORT}/agent/DroidScan.cmd -o \$env:TEMP\\ds.cmd;saps \$env:TEMP\\ds.cmd"
    }
    fun bleUnsupportedChars(layout: KbLayout): List<Char> = buildAgentCommand()?.let { KeyboardLayout.unsupportedChars(layout, it) } ?: emptyList()

    fun bleRunCommand(layout: KbLayout) = viewModelScope.launch {
        val cmd = buildAgentCommand() ?: run { _toast.tryEmit(lang.t("Active el Anclaje USB primero", "Turn on USB tethering first")); return@launch }
        ble.typeRunCommand(cmd, layout) { }
    }
}
