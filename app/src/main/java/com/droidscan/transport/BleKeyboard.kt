package com.droidscan.transport

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executor

enum class HidPhase { IDLE, REGISTERING, WAITING_DEVICE, CONNECTING, CONNECTED, TYPING, DONE, ERROR, UNAVAILABLE }
data class HidState(val phase: HidPhase = HidPhase.IDLE, val message: String? = null)

/**
 * Hace que el teléfono se presente ante la PC como un teclado Bluetooth (perfil HID de Android,
 * disponible sin root desde Android 9) para escribir, sin tocar la PC, el comando que descarga y
 * ejecuta el agente. No es un atajo de seguridad: simula exactamente las teclas que un técnico
 * pulsaría a mano, incluida la tecla Enter con la que Windows acepta su propio aviso de permisos
 * (UAC) — ese aviso sigue apareciendo y el teclado solo "pulsa Entrar" sobre su botón por defecto,
 * igual que lo haría un teclado físico conectado a la PC.
 *
 * Requiere: la PC ya emparejada por Bluetooth con el teléfono (se hace una vez, desde Ajustes del
 * sistema — Android no permite a una app emparejar en silencio, y eso es intencional).
 */
class BleKeyboard(private val ctx: Context) {
    companion object {
        private const val REPORT_ID = 1
        /** Descriptor HID estándar de teclado "boot protocol": 8 modificadores + 6 teclas simultáneas. */
        private val DESCRIPTOR = byteArrayOf(
            0x05.toByte(), 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01, 0x85.toByte(), REPORT_ID.toByte(),
            0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(), 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
            0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81.toByte(), 0x00,
            0xC0.toByte()
        )
    }

    private val _state = MutableStateFlow(HidState())
    val state: StateFlow<HidState> = _state
    private var proxy: BluetoothHidDevice? = null
    private var target: BluetoothDevice? = null
    private val mainExec: Executor = ContextCompat.getMainExecutor(ctx)

    fun available(): Boolean =
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) &&
            (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter != null

    fun hasPermission(): Boolean = if (Build.VERSION.SDK_INT >= 31)
        ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED else true

    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<BluetoothDevice> {
        if (!hasPermission()) return emptyList()
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return emptyList()
        return adapter.bondedDevices?.toList().orEmpty()
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) _state.value = HidState(HidPhase.CONNECTED, "Conectado como teclado")
            else if (state == BluetoothProfile.STATE_DISCONNECTED && _state.value.phase != HidPhase.DONE)
                _state.value = HidState(HidPhase.ERROR, "La PC cerró la conexión Bluetooth")
        }
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (registered) connectTo(target) else _state.value = HidState(HidPhase.ERROR, "No se pudo registrar el perfil de teclado")
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectTo(device: BluetoothDevice?) {
        device ?: return
        _state.value = HidState(HidPhase.CONNECTING, "Conectando a ${device.name ?: device.address}…")
        proxy?.connect(device)
    }

    /** Registra el teléfono como teclado HID y se conecta al dispositivo ya emparejado. */
    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        if (!available()) { _state.value = HidState(HidPhase.UNAVAILABLE, "Este teléfono no tiene Bluetooth"); return }
        if (!hasPermission()) { _state.value = HidState(HidPhase.ERROR, "Falta el permiso de Bluetooth"); return }
        target = device
        _state.value = HidState(HidPhase.REGISTERING, "Registrando teléfono como teclado…")
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        adapter?.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profileId: Int, p: BluetoothProfile?) {
                val hid = p as? BluetoothHidDevice ?: return
                proxy = hid
                val sdp = BluetoothHidDeviceAppSdpSettings("DroidScan Keyboard", "Teclado virtual de DroidScan", "DroidScan",
                    BluetoothHidDevice.SUBCLASS1_KEYBOARD, DESCRIPTOR)
                val qos = BluetoothHidDeviceAppQosSettings(BluetoothHidDeviceAppQosSettings.SERVICE_GUARANTEED, 800, 9, 0, 11250, 11250)
                hid.registerApp(sdp, qos, qos, mainExec, callback)
            }
            override fun onServiceDisconnected(profileId: Int) { proxy = null }
        }, BluetoothProfile.HID_DEVICE)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        runCatching { target?.let { proxy?.disconnect(it) }; proxy?.unregisterApp() }
        _state.value = HidState(HidPhase.IDLE)
    }

    @SuppressLint("MissingPermission")
    private suspend fun press(modifiers: Int, usage: Int) {
        val d = target ?: return; val p = proxy ?: return
        val report = byteArrayOf(modifiers.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)
        p.sendReport(d, REPORT_ID, report)
        delay(12)
        p.sendReport(d, REPORT_ID, ByteArray(8)) // soltar todas las teclas
        delay(12)
    }

    /** Win+R, escribe el texto con la distribución elegida, Enter; espera y pulsa Enter otra vez (acepta UAC). */
    suspend fun typeRunCommand(text: String, layout: KbLayout, onProgress: (String) -> Unit) {
        _state.value = HidState(HidPhase.TYPING, "Abriendo Ejecutar (Win+R)…"); onProgress("Win+R")
        press(Hid.MOD_GUI, Hid.KEY_R); delay(400)
        onProgress("Escribiendo comando…")
        for (c in text) { val k = KeyboardLayout.map(layout, c) ?: continue; press(k.modifiers, k.usage) }
        delay(150); press(Hid.MOD_NONE, Hid.KEY_ENTER)
        onProgress("Esperando el aviso de permisos de Windows (UAC)…"); delay(2500)
        press(Hid.MOD_NONE, Hid.KEY_ENTER) // acepta el botón "Sí" por defecto del UAC, si aparece
        _state.value = HidState(HidPhase.DONE, "Comando enviado")
    }
}
