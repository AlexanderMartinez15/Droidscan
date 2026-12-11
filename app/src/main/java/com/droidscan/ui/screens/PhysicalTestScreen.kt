package com.droidscan.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidscan.data.Diagnosis
import com.droidscan.data.db.TestResultEntity
import com.droidscan.i18n.LocalLang
import com.droidscan.i18n.tr
import com.droidscan.tests.PhysicalTests
import com.droidscan.tests.TestDef
import com.droidscan.tests.TestStatus
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.LiveTest
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*

@Composable
fun PhysicalTestScreen(vm: AppViewModel, id: String) {
    val loaded by remember(id) { vm.observeLoaded(id) }.collectAsState(initial = null)
    val alive by vm.agentAlive.collectAsStateWithLifecycle()
    val session by vm.agentSession.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<TestDef?>(null) }
    LaunchedEffect(id) { vm.enterTests(id) }
    LaunchedEffect(loaded?.diag?.sessionId) { loaded?.let { vm.markNotApplicable(id, it.diag) } }
    val results = loaded?.tests.orEmpty().associateBy { it.testId }
    val linked = alive && session == id

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(tr("Pruebas físicas", "Physical tests"), style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(6.dp))
            val done = results.values.count { TestStatus.of(it.status) != TestStatus.PENDING }
            Bar(done / PhysicalTests.all.size.toFloat(), Action, Modifier.fillMaxWidth())
            Text(tr("$done de ${PhysicalTests.all.size} registradas", "$done of ${PhysicalTests.all.size} recorded"), color = TextMuted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            if (!linked) SectionCard { Text(
                if (alive) tr("El agente conectado pertenece a otro diagnóstico (${session}). Puede registrar resultados manualmente.", "The connected agent belongs to another diagnosis (${session}). You can record results manually.")
                else tr("Agente desconectado: para ejecutar pruebas en la PC mantenga DroidScan.cmd abierto y el Anclaje USB activo. Puede registrar resultados manualmente.",
                    "Agent offline: keep DroidScan.cmd open and USB tethering on to run tests on the PC. You can still record results manually."), color = Warn, style = MaterialTheme.typography.bodySmall) }
            else OutlinedButton(vm::reopenTestsPage, Modifier.fillMaxWidth()) { Text(tr("Abrir página de pruebas en la PC", "Open test page on the PC")) }
        }
        items(PhysicalTests.all, key = { it.id }) { t ->
            TestCard(t, results[t.id], live[t.id], expanded == t.id, linked, loaded?.diag,
                onToggle = { expanded = if (expanded == t.id) null else t.id },
                onRun = { baseline -> if (t.intensive) confirm = t else vm.runTest(t, baseline) },
                onSave = { st, note -> vm.save(id, t.id, st, note) })
        }
    }
    confirm?.let { t ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(tr("Autorizar prueba intensiva", "Authorize intensive test")) },
            text = { Text(t.how(LocalLang.current) + "\n\n" + tr("Requiere el consentimiento del cliente. No modifica archivos del usuario.", "Requires the customer's consent. Does not modify user files.")) },
            confirmButton = { Button({ vm.runTest(t); confirm = null }) { Text(tr("Autorizar y ejecutar", "Authorize and run")) } },
            dismissButton = { TextButton({ confirm = null }) { Text(tr("Cancelar", "Cancel")) } })
    }
}

@Composable
private fun TestCard(t: TestDef, r: TestResultEntity?, live: LiveTest?, open: Boolean, linked: Boolean, d: Diagnosis?,
                     onToggle: () -> Unit, onRun: (Boolean) -> Unit, onSave: (TestStatus, String) -> Unit) {
    val l = LocalLang.current
    val status = TestStatus.of(r?.status)
    var note by remember(r?.note) { mutableStateOf(r?.note ?: "") }
    Card(Modifier.fillMaxWidth().clickable(onClick = onToggle), colors = CardDefaults.cardColors(containerColor = Surface1)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name(l), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (live?.running == true) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else StatusChip(status)
            }
            if (!open) { r?.note?.takeIf { it.isNotBlank() }?.let { Text(it, color = TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1) }; return@Column }
            Spacer(Modifier.height(6.dp))
            Text(t.how(l), color = TextMuted, style = MaterialTheme.typography.bodySmall)
            evidence(t.id, d)?.let { Spacer(Modifier.height(6.dp)); Text(tr("Evidencia del agente: ", "Agent evidence: ") + it, style = MaterialTheme.typography.bodySmall) }
            live?.message?.takeIf { it.isNotBlank() && live?.running != true }?.let { Spacer(Modifier.height(6.dp)); Text("→ $it", color = Action, style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(10.dp))
            if (t.webTest != null || t.agentCmd != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (t.baselineCmd) {
                    OutlinedButton({ onRun(true) }, enabled = linked) { Text(tr("Tomar referencia", "Take baseline")) }
                    Button({ onRun(false) }, enabled = linked) { Text(tr("Comprobar", "Check")) }
                } else Button({ onRun(false) }, enabled = linked) { Text(tr("Ejecutar en la PC", "Run on the PC")) }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(tr("Nota del técnico", "Technician note")) })
            Spacer(Modifier.height(8.dp))
            val opts = listOf(TestStatus.PASS, TestStatus.WARNING, TestStatus.FAIL, TestStatus.NOT_AVAILABLE, TestStatus.SKIPPED, TestStatus.RESTRICTED)
            opts.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { s -> FilterChip(selected = status == s, onClick = { onSave(s, note) }, label = { Text(s.label(l), style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = statusColor(s).copy(alpha = 0.3f))) }
                }
            }
        }
    }
}

/** Datos ya recopilados por el agente que ayudan al técnico (no reemplazan la prueba). */
@Composable
private fun evidence(id: String, d: Diagnosis?): String? {
    d ?: return null
    val dv = d.devices
    return when (id) {
        "webcam" -> dv?.cameras?.joinToString { "${it.name} (${it.status})" }?.ifEmpty { tr("ninguna cámara detectada", "no camera detected") }
        "microphone" -> dv?.audioIn?.joinToString { it.name ?: "?" }?.ifEmpty { tr("sin entradas de audio", "no audio inputs") }
        "speakers" -> dv?.audioOut?.joinToString { it.name ?: "?" }?.ifEmpty { tr("sin salidas de audio", "no audio outputs") }
        "bluetooth" -> dv?.bluetooth?.joinToString { "${it.name} (${it.status})" }?.ifEmpty { tr("sin radio Bluetooth", "no Bluetooth radio") }
        "keyboard" -> dv?.keyboards?.size?.let { tr("$it teclado(s) enumerado(s)", "$it keyboard(s) enumerated") }
        "mouse" -> dv?.pointing?.joinToString { it.name ?: "?" }
        "touch" -> dv?.touch?.let { if (it) tr("pantalla táctil detectada", "touchscreen detected") else tr("sin pantalla táctil", "no touchscreen") }
        "fans" -> d.cooling?.fans?.joinToString { "${it.name}: ${it.rpm ?: "?"} RPM" }?.ifEmpty { tr("el hardware no expone RPM", "hardware does not expose RPM") }
        "charger" -> d.battery?.let { b -> if (!b.present) tr("sin batería", "no battery") else tr("en corriente: ", "on AC: ") + (b.onAc?.toString() ?: "?") }
        "ethernet", "wifi" -> d.adapters.filter { it.type == if (id == "ethernet") "Ethernet" else "WiFi" }.joinToString { "${it.name}: ${it.status}" }.ifEmpty { tr("sin adaptador", "no adapter") }
        else -> null
    }
}
