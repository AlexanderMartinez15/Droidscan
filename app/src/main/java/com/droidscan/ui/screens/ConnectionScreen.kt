package com.droidscan.ui.screens

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidscan.i18n.tr
import com.droidscan.transport.HidPhase
import com.droidscan.transport.InboxWatcher
import com.droidscan.transport.KbLayout
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.components.*
import com.droidscan.ui.theme.*

@Composable
fun ConnectionScreen(vm: AppViewModel, onReceived: (String) -> Unit) {
    val ctx = LocalContext.current
    val usb by vm.usb.collectAsStateWithLifecycle()
    val alive by vm.agentAlive.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (draft.technician.isBlank() && settings.technicianName.isNotBlank()) vm.setDraft(draft.copy(technician = settings.technicianName))
        vm.ingested.collect { if (it.error == null) onReceived(it.id) else error = it.error }
    }
    val pickInbox = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setInbox) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(tr("Conexión con la computadora", "Connect to the computer"), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ScanPulse(180.dp, if (alive) Good else Action, if (alive) tr("Agente en línea", "Agent online") else tr("Esperando\ndiagnóstico", "Waiting for\ndiagnosis"))
        }
        error?.let { Text(tr("Datos recibidos no válidos: $it", "Invalid data received: $it"), color = Bad) }
        Spacer(Modifier.height(12.dp))
        SectionCard(tr("Pasos", "Steps")) {
            StepRow(usb.cableConnected, tr("Conecte el teléfono a la PC con un cable USB de datos", "Plug the phone into the PC with a USB data cable"),
                tr("Elija «Transferencia de archivos» en la notificación USB del teléfono.", "Choose “File transfer” in the phone's USB notification."), active = true)
            StepRow(alive, tr("En la PC abra: este teléfono › Documents › DroidScan › Agent y haga doble clic en DroidScan.cmd", "On the PC open: this phone › Documents › DroidScan › Agent and double-click DroidScan.cmd"),
                tr("Acepte el aviso de Windows (UAC) para un diagnóstico completo. No se instala nada.", "Accept the Windows (UAC) prompt for a full diagnosis. Nothing is installed."), active = usb.cableConnected)
            StepRow(usb.tetherIp != null, tr("Active «Anclaje USB» mientras el agente recopila datos", "Turn on “USB tethering” while the agent collects data"),
                usb.tetherIp?.let { tr("Activo en ${usb.tetherInterface} ($it)", "Active on ${usb.tetherInterface} ($it)") } ?: tr("Habilita recepción inmediata y pruebas físicas controladas desde aquí. Sin Internet.", "Enables instant delivery and physical tests controlled from here. No Internet."))
            Spacer(Modifier.height(8.dp))
            OutlinedButton({
                val i = Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { ctx.startActivity(i) }.onFailure { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, Modifier.fillMaxWidth()) { Text(tr("Abrir ajustes de Anclaje USB", "Open USB tethering settings")) }
        }
        Spacer(Modifier.height(12.dp))
        SectionCard(tr("Orden de servicio (opcional)", "Service order (optional)")) {
            OutlinedTextField(draft.client, { vm.setDraft(draft.copy(client = it)) }, Modifier.fillMaxWidth(), label = { Text(tr("Cliente", "Customer")) }, singleLine = true)
            OutlinedTextField(draft.technician, { vm.setDraft(draft.copy(technician = it)) }, Modifier.fillMaxWidth(), label = { Text(tr("Técnico", "Technician")) }, singleLine = true)
            OutlinedTextField(draft.order, { vm.setDraft(draft.copy(order = it)) }, Modifier.fillMaxWidth(), label = { Text(tr("N.º de orden", "Order no.")) }, singleLine = true)
        }
        Spacer(Modifier.height(12.dp))
        SectionCard(tr("Recepción sin Anclaje USB (MTP)", "Delivery without tethering (MTP)")) {
            Text(tr("Si no activa el Anclaje USB, el agente copia el resultado a Documents/DroidScan/Inbox. Autorice esa carpeta una sola vez para que DroidScan lo lea automáticamente.",
                "Without tethering, the agent copies the result to Documents/DroidScan/Inbox. Authorize that folder once so DroidScan reads it automatically."), color = TextMuted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            if (settings.inboxTreeUri != null) Chip(tr("Carpeta autorizada", "Folder authorized"), Good)
            else OutlinedButton({ pickInbox.launch(InboxWatcher.INITIAL_URI) }, Modifier.fillMaxWidth()) { Text(tr("Autorizar carpeta Inbox", "Authorize Inbox folder")) }
        }
        Spacer(Modifier.height(12.dp))
        if (usb.tetherIp != null) BleRunCard(vm, settings.bleLayout) { vm.updateSettings { s -> s.copy(bleLayout = it) } }
    }
}

/**
 * Modo automático: el teléfono se presenta ante la PC como teclado Bluetooth y escribe por ti
 * el comando que descarga y ejecuta el agente (paso 2). Requiere emparejar la PC una sola vez
 * por Bluetooth, desde Ajustes del sistema del teléfono, y que la sesión de Windows esté abierta.
 */
@SuppressLint("MissingPermission") // devicesShown solo pasa a true tras conceder BLUETOOTH_CONNECT (o en API < 31, donde no aplica)
@Composable
private fun BleRunCard(vm: AppViewModel, savedLayout: String, onLayoutChange: (String) -> Unit) {
    val ctx = LocalContext.current
    val hid by vm.bleState.collectAsStateWithLifecycle()
    var layout by remember { mutableStateOf(runCatching { KbLayout.valueOf(savedLayout) }.getOrDefault(KbLayout.ES_LATAM)) }
    var devicesShown by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) devicesShown = true }
    val unsupported = vm.bleUnsupportedChars(layout)

    SectionCard(tr("Modo automático: el teléfono escribe por ti", "Automatic mode: the phone types for you")) {
        Text(tr("El teléfono se conecta por Bluetooth como si fuera un teclado y escribe el comando del paso 2 en la PC: usted no toca el mouse ni el teclado de la computadora.",
            "The phone connects over Bluetooth as a keyboard and types step 2's command on the PC: you never touch the computer's mouse or keyboard."), color = TextMuted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(6.dp))
        Text(tr("Requiere emparejar la PC una vez (Ajustes › Bluetooth del teléfono) y que la sesión de Windows esté abierta y desbloqueada.",
            "Requires pairing the PC once (phone Settings › Bluetooth) and Windows already signed in and unlocked."), color = TextMuted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        if (!vm.bleAvailable()) { Chip(tr("Este teléfono no tiene Bluetooth", "This phone has no Bluetooth"), Neutral); return@SectionCard }

        Text(tr("Distribución de teclado de la PC", "PC keyboard layout"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KbLayout.entries.forEach { k -> FilterChip(layout == k, { layout = k; onLayoutChange(k.name) }, { Text(k.label) }) }
        }
        if (unsupported.isNotEmpty()) Text(tr("Símbolos sin mapear en esta distribución: ${unsupported.joinToString()}. Pruebe otra o use el método manual.",
            "Unmapped symbols in this layout: ${unsupported.joinToString()}. Try another or use the manual method."), color = Warn, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))

        when (hid.phase) {
            HidPhase.IDLE, HidPhase.ERROR, HidPhase.UNAVAILABLE, HidPhase.DONE -> {
                hid.message?.let { Text(it, color = if (hid.phase == HidPhase.ERROR) Bad else TextMuted, style = MaterialTheme.typography.bodySmall) }
                if (!devicesShown) {
                    Button({
                        if (!vm.bleHasPermission() && android.os.Build.VERSION.SDK_INT >= 31) permissionLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
                        else devicesShown = true
                    }, Modifier.fillMaxWidth()) { Text(tr("Elegir PC emparejada", "Pick paired PC")) }
                } else {
                    val devices = vm.bleBondedDevices()
                    if (devices.isEmpty()) {
                        Text(tr("No hay ninguna PC emparejada todavía.", "No PC paired yet."), color = Warn, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton({ ctx.startActivity(android.content.Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }, Modifier.fillMaxWidth()) { Text(tr("Emparejar una PC", "Pair a PC")) }
                    } else devices.forEach { d ->
                        OutlinedButton({ vm.bleConnect(d); vm.bleRunCommand(layout) }, Modifier.fillMaxWidth()) {
                            Text(runCatching { d.name }.getOrNull() ?: d.address)
                        }
                    }
                }
            }
            HidPhase.REGISTERING, HidPhase.WAITING_DEVICE, HidPhase.CONNECTING, HidPhase.CONNECTED, HidPhase.TYPING -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                    Text(hid.message ?: tr("Trabajando…", "Working…"), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(vm::bleDisconnect) { Text(tr("Cancelar", "Cancel")) }
            }
        }
    }
}
