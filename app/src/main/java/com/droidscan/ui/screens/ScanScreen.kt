package com.droidscan.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.droidscan.i18n.LocalLang
import com.droidscan.i18n.tr
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*
import kotlinx.coroutines.delay

/** Muestra el análisis del diagnóstico recibido: cada categoría se revela con su puntuación real. */
@Composable
fun ScanScreen(vm: AppViewModel, id: String, onResult: () -> Unit, onTests: () -> Unit, onEquipment: (String) -> Unit = {}) {
    val l = LocalLang.current
    val loaded by remember(id) { vm.observeLoaded(id) }.collectAsState(initial = null)
    var revealed by remember { mutableIntStateOf(0) }
    var back by remember { mutableStateOf<com.droidscan.data.ReturnInfo?>(null) }
    LaunchedEffect(id) { back = vm.returnInfo(id) }
    LaunchedEffect(loaded != null) { if (loaded != null) while (revealed < 7) { delay(260); revealed++ } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val x = loaded
        if (x == null) { ScanPulse(200.dp, Action, tr("Procesando…", "Processing…")); return@Column }
        Text(listOfNotNull(x.diag.identity.manufacturer, x.diag.identity.model).joinToString(" "), style = MaterialTheme.typography.titleLarge)
        Text(tr("Recibido por ${x.entity.transport} · ${x.diag.durationSec ?: "?"} s de recopilación", "Received via ${x.entity.transport} · ${x.diag.durationSec ?: "?"} s collection"), color = TextMuted)
        back?.let { r ->
            Spacer(Modifier.height(12.dp))
            SectionCard(tr("Este equipo ya estuvo aquí", "This computer has been here before")) {
                Text(tr("${r.previousVisits} visita(s) anterior(es). Última: ", "${r.previousVisits} previous visit(s). Last: ") +
                    java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(r.lastDate)) +
                    (r.lastScore?.let { " · $it/100" } ?: "") + (r.lastClient.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") +
                    (r.lastOrder.takeIf { it.isNotBlank() }?.let { " · #$it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                TextButton({ onEquipment(r.equipmentKey) }) { Text(tr("Ver ficha del equipo", "Open computer record")) }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (revealed < 7) ScanPulse(160.dp, Action, x.analysis.categories.getOrNull(revealed)?.cat?.label(l) ?: "")
        else ScoreRing(x.analysis.score)
        Spacer(Modifier.height(16.dp))
        SectionCard {
            x.analysis.categories.forEachIndexed { i, c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(c.cat.label(l), Modifier.weight(0.45f), style = MaterialTheme.typography.bodySmall)
                    Bar(if (i < revealed) (c.score ?: 0) / 100f else 0f, scoreColor(c.score), Modifier.weight(0.4f))
                    Text(if (i >= revealed) "" else if (!c.applicable) "N/A" else c.score?.toString() ?: "—", Modifier.weight(0.15f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        AnimatedVisibility(revealed >= 7, enter = fadeIn()) {
            Column {
                Spacer(Modifier.height(12.dp))
                if (x.analysis.critical.isNotEmpty()) Chip(tr("${x.analysis.critical.size} alerta(s) crítica(s)", "${x.analysis.critical.size} critical alert(s)"), Bad)
                if (x.entity.lastPdfUri != null) Text(tr("Reporte PDF guardado en Documents/DroidScan/Reportes", "PDF report saved to Documents/DroidScan/Reportes"), color = Good, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                Button(onResult, Modifier.fillMaxWidth()) { Text(tr("Ver resultados", "View results")) }
                OutlinedButton(onTests, Modifier.fillMaxWidth()) { Text(tr("Pruebas físicas", "Physical tests")) }
            }
        }
    }
}
