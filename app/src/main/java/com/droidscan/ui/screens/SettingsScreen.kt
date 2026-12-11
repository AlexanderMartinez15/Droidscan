package com.droidscan.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidscan.DroidScanApp
import com.droidscan.i18n.tr
import com.droidscan.transport.AgentInstaller
import com.droidscan.transport.InboxWatcher
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val logoFile = (ctx.applicationContext as DroidScanApp).settings.logoFile
    val logo = remember(s.hasLogo, logoFile.lastModified()) { if (logoFile.exists()) BitmapFactory.decodeFile(logoFile.absolutePath) else null }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::setLogo) }
    val pickInbox = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setInbox) }
    var business by remember { mutableStateOf(s.businessName) }; var contact by remember { mutableStateOf(s.businessContact) }; var tech by remember { mutableStateOf(s.technicianName) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Ajustes", "Settings"), style = MaterialTheme.typography.headlineMedium)
        SectionCard(tr("Negocio (aparece en el PDF)", "Business (shown on the PDF)")) {
            OutlinedTextField(business, { business = it }, Modifier.fillMaxWidth(), label = { Text(tr("Nombre del taller", "Shop name")) }, singleLine = true)
            OutlinedTextField(contact, { contact = it }, Modifier.fillMaxWidth(), label = { Text(tr("Teléfono / dirección", "Phone / address")) }, singleLine = true)
            OutlinedTextField(tech, { tech = it }, Modifier.fillMaxWidth(), label = { Text(tr("Técnico por defecto", "Default technician")) }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            Button({ vm.updateSettings { it.copy(businessName = business.trim(), businessContact = contact.trim(), technicianName = tech.trim()) } }) { Text(tr("Guardar", "Save")) }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (logo != null) Image(logo.asImageBitmap(), null, Modifier.size(56.dp)) else Text(tr("Logo DroidScan por defecto", "Default DroidScan logo"), color = TextMuted)
                Spacer(Modifier.weight(1f))
                OutlinedButton({ pickLogo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(tr("Elegir logo", "Pick logo")) }
                if (logo != null) TextButton({ vm.setLogo(null) }) { Text(tr("Quitar", "Remove")) }
            }
        }
        SectionCard(tr("Idioma", "Language")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to tr("Sistema", "System"), "es" to "Español", "en" to "English").forEach { (k, n) ->
                    FilterChip(s.language == k, { vm.updateSettings { it.copy(language = k) } }, { Text(n) })
                }
            }
        }
        SectionCard(tr("Reportes", "Reports")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Generar PDF automáticamente al recibir un diagnóstico", "Auto-generate PDF when a diagnosis arrives"), Modifier.weight(1f))
                Switch(s.autoPdf, { v -> vm.updateSettings { it.copy(autoPdf = v) } })
            }
            Text(tr("Carpeta: ", "Folder: ") + AgentInstaller.REPORT_DIR, color = TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        SectionCard(tr("Agente de Windows", "Windows agent")) {
            Text(tr("Ubicación en el teléfono: ", "Location on the phone: ") + AgentInstaller.AGENT_DIR + "DroidScan.cmd", style = MaterialTheme.typography.bodySmall)
            Text(tr("Con Anclaje USB activo también puede descargarse en la PC desde http://<IP del teléfono>:8765/", "With USB tethering on it can also be downloaded on the PC from http://<phone IP>:8765/"), color = TextMuted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(vm::reinstallAgent) { Text(tr("Volver a copiar el agente", "Copy agent again")) }
            Spacer(Modifier.height(8.dp))
            if (s.inboxTreeUri != null) Chip(tr("Carpeta Inbox (MTP) autorizada", "Inbox folder (MTP) authorized"), Good)
            OutlinedButton({ pickInbox.launch(InboxWatcher.INITIAL_URI) }) { Text(tr("Autorizar carpeta Inbox", "Authorize Inbox folder")) }
        }
        SectionCard(tr("Limitaciones técnicas", "Technical limitations")) {
            Text(tr("""• Android no puede leer el hardware de una PC solo por el cable: Windows no expone su información a dispositivos USB conectados. Por eso se usa un agente portátil que se ejecuta una vez (doble clic + UAC).
• Windows bloquea la ejecución automática desde USB (AutoRun) desde Windows 7; no existe forma legítima de evitar ese doble clic.
• Android no permite a una app activar el Anclaje USB; se abre la pantalla de ajustes.
• Temperaturas, RPM y SMART dependen de que el firmware las exponga; si no, se marcan NOT AVAILABLE y no penalizan la puntuación.""",
                """• Android cannot read a PC's hardware over the cable alone: Windows does not expose it to attached USB devices. A portable agent is run once (double-click + UAC).
• Windows blocks AutoRun from USB since Windows 7; there is no legitimate way to avoid that double-click.
• Android does not let apps turn on USB tethering; the settings screen is opened instead.
• Temperatures, RPM and SMART depend on firmware exposing them; otherwise they are NOT AVAILABLE and do not lower the score."""), color = TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        Text("DroidScan 1.0.0 · offline · sin root · sin nube", color = TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}
