package com.droidscan.data

import android.net.Uri
import com.droidscan.analysis.Analysis
import com.droidscan.analysis.Analyzer
import com.droidscan.analysis.Fmt
import com.droidscan.data.db.AppDatabase
import com.droidscan.data.db.DiagnosisEntity
import com.droidscan.data.db.EquipmentEntity
import com.droidscan.data.db.RepairStatusEntity
import com.droidscan.data.db.TestResultEntity
import com.droidscan.i18n.Lang
import com.droidscan.report.ExportManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow

data class Draft(val client: String = "", val technician: String = "", val order: String = "")
data class Ingested(val id: String, val transport: String, val pdf: Uri?, val error: String? = null)
/** Información de un equipo que ya fue atendido antes. */
data class ReturnInfo(val equipmentKey: String, val previousVisits: Int, val lastDate: Long, val lastScore: Int?, val lastClient: String, val lastOrder: String)

class Repository(private val db: AppDatabase, private val settings: SettingsStore, val export: ExportManager) {
    private val dao = db.dao()
    val draft = MutableStateFlow(Draft())
    private val _ingested = MutableSharedFlow<Ingested>(extraBufferCapacity = 4)
    val ingested: SharedFlow<Ingested> = _ingested
    val lang get() = Lang.resolve(settings.state.value.language)

    fun observeAll(q: String): Flow<List<DiagnosisEntity>> = if (q.isBlank()) dao.observeAll() else dao.search(q.trim())
    fun observe(id: String) = dao.observe(id)
    fun observeTests(id: String) = dao.observeTests(id)
    fun observeEquipment(q: String) = dao.observeEquipment(q.trim())
    fun observeEquipmentOne(key: String) = dao.observeEquipmentOne(key)
    fun observeVisits(key: String) = dao.observeVisits(key)
    suspend fun updateEquipmentNotes(key: String, notes: String) = dao.updateEquipmentNotes(key, notes)
    suspend fun get(id: String) = dao.get(id)
    suspend fun tests(id: String) = dao.tests(id)
    suspend fun delete(id: String) { dao.deleteTests(id); dao.delete(id) }

    // --------------------------------------------------------------- qué reparar
    fun observeRepairs(id: String) = dao.observeRepairs(id)
    suspend fun setRepair(id: String, findingKey: String, done: Boolean) = dao.upsertRepair(RepairStatusEntity(id, findingKey, done, updatedAt = System.currentTimeMillis()))
    private suspend fun repairMap(id: String): Map<String, Boolean> = dao.repairs(id).associate { it.findingKey to it.done }

    private fun summary(d: Diagnosis): String = listOfNotNull(
        d.cpu?.name, Fmt.gb(d.memory?.installedBytes ?: d.memory?.totalBytes)?.let { "$it RAM" },
        d.disks.joinToString(" + ") { listOfNotNull(it.mediaType?.takeIf { m -> m != "Unspecified" }, Fmt.diskSize(it.sizeBytes)).joinToString(" ") }.ifBlank { null }
    ).joinToString(" · ")

    private suspend fun touchEquipment(key: String, d: Diagnosis, seenAt: Long) {
        val old = dao.getEquipment(key)
        val i = d.identity
        dao.upsertEquipment(EquipmentEntity(key, i.manufacturer ?: old?.manufacturer ?: "", i.model ?: old?.model ?: "", i.serial ?: old?.serial ?: "",
            summary(d), old?.notes ?: "", minOf(old?.firstSeen ?: seenAt, seenAt), maxOf(old?.lastSeen ?: seenAt, seenAt)))
    }

    /** Procesa un JSON del agente (HTTP o MTP), lo asocia a la ficha del equipo, calcula el Health Score y genera el PDF. */
    suspend fun ingest(json: String, transport: String) {
        val d = try { DiagnosisParser.parse(json) } catch (e: Exception) { _ingested.emit(Ingested("", transport, null, e.message)); return }
        val key = EquipmentKey.of(d.identity)
        val existing = dao.get(d.sessionId)
        val prev = dao.previousVisit(key, d.sessionId)
        val tests = dao.tests(d.sessionId)
        val a = Analyzer(lang).analyze(d, tests)
        val dr = draft.value
        val now = System.currentTimeMillis()
        val e = DiagnosisEntity(
            id = d.sessionId, createdAt = existing?.createdAt ?: now,
            manufacturer = d.identity.manufacturer ?: "", model = d.identity.model ?: "", serial = d.identity.serial ?: "",
            computerName = d.identity.computerName ?: "",
            clientName = existing?.clientName ?: dr.client.ifBlank { prev?.clientName ?: "" },
            technicianName = existing?.technicianName ?: dr.technician.ifBlank { settings.state.value.technicianName },
            orderNumber = existing?.orderNumber ?: dr.order, observations = existing?.observations ?: "",
            healthScore = a.score, coverage = a.coverage, rating = a.rating.name, criticalCount = a.critical.size,
            transport = transport, elevated = d.elevated, rawJson = json, lastPdfUri = existing?.lastPdfUri, equipmentKey = key
        )
        touchEquipment(key, d, e.createdAt)
        dao.upsert(e)
        val pdf = if (settings.state.value.autoPdf) runCatching { export.pdf(e, d, a, tests, settings.state.value, lang, repairMap(e.id)) }.getOrNull() else null
        pdf?.let { dao.updatePdf(e.id, it.toString()) }
        _ingested.emit(Ingested(e.id, transport, pdf))
    }

    /** Asocia a fichas los diagnósticos creados antes de la versión 1.1. */
    suspend fun backfillEquipment() {
        for (e in dao.withoutEquipment()) {
            val d = runCatching { DiagnosisParser.parse(e.rawJson) }.getOrNull() ?: continue
            val key = EquipmentKey.of(d.identity)
            touchEquipment(key, d, e.createdAt)
            dao.setEquipmentKey(e.id, key)
        }
    }

    suspend fun returnInfo(id: String): ReturnInfo? {
        val e = dao.get(id) ?: return null
        if (e.equipmentKey.isBlank()) return null
        val prev = dao.previousVisit(e.equipmentKey, id) ?: return null
        return ReturnInfo(e.equipmentKey, dao.countOtherVisits(e.equipmentKey, id), prev.createdAt, prev.healthScore, prev.clientName, prev.orderNumber)
    }

    suspend fun load(id: String): Triple<DiagnosisEntity, Diagnosis, Analysis>? {
        val e = dao.get(id) ?: return null
        val d = DiagnosisParser.parse(e.rawJson)
        return Triple(e, d, Analyzer(lang).analyze(d, dao.tests(id)))
    }

    suspend fun saveTest(t: TestResultEntity) {
        dao.upsertTest(t)
        load(t.diagnosisId)?.let { (_, _, a) -> dao.updateScore(t.diagnosisId, a.score, a.coverage, a.rating.name, a.critical.size) }
    }

    suspend fun updateMeta(id: String, client: String, tech: String, order: String, obs: String) = dao.updateMeta(id, client, tech, order, obs)

    suspend fun exportPdf(id: String): Uri? { val (e, d, a) = load(id) ?: return null
        return export.pdf(e, d, a, dao.tests(id), settings.state.value, lang, repairMap(id))?.also { dao.updatePdf(id, it.toString()) } }
    suspend fun exportJson(id: String): Uri? { val (e, _, a) = load(id) ?: return null; return export.json(e, a, dao.tests(id), repairMap(id)) }
    suspend fun exportCsv(id: String): Uri? { val (e, d, a) = load(id) ?: return null; return export.csv(e, d, a, dao.tests(id), lang) }
}
