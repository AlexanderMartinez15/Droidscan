package com.droidscan.transport

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface

data class UsbLinkState(
    val cableConnected: Boolean = false,   // USB conectado a un host (la PC)
    val dataMode: String? = null,          // mtp / rndis / ncm / ptp / charging
    val tetherInterface: String? = null,   // rndis0, ncm0, usb0…
    val tetherIp: String? = null           // IP del teléfono en el enlace USB (gateway de la PC)
)

/**
 * Detecta el cable y el modo USB mediante el broadcast persistente android.hardware.usb.action.USB_STATE
 * (lo emite el sistema; no requiere permisos) y la interfaz de anclaje USB enumerando NetworkInterface.
 * Nota: Android NO permite a apps sin privilegios activar el anclaje USB; se abre la pantalla de ajustes.
 */
class UsbLinkMonitor(private val ctx: Context, private val scope: CoroutineScope) {
    companion object {
        private const val USB_STATE = "android.hardware.usb.action.USB_STATE"
        fun isTetherInterface(name: String) = Regex("^(rndis|ncm|usb|eth_usb)\\d*").containsMatchIn(name)
    }
    private val _state = MutableStateFlow(UsbLinkState())
    val state: StateFlow<UsbLinkState> = _state

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                USB_STATE -> {
                    val connected = i.getBooleanExtra("connected", false)
                    val mode = listOf("rndis", "ncm", "mtp", "ptp", "midi").firstOrNull { i.getBooleanExtra(it, false) } ?: if (connected) "charging" else null
                    _state.value = _state.value.copy(cableConnected = connected, dataMode = mode)
                }
                Intent.ACTION_BATTERY_CHANGED -> if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == BatteryManager.BATTERY_PLUGGED_USB && !_state.value.cableConnected)
                    _state.value = _state.value.copy(cableConnected = true)
            }
        }
    }

    fun start() {
        val f = IntentFilter().apply { addAction(USB_STATE); addAction(Intent.ACTION_BATTERY_CHANGED) }
        ContextCompat.registerReceiver(ctx, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        scope.launch {
            while (isActive) {
                val (iface, ip) = findTether()
                if (iface != _state.value.tetherInterface || ip != _state.value.tetherIp) _state.value = _state.value.copy(tetherInterface = iface, tetherIp = ip)
                delay(2000)
            }
        }
    }

    private fun findTether(): Pair<String?, String?> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && isTetherInterface(it.name) }
            .firstNotNullOfOrNull { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().firstOrNull()?.let { ni.name to it.hostAddress } }
            ?: (null to null)
    } catch (e: Exception) { null to null }
}
