package com.droidscan.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidscan.analysis.Cat
import com.droidscan.i18n.LocalLang
import com.droidscan.i18n.tr
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.Loaded
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(vm: AppViewModel, onOpen: (String) -> Unit, onCompare: (String, String) -> Unit, onEquipment: (String) -> Unit) {
    val q by vm.query.collectAsStateWithLifecycle()
    val list by vm.history.collectAsStateWithLifecycle()
    val equipment by vm.equipment.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var selecting by remember { mutableStateOf(false) }
    val sel = remember { mutableStateListOf<String>() }
    var toDelete by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(16.dp))
        Text(tr("Historial", "History"), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(q, { vm.query.value = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), leadingIcon = { Icon(Icons.Filled.Search, null) },
            placeholder = { Text(tr("Modelo, n.º de serie, cliente u orden", "Model, serial, customer or order")) }, singleLine = true)
        TabRow(tab, containerColor = Bg) {
            Tab(tab == 0, { tab = 0 }, text = { Text(tr("Equipos", "Computers")) })
            Tab(tab == 1, { tab = 1 }, text = { Text(tr("Diagnósticos", "Diagnoses")) })
        }
        if (tab == 0) {
            if (equipment.isEmpty()) Text(tr("Sin resultados.", "No results."), color = TextMuted, modifier = Modifier.padding(top = 24.dp))
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(equipment, key = { it.e.id }) { s -> EquipmentRow(s) { onEquipment(s.e.id) } }
            }
            return@Column
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selecting, { selecting = !selecting; sel.clear() }, { Text(tr("Comparar antes/después", "Compare before/after")) })
            Spacer(Modifier.weight(1f))
            if (selecting) Button({ onCompare(sel[0], sel[1]) }, enabled = sel.size == 2) { Text(tr("Comparar (${sel.size}/2)", "Compare (${sel.size}/2)")) }
        }
        if (list.isEmpty()) Text(tr("Sin resultados.", "No results."), color = TextMuted, modifier = Modifier.padding(top = 24.dp))
        LazyColumn(contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        DiagnosisRow(e, selected = e.id in sel) {
                            if (!selecting) onOpen(e.id) else if (e.id in sel) sel.remove(e.id) else if (sel.size < 2) sel.add(e.id)
                        }
                    }
                    if (!selecting) IconButton({ toDelete = e.id }) { Icon(Icons.Filled.Delete, tr("Eliminar", "Delete"), tint = TextMuted) }
                }
            }
        }
    }
    toDelete?.let { id ->
        AlertDialog(onDismissRequest = { toDelete = null }, title = { Text(tr("¿Eliminar diagnóstico?", "Delete diagnosis?")) },
            text = { Text(tr("Se elimina del historial. Los archivos ya exportados en Documents no se borran.", "Removed from history. Files already exported to Documents are kept.")) },
            confirmButton = { Button({ vm.delete(id); toDelete = null }, colors = ButtonDefaults.buttonColors(containerColor = Bad)) { Text(tr("Eliminar", "Delete")) } },
            dismissButton = { TextButton({ toDelete = null }) { Text(tr("Cancelar", "Cancel")) } })
    }
}

@Composable
fun CompareScreen(vm: AppViewModel, a: String, b: String) {
    val l = LocalLang.current
    var pair by remember { mutableStateOf<Pair<Loaded?, Loaded?>?>(null) }
    LaunchedEffect(a, b) {
        val x = vm.loadOnce(a); val y = vm.loadOnce(b)
        pair = if ((x?.entity?.createdAt ?: 0L) <= (y?.entity?.createdAt ?: 0L)) x to y else y to x
    }
    val (before, after) = pair ?: run { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    if (before == null || after == null) { Text(tr("No se pudieron cargar los diagnósticos", "Could not load diagnoses")); return }
    val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Antes y después", "Before and after"), style = MaterialTheme.typography.headlineMedium)
        if (before.entity.serial != after.entity.serial) Chip(tr("Atención: números de serie distintos", "Warning: different serial numbers"), Warn)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf(tr("Antes", "Before") to before, tr("Después", "After") to after).forEach { (t, x) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t, style = MaterialTheme.typography.titleMedium); ScoreRing(x.analysis.score, 110.dp, 10.dp, null)
                    Text(df.format(Date(x.entity.createdAt)), color = TextMuted, style = MaterialTheme.typography.bodySmall)
                    Text(tr("Cobertura", "Coverage") + " ${x.analysis.coverage} %", color = TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        SectionCard(tr("Categorías", "Categories")) {
            Cat.entries.forEach { c ->
                val s1 = before.analysis.cat(c).score; val s2 = after.analysis.cat(c).score
                val delta = if (s1 != null && s2 != null) s2 - s1 else null
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(c.label(l), Modifier.weight(0.5f), style = MaterialTheme.typography.bodySmall)
                    Text(s1?.toString() ?: "—", Modifier.weight(0.15f), style = MaterialTheme.typography.bodySmall)
                    Text(s2?.toString() ?: "—", Modifier.weight(0.15f), style = MaterialTheme.typography.bodySmall)
                    Text(delta?.let { if (it > 0) "+$it" else "$it" } ?: "", Modifier.weight(0.2f), color = when { delta == null || delta == 0 -> TextMuted; delta > 0 -> Good; else -> Bad }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        SectionCard(tr("Indicadores clave", "Key indicators")) {
            fun row(name: String, f: (Loaded) -> String?) = name to (f(before) to f(after))
            listOf(
                row(tr("Hallazgos críticos", "Critical findings")) { it.analysis.critical.size.toString() },
                row(tr("Hallazgos totales", "Total findings")) { it.analysis.findings.size.toString() },
                row(tr("Temp. CPU", "CPU temp")) { it.diag.cpu?.temperatureC?.let { t -> "${t.toInt()} °C" } },
                row(tr("RAM total", "Total RAM")) { com.droidscan.analysis.Fmt.gb(it.diag.memory?.installedBytes ?: it.diag.memory?.totalBytes) },
                row(tr("Disco del sistema", "System disk")) { it.diag.disks.firstOrNull { d -> d.volumes.any { v -> v.letter == "C:" } }?.let { d -> "${d.mediaType} ${d.health ?: ""}" } },
                row(tr("Dispositivos con error", "Devices with errors")) { it.diag.os?.problemDevices?.size?.toString() },
                row(tr("Arranque", "Boot")) { it.diag.os?.bootAvgMs?.let { ms -> "${ms / 1000} s" } },
                row(tr("Programas de inicio", "Startup programs")) { it.diag.os?.startup?.size?.toString() },
                row(tr("Degradación batería", "Battery wear")) { it.diag.battery?.degradationPercent?.let { d -> "${d.toInt()} %" } }
            ).forEach { (n, v) -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(n, Modifier.weight(0.5f), style = MaterialTheme.typography.bodySmall)
                Text(v.first ?: "—", Modifier.weight(0.25f), style = MaterialTheme.typography.bodySmall)
                Text(v.second ?: "—", Modifier.weight(0.25f), style = MaterialTheme.typography.bodySmall) } }
        }
    }
}
