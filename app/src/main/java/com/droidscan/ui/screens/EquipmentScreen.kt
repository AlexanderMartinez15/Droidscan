package com.droidscan.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.droidscan.data.EquipmentKey
import com.droidscan.data.db.DiagnosisEntity
import com.droidscan.data.db.EquipmentWithStats
import com.droidscan.i18n.tr
import com.droidscan.transport.AgentInstaller
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*
import java.text.DateFormat
import java.util.Date

/** Ficha de una computadora: datos fijos, evolución de la salud, notas y todas sus visitas. */
@Composable
fun EquipmentScreen(vm: AppViewModel, key: String, onOpen: (String) -> Unit, onCompare: (String, String) -> Unit) {
    val eq by remember(key) { vm.observeEquipmentOne(key) }.collectAsState(initial = null)
    val visits by remember(key) { vm.observeVisits(key) }.collectAsState(initial = emptyList())
    val e = eq ?: run { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    var notes by remember(e.id) { mutableStateOf(e.notes) }
    val df = DateFormat.getDateInstance(DateFormat.MEDIUM)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(listOf(e.manufacturer, e.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { tr("Equipo", "Computer") }, style = MaterialTheme.typography.headlineMedium)
            Text("SN ${e.serial.ifBlank { "-" }}", color = TextMuted)
            if (e.summary.isNotBlank()) Text(e.summary, style = MaterialTheme.typography.bodySmall)
        }
        item {
            SectionCard {
                KV(tr("Visitas", "Visits"), visits.size.toString())
                KV(tr("Primera visita", "First visit"), df.format(Date(e.firstSeen)))
                KV(tr("Última visita", "Last visit"), df.format(Date(e.lastSeen)))
                KV(tr("Clientes", "Customers"), visits.map { it.clientName }.filter { it.isNotBlank() }.distinct().joinToString().ifBlank { null })
                KV(tr("Carpeta de reportes", "Reports folder"), AgentInstaller.REPORT_DIR + EquipmentKey.folderName(e.manufacturer, e.model, e.serial, e.id))
            }
        }
        if (visits.size >= 2) item {
            SectionCard(tr("Evolución del Health Score", "Health Score trend")) {
                ScoreTrend(visits)
                Spacer(Modifier.height(8.dp))
                OutlinedButton({ onCompare(visits.first().id, visits.last().id) }, Modifier.fillMaxWidth()) { Text(tr("Comparar primera y última visita", "Compare first and last visit")) }
            }
        }
        item {
            SectionCard(tr("Notas del equipo", "Computer notes")) {
                OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth().heightIn(min = 90.dp),
                    placeholder = { Text(tr("Reparaciones hechas, piezas cambiadas, contraseñas de BIOS entregadas…", "Repairs done, parts replaced, BIOS passwords handed over…")) })
                Spacer(Modifier.height(6.dp))
                Button({ vm.updateEquipmentNotes(e.id, notes) }, enabled = notes != e.notes) { Text(tr("Guardar", "Save")) }
            }
        }
        item { Text(tr("Visitas", "Visits"), style = MaterialTheme.typography.titleMedium) }
        items(visits.reversed(), key = { it.id }) { DiagnosisRow(it) { onOpen(it.id) } }
    }
}

@Composable
private fun ScoreTrend(visits: List<DiagnosisEntity>) {
    val pts = visits.map { it.healthScore }
    val df = DateFormat.getDateInstance(DateFormat.SHORT)
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val n = pts.size; if (n < 2) return@Canvas
        val w = size.width; val h = size.height; val pad = 10.dp.toPx()
        fun x(i: Int) = pad + (w - 2 * pad) * i / (n - 1)
        fun y(s: Int) = h - pad - (h - 2 * pad) * s / 100f
        listOf(60, 80).forEach { drawLine(Line, Offset(0f, y(it)), Offset(w, y(it)), 1.dp.toPx()) }
        val path = Path(); var started = false
        pts.forEachIndexed { i, s -> if (s != null) { if (!started) { path.moveTo(x(i), y(s)); started = true } else path.lineTo(x(i), y(s)) } }
        drawPath(path, Action, style = Stroke(3.dp.toPx()))
        pts.forEachIndexed { i, s -> if (s != null) drawCircle(scoreColor(s), 5.dp.toPx(), Offset(x(i), y(s))) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${df.format(Date(visits.first().createdAt))} · ${pts.first() ?: "—"}", color = TextMuted, style = MaterialTheme.typography.bodySmall)
        Text("${df.format(Date(visits.last().createdAt))} · ${pts.last() ?: "—"}", color = TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun EquipmentRow(s: EquipmentWithStats, onClick: () -> Unit) {
    val e = s.e
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = Surface1)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(s.lastScore, 52.dp, 5.dp, caption = null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(listOf(e.manufacturer, e.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { tr("Equipo", "Computer") }, style = MaterialTheme.typography.titleSmall)
                Text("SN ${e.serial.ifBlank { "-" }}", color = TextMuted, style = MaterialTheme.typography.bodySmall)
                s.lastClient?.let { Text(it, color = TextMuted, style = MaterialTheme.typography.bodySmall) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Chip(tr("${s.visits} visita(s)", "${s.visits} visit(s)"), Action)
                s.lastVisit?.let { Text(DateFormat.getDateInstance(DateFormat.SHORT).format(Date(it)), color = TextMuted, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
