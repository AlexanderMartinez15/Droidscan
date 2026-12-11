package com.droidscan.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidscan.analysis.Fmt
import com.droidscan.analysis.Rating
import com.droidscan.analysis.Severity
import com.droidscan.i18n.LocalLang
import com.droidscan.i18n.tr
import com.droidscan.report.ShareTarget
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.Loaded
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*

@Composable
fun ResultScreen(vm: AppViewModel, id: String, onTests: () -> Unit, onEquipment: (String) -> Unit = {}) {
    val loaded by remember(id) { vm.observeLoaded(id) }.collectAsState(initial = null)
    val alive by vm.agentAlive.collectAsStateWithLifecycle()
    val session by vm.agentSession.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var shareKind by remember { mutableStateOf<String?>(null) }
    val x = loaded ?: run { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    val l = LocalLang.current
    val tabs = listOf(tr("Resumen", "Summary"), "Hardware", tr("Sistema", "System"), tr("Hallazgos", "Findings"))

    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(tab, edgePadding = 12.dp, containerColor = Bg) { tabs.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (tab) {
                0 -> summaryTab(x, vm, alive && session == id, onTests, onEquipment)
                1 -> hardwareTab(x, l)
                2 -> systemTab(x, l)
                else -> {
                    val repairs by vm.observeRepairs(x.entity.id).collectAsState(initial = emptyList())
                    val repairMap = repairs.associate { it.findingKey to it.done }
                    findingsTab(x, vm, repairMap)
                }
            }
        }
        Surface(color = Surface1) {
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton({ vm.exportAndOpen("pdf", id) }) { Icon(Icons.Filled.PictureAsPdf, null); Spacer(Modifier.width(4.dp)); Text("PDF") }
                TextButton({ vm.exportAndOpen("json", id) }) { Text("JSON") }
                TextButton({ vm.exportAndOpen("csv", id) }) { Text("CSV") }
                TextButton({ shareKind = "pdf" }) { Icon(Icons.Filled.Share, null); Spacer(Modifier.width(4.dp)); Text(tr("Compartir", "Share")) }
            }
        }
    }
    shareKind?.let { kind ->
        AlertDialog(onDismissRequest = { shareKind = null }, title = { Text(tr("Compartir reporte", "Share report")) },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("pdf", "json", "csv").forEach { k -> FilterChip(kind == k, { shareKind = k }, { Text(k.uppercase()) }) } }
                    Spacer(Modifier.height(8.dp))
                    listOf(ShareTarget.WHATSAPP to "WhatsApp", ShareTarget.GMAIL to "Gmail", ShareTarget.BLUETOOTH to "Bluetooth", ShareTarget.OTHER to tr("Otra app", "Other app")).forEach { (t, n) ->
                        TextButton({ vm.exportAndShare(kind, id, t); shareKind = null }, Modifier.fillMaxWidth()) { Text(n) }
                    }
                }
            }, confirmButton = {}, dismissButton = { TextButton({ shareKind = null }) { Text(tr("Cerrar", "Close")) } })
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.summaryTab(x: Loaded, vm: AppViewModel, linked: Boolean, onTests: () -> Unit, onEquipment: (String) -> Unit) {
    item {
        val l = LocalLang.current; val a = x.analysis; val i = x.diag.identity
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(listOfNotNull(i.manufacturer, i.model).joinToString(" "), style = MaterialTheme.typography.titleLarge)
            Text("SN ${i.serial ?: "-"} · ${i.computerName ?: ""}", color = TextMuted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp)); ScoreRing(a.score); Spacer(Modifier.height(8.dp))
            Chip(a.rating.label(l), scoreColor(if (a.rating == Rating.INSUFFICIENT) null else a.score))
            Spacer(Modifier.height(10.dp))
            Text(tr("Cobertura del diagnóstico: ${a.coverage} %", "Diagnosis coverage: ${a.coverage} %"), style = MaterialTheme.typography.bodySmall)
            Bar(a.coverage / 100f, Action, Modifier.fillMaxWidth(0.7f))
            if (!x.diag.elevated) Text(tr("Ejecutado sin administrador: algunas secciones RESTRICTED", "Run without admin: some sections RESTRICTED"), color = Warn, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (x.analysis.critical.isNotEmpty()) item {
        SectionCard(tr("Alertas críticas", "Critical alerts")) { x.analysis.critical.forEach { Text("• ${it.title}", color = Bad, style = MaterialTheme.typography.bodyMedium) } }
    }
    item {
        val l = LocalLang.current
        SectionCard(tr("Categorías", "Categories")) {
            x.analysis.categories.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(c.cat.label(l), Modifier.weight(0.45f), style = MaterialTheme.typography.bodySmall)
                    Bar((c.score ?: 0) / 100f, scoreColor(c.score), Modifier.weight(0.38f))
                    Text(if (!c.applicable) "N/A" else c.score?.toString() ?: "—", Modifier.weight(0.17f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onTests, Modifier.weight(1f)) { Text(tr("Pruebas físicas", "Physical tests")) }
            OutlinedButton(vm::rescan, Modifier.weight(1f), enabled = linked) { Text(tr("Re-escanear", "Rescan")) }
        }
        if (x.entity.equipmentKey.isNotBlank()) OutlinedButton({ onEquipment(x.entity.equipmentKey) }, Modifier.fillMaxWidth()) { Text(tr("Ficha del equipo", "Computer record")) }
        if (linked) TextButton(vm::finishAgent, Modifier.fillMaxWidth()) { Text(tr("Finalizar agente en la PC", "Close agent on the PC")) }
    }
    item { MetaEditor(x, vm) }
}

@Composable
private fun MetaEditor(x: Loaded, vm: AppViewModel) {
    val e = x.entity
    var client by remember(e.id) { mutableStateOf(e.clientName) }; var tech by remember(e.id) { mutableStateOf(e.technicianName) }
    var order by remember(e.id) { mutableStateOf(e.orderNumber) }; var obs by remember(e.id) { mutableStateOf(e.observations) }
    val dirty = client != e.clientName || tech != e.technicianName || order != e.orderNumber || obs != e.observations
    SectionCard(tr("Orden de servicio", "Service order")) {
        OutlinedTextField(client, { client = it }, Modifier.fillMaxWidth(), label = { Text(tr("Cliente", "Customer")) }, singleLine = true)
        OutlinedTextField(tech, { tech = it }, Modifier.fillMaxWidth(), label = { Text(tr("Técnico", "Technician")) }, singleLine = true)
        OutlinedTextField(order, { order = it }, Modifier.fillMaxWidth(), label = { Text(tr("N.º de orden", "Order no.")) }, singleLine = true)
        OutlinedTextField(obs, { obs = it }, Modifier.fillMaxWidth().heightIn(min = 100.dp), label = { Text(tr("Observaciones del técnico", "Technician notes")) })
        Spacer(Modifier.height(8.dp))
        Button({ vm.updateMeta(e.id, client, tech, order, obs) }, enabled = dirty) { Text(tr("Guardar", "Save")) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.hardwareTab(x: Loaded, l: com.droidscan.i18n.Lang) {
    val d = x.diag
    item { SectionCard(l.t("Procesador", "Processor")) { d.cpu?.let { p ->
        KV(l.t("Modelo", "Model"), p.name); KV(l.t("Núcleos / hilos", "Cores / threads"), p.cores?.let { "$it / ${p.threads}" })
        KV(l.t("Frecuencia máx.", "Max clock"), Fmt.mhz(p.maxClockMHz)); KV(l.t("Utilización", "Load"), Fmt.pct(p.loadAvg))
        KV(l.t("Temperatura", "Temperature"), p.temperatureC?.let { "${Fmt.temp(it)} · ${p.tempSource}" }, scoreColor(if ((p.temperatureC ?: 0.0) >= 85) 0 else 100))
        KV(l.t("Estrangulamiento (30 d)", "Throttling (30 d)"), p.thermalThrottle30d?.toString()); KV("WHEA (30 d)", p.wheaErrors30d?.toString())
    } ?: KV(l.t("Datos", "Data"), null) } }
    item { SectionCard(l.t("Memoria RAM", "Memory")) { d.memory?.let { m ->
        KV(l.t("Total", "Total"), Fmt.gb(m.installedBytes ?: m.totalBytes)); KV(l.t("Disponible", "Available"), Fmt.gb(m.availableBytes)); KV(l.t("En uso", "Used"), Fmt.pct(m.usedPercent))
        KV(l.t("Ranuras usadas / total", "Slots used / total"), "${m.slotsUsed ?: "?"} / ${m.slotsTotal ?: "?"}")
        m.modules.forEach { KV(it.slot ?: "-", listOfNotNull(Fmt.gb(it.capacityBytes), it.type, (it.configuredMHz ?: it.speedMHz)?.let { s -> "$s MT/s" }, it.manufacturer).joinToString(" · ")) }
    } ?: KV(l.t("Datos", "Data"), null) } }
    d.disks.forEach { k -> item { SectionCard(k.label) {
        KV(l.t("Capacidad", "Capacity"), "${Fmt.diskSize(k.sizeBytes)} · ${k.busType}")
        KV(l.t("Salud", "Health"), listOfNotNull(k.health, if (k.predictFailure == true) "PREDICT FAILURE" else null).joinToString(" · ").ifEmpty { null }, if (k.health == "Healthy" && k.predictFailure != true) Good else Bad)
        KV(l.t("Temperatura", "Temperature"), Fmt.temp(k.temperatureC)); KV(l.t("Horas", "Hours"), k.powerOnHours?.toString())
        KV(l.t("Vida consumida", "Life used"), Fmt.pct(k.lifeUsedPercent)); KV(l.t("Reasignados / pendientes", "Reallocated / pending"), if (k.smartctlAvailable) "${k.reallocated ?: 0} / ${k.pending ?: 0}" else null)
        KV(l.t("Errores L/E no corregidos", "Uncorrected R/W errors"), if (k.readErrorsUncorrected != null) "${k.readErrorsUncorrected} / ${k.writeErrorsUncorrected}" else null)
        k.volumes.forEach { v -> KV(v.letter ?: "", "${l.t("libre", "free")} ${Fmt.gb(v.freeBytes)} / ${Fmt.gb(v.sizeBytes)}") }
    } } }
    item { SectionCard("GPU") { if (d.gpus.isEmpty()) KV("GPU", null); d.gpus.forEach { g -> KV(g.name ?: "GPU", listOfNotNull(Fmt.gb(g.vramBytes), g.driverVersion, Fmt.temp(g.temperatureC), g.utilization?.let { "$it %" }).joinToString(" · ")) } } }
    item { SectionCard(l.t("Batería", "Battery")) { val b = d.battery
        if (b == null || !b.present) Text(l.t("No aplica (sin batería)", "Not applicable (no battery)"), color = TextMuted)
        else { KV(l.t("Carga", "Charge"), b.chargePercent?.let { "$it %" }); KV(l.t("Diseño / actual", "Design / full"), b.designMWh?.let { "$it / ${b.fullMWh} mWh" })
            KV(l.t("Degradación", "Wear"), b.degradationPercent?.let { "%.1f %%".format(it) }, scoreColor(if ((b.degradationPercent ?: 0.0) >= 30) 0 else 100)); KV(l.t("Ciclos", "Cycles"), b.cycles?.toString())
            KV(l.t("Cargador", "Charger"), b.onAc?.let { if (it) l.t("Conectado", "Connected") else l.t("Desconectado", "Unplugged") }) } } }
    item { SectionCard(l.t("Refrigeración", "Cooling")) { val c = d.cooling
        c?.zones?.forEach { KV(it.first.substringAfterLast('\\'), Fmt.temp(it.second)) }
        c?.sensors?.filter { it.type == "Temperature" }?.take(10)?.forEach { KV(it.name ?: "", Fmt.temp(it.value)) }
        if (c?.fans.isNullOrEmpty()) KV(l.t("Ventiladores", "Fans"), null) else c!!.fans.forEach { KV(it.name ?: "Fan", it.rpm?.let { r -> "$r RPM" }) } } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.systemTab(x: Loaded, l: com.droidscan.i18n.Lang) {
    val d = x.diag; val i = d.identity; val o = d.os; val s = d.security
    item { SectionCard("Windows") {
        KV(l.t("Sistema", "OS"), listOfNotNull(i.osCaption, i.osDisplayVersion, i.osBuild).joinToString(" · ")); KV(l.t("Arquitectura", "Architecture"), i.architecture)
        KV(l.t("Activación", "Activation"), i.activationStatus, if (i.activationStatus == "Licensed") Good else Warn)
        KV(l.t("Placa base", "Motherboard"), listOfNotNull(i.boardMaker, i.boardProduct).joinToString(" ")); KV("BIOS", listOfNotNull(i.biosVersion, Fmt.date(i.biosDate), i.biosMode).joinToString(" · "))
        KV(l.t("Arranque promedio", "Avg boot"), o?.bootAvgMs?.let { "${it / 1000} s" }); KV(l.t("Actualizaciones pendientes", "Pending updates"), o?.pendingUpdates?.toString())
        KV(l.t("Última actualización", "Last update"), o?.lastHotfixDate?.let { Fmt.date(it) }); KV("DISM", o?.componentStore)
        KV(l.t("Dispositivos con error", "Devices with errors"), o?.problemDevices?.size?.toString(), if ((o?.problemDevices?.size ?: 0) > 0) Warn else Good)
        KV(l.t("Pantallazos azules 30 d", "Blue screens 30 d"), o?.bsod30d?.toString(), if ((o?.bsod30d ?: 0) > 0) Bad else Good)
        KV(l.t("Eventos críticos 30 d", "Critical events 30 d"), o?.criticalEvents30d?.toString()); KV(l.t("Apps instaladas", "Installed apps"), o?.appsCount?.toString())
        KV(l.t("Programas de inicio", "Startup programs"), o?.startup?.size?.toString())
    } }
    o?.topProcesses?.takeIf { it.isNotEmpty() }?.let { procs -> item { SectionCard(l.t("Procesos con más consumo", "Top processes")) { procs.take(8).forEach { KV(it.name ?: "?", "CPU ${it.cpuPercent} % · ${it.memoryMB} MB") } } } }
    item { SectionCard(l.t("Seguridad", "Security")) {
        if (s == null) KV(l.t("Datos", "Data"), null) else {
            KV("Antivirus", s.antivirus.joinToString { "${it.name} ${if (it.enabled == true) "ON" else "OFF"}" }.ifEmpty { null })
            KV("Defender", if (s.defenderAvailable) "RT ${Fmt.onOff(l, s.defenderRealTime)} · ${s.signatureAgeDays ?: "?"} d" else null)
            KV("Firewall", s.firewall.joinToString { "${it.first} ${if (it.second) "ON" else "OFF"}" }.ifEmpty { null }, if (s.firewall.any { !it.second }) Bad else Good)
            KV("BitLocker", s.bitlocker.joinToString { "${it.mount} ${it.protection}" }.ifEmpty { null }); KV("TPM", s.tpmPresent?.let { if (it) "OK ${s.tpmVersion ?: ""}" else "—" })
            KV("Secure Boot", s.secureBoot); KV("UAC", Fmt.onOff(l, s.uacEnabled))
            s.heuristics.forEach { Text("• ${it.message}", color = if (it.severity == "HIGH") Bad else Warn, style = MaterialTheme.typography.bodySmall) }
        } } }
    item { SectionCard(l.t("Redes", "Network")) { d.adapters.filter { it.type != "Virtual" }.forEach { a ->
        KV("${a.name} (${a.type})", listOfNotNull(a.status, Fmt.speed(a.linkSpeedBps), a.ipv4.firstOrNull(), a.gateway.firstOrNull()?.let { "GW $it" }, a.ssid?.let { "$it ${a.signal}%" },
            a.gatewayReachable?.let { if (it) "${a.latencyMs} ms" else l.t("gateway sin respuesta", "gateway unreachable") }).joinToString(" · ")) } } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.findingsTab(x: Loaded, vm: AppViewModel, repairMap: Map<String, Boolean>) {
    val actionable = x.analysis.findings.filter { it.severity != Severity.INFO }
    if (x.analysis.findings.isEmpty()) item { Text(LocalLangText("Sin problemas detectados con los datos disponibles.", "No issues detected with available data."), color = Good) }
    if (actionable.isNotEmpty()) item {
        val done = actionable.count { repairMap[it.key] == true }
        SectionCard {
            Text(tr("Qué reparar: $done de ${actionable.size} resueltos", "What to repair: $done of ${actionable.size} resolved"), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp)); Bar(done / actionable.size.toFloat(), Good, Modifier.fillMaxWidth())
            Text(tr("Marque cada punto al resolverlo; el PDF incluye una página de reparación con este progreso.", "Check each item as you fix it; the PDF includes a repair page with this progress."), color = TextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
    x.analysis.findings.forEach { f -> item {
        val isActionable = f.severity != Severity.INFO
        val checked = repairMap[f.key] == true
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isActionable) Checkbox(checked, { vm.setRepair(x.entity.id, f.key, it) }, Modifier.size(32.dp))
                SeverityChip(f.severity); Spacer(Modifier.width(8.dp)); Text(f.cat.label(LocalLang.current), color = TextMuted, style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.height(6.dp)); Text(f.title, style = MaterialTheme.typography.titleSmall, color = if (checked) TextMuted else TextMain)
            if (f.causes.isNotBlank()) Text(tr("Causa posible: ", "Possible cause: ") + f.causes, color = TextMuted, style = MaterialTheme.typography.bodySmall)
            Text(tr("Acción: ", "Action: ") + f.action, style = MaterialTheme.typography.bodySmall)
            f.replace?.let { Text(tr("Reemplazo posible: ", "Possible replacement: ") + it, color = if (f.severity <= Severity.HIGH) Bad else Warn, style = MaterialTheme.typography.bodySmall) }
        }
    } }
}

@Composable private fun LocalLangText(es: String, en: String) = tr(es, en)
