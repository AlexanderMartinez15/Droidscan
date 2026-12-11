package com.droidscan.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidscan.analysis.Rating
import com.droidscan.data.db.DiagnosisEntity
import com.droidscan.i18n.LocalLang
import com.droidscan.i18n.tr
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(vm: AppViewModel, onStart: () -> Unit, onOpen: (String) -> Unit) {
    val usb by vm.usb.collectAsStateWithLifecycle()
    val alive by vm.agentAlive.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("DroidScan", style = MaterialTheme.typography.headlineMedium)
        Text(tr("Diagnóstico de computadoras Windows por USB", "USB diagnostics for Windows computers"), color = TextMuted)
        Spacer(Modifier.height(20.dp))
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Usb, null, tint = if (usb.cableConnected) Good else Neutral)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (usb.cableConnected) tr("Cable USB conectado", "USB cable connected") else tr("Conecte el teléfono a la PC", "Connect the phone to the PC"))
                    Text(when { alive -> tr("Agente de Windows en línea", "Windows agent online")
                        usb.tetherIp != null -> tr("Anclaje USB activo · ${usb.tetherIp}", "USB tethering on · ${usb.tetherIp}")
                        usb.dataMode != null -> tr("Modo: ${usb.dataMode}", "Mode: ${usb.dataMode}")
                        else -> tr("Esperando conexión", "Waiting for connection") }, color = TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(onStart, Modifier.fillMaxWidth().height(56.dp)) { Text(tr("Nuevo diagnóstico", "New diagnosis")) }
        Spacer(Modifier.height(24.dp))
        Text(tr("Recientes", "Recent"), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (history.isEmpty()) Text(tr("Aún no hay diagnósticos. Pulse «Nuevo diagnóstico» y conecte el cable.", "No diagnoses yet. Tap “New diagnosis” and plug in the cable."), color = TextMuted)
        history.take(5).forEach { DiagnosisRow(it) { onOpen(it.id) }; Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun DiagnosisRow(e: DiagnosisEntity, selected: Boolean = false, onClick: () -> Unit) {
    val l = LocalLang.current
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = if (selected) Surface2 else Surface1)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(e.healthScore, 52.dp, 5.dp, caption = null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(listOf(e.manufacturer, e.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { e.computerName }, style = MaterialTheme.typography.titleSmall)
                Text("SN ${e.serial.ifBlank { "-" }} · ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.createdAt))}", color = TextMuted, style = MaterialTheme.typography.bodySmall)
                if (e.clientName.isNotBlank() || e.orderNumber.isNotBlank()) Text(listOf(e.clientName, e.orderNumber.takeIf { it.isNotBlank() }?.let { "#$it" } ?: "").filter { it.isNotBlank() }.joinToString(" · "), color = TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                val r = runCatching { Rating.valueOf(e.rating) }.getOrDefault(Rating.INSUFFICIENT)
                Chip(r.label(l), scoreColor(if (r == Rating.INSUFFICIENT) null else e.healthScore))
                if (e.criticalCount > 0) { Spacer(Modifier.height(4.dp)); Chip("⚠ ${e.criticalCount}", Bad) }
            }
        }
    }
}
