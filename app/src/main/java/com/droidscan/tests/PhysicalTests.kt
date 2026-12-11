package com.droidscan.tests

import com.droidscan.data.Diagnosis
import com.droidscan.i18n.Lang
import org.json.JSONObject

enum class TestStatus { PASS, FAIL, WARNING, NOT_AVAILABLE, SKIPPED, RESTRICTED, PENDING;
    fun label(l: Lang) = when (this) {
        PASS -> "PASS"; FAIL -> "FAIL"; WARNING -> "WARNING"; NOT_AVAILABLE -> "NOT AVAILABLE"
        SKIPPED -> "SKIPPED"; RESTRICTED -> "RESTRICTED"; PENDING -> l.t("PENDIENTE", "PENDING")
    }
    companion object { fun of(s: String?) = entries.firstOrNull { it.name == s } ?: PENDING }
}

/** Cómo se ejecuta una prueba: página web servida por el teléfono, comando del agente, o ambos. */
data class TestDef(
    val id: String, val es: String, val en: String, val howEs: String, val howEn: String,
    val webTest: String? = null, val agentCmd: String? = null, val intensive: Boolean = false,
    val baselineCmd: Boolean = false
) { fun name(l: Lang) = l.t(es, en); fun how(l: Lang) = l.t(howEs, howEn) }

object PhysicalTests {
    val all = listOf(
        TestDef("screen", "Pantalla y píxeles muertos", "Display & dead pixels",
            "Se muestran colores sólidos a pantalla completa en la PC. Busque píxeles muertos, manchas o brillo desigual.",
            "Solid colors are shown full-screen on the PC. Look for dead pixels, blotches or uneven backlight.", webTest = "screen"),
        TestDef("keyboard", "Teclado", "Keyboard", "Pulse todas las teclas en la página de prueba de la PC.", "Press every key on the PC test page.", webTest = "keyboard"),
        TestDef("mouse", "Mouse y touchpad", "Mouse & touchpad", "Dibuje, pulse los tres botones, doble clic y desplazamiento.", "Draw, press all three buttons, double click and scroll.", webTest = "mouse"),
        TestDef("touch", "Pantalla táctil", "Touchscreen", "Toque todas las celdas. Si no hay pantalla táctil se marca NOT AVAILABLE.", "Touch every cell. Without a touchscreen it is marked NOT AVAILABLE.", webTest = "touch"),
        TestDef("speakers", "Altavoces", "Speakers", "La PC reproduce voz y tonos izquierdo/derecho. Confirme lo que escucha.", "The PC plays speech and left/right tones. Confirm what you hear.", webTest = "audio", agentCmd = "speaker_tts"),
        TestDef("microphone", "Micrófono", "Microphone", "Se abre Configuración › Sonido en la PC. Hable y observe la barra de entrada.", "Settings › Sound opens on the PC. Speak and watch the input level bar.", agentCmd = "open_mic"),
        TestDef("webcam", "Cámara web", "Webcam", "Se abre la app Cámara de Windows. Verifique imagen, enfoque y color.", "The Windows Camera app opens. Check image, focus and color.", agentCmd = "open_camera"),
        TestDef("usb", "Puertos USB", "USB ports", "1) Tome la referencia. 2) Conecte un dispositivo (memoria, mouse) en cada puerto y pulse Comprobar.", "1) Take baseline. 2) Plug a device into each port and press Check.", agentCmd = "usb_snapshot", baselineCmd = true),
        TestDef("ethernet", "Puerto Ethernet", "Ethernet port", "Conecte un cable de red a un router/switch y ejecute. Se prueba enlace y gateway local.", "Plug a network cable into a router/switch and run. Link and local gateway are tested.", agentCmd = "network_test"),
        TestDef("wifi", "WiFi", "Wi-Fi", "Se verifica el adaptador, la señal y el gateway local (sin Internet).", "Adapter, signal and local gateway are checked (no Internet).", agentCmd = "network_test"),
        TestDef("bluetooth", "Bluetooth", "Bluetooth", "Se verifica el radio Bluetooth y su servicio.", "The Bluetooth radio and service are checked.", agentCmd = "bluetooth_status"),
        TestDef("fans", "Ventiladores", "Fans", "Se leen RPM si el hardware las expone. Escuche ruido o vibración anormal.", "RPM are read if exposed by hardware. Listen for abnormal noise or vibration.", agentCmd = "fans_info"),
        TestDef("charger", "Cargador", "Charger", "Durante 30 s desconecte y vuelva a conectar el cargador.", "Within 30 s unplug and reconnect the charger.", agentCmd = "charger_watch"),
        TestDef("cpu_stress", "Estrés de CPU (30 s)", "CPU stress (30 s)", "Carga intensiva en todos los hilos; mide rendimiento, temperatura y estrangulamiento.", "Heavy load on all threads; measures throughput, temperature and throttling.", agentCmd = "cpu_stress", intensive = true),
        TestDef("sfc", "Verificación SFC", "SFC verification", "Ejecuta sfc /verifyonly (no repara). Tarda 10–20 min y escribe en el registro CBS.", "Runs sfc /verifyonly (no repair). Takes 10–20 min and writes to the CBS log.", agentCmd = "sfc_verify", intensive = true)
    )
    fun byId(id: String) = all.first { it.id == id }

    /** Estado que no depende del técnico: componente inexistente en este equipo. */
    fun notApplicable(id: String, d: Diagnosis?): Boolean {
        d ?: return false
        return when (id) {
            "charger" -> !d.hasBattery
            "touch" -> d.devices?.touch == false
            "webcam" -> d.devices != null && d.devices.cameras.isEmpty()
            "bluetooth" -> d.devices != null && d.devices.bluetooth.isEmpty()
            "ethernet" -> d.adapters.isNotEmpty() && d.adapters.none { it.type == "Ethernet" }
            "wifi" -> d.adapters.isNotEmpty() && d.adapters.none { it.type == "WiFi" }
            else -> false
        }
    }

    /** Sugerencia automática a partir del resultado del agente o de la página web. El técnico decide. */
    fun suggest(testId: String, data: JSONObject?, ok: Boolean, message: String?, baseline: Set<String>? = null): Pair<TestStatus?, String> {
        if (!ok) return (if (message?.startsWith("RESTRICTED") == true) TestStatus.RESTRICTED else null) to (message ?: "")
        data ?: return null to (message ?: "")
        return when (testId) {
            "ethernet", "wifi" -> {
                val type = if (testId == "ethernet") "Ethernet" else "WiFi"
                val ads = (0 until (data.optJSONArray("adapters")?.length() ?: 0)).map { data.getJSONArray("adapters").getJSONObject(it) }.filter { it.optString("type") == type }
                when {
                    ads.isEmpty() -> TestStatus.NOT_AVAILABLE to "No adapter"
                    ads.any { it.optString("status") == "Up" && it.optBoolean("gatewayReachable", false) } -> {
                        val a = ads.first { it.optString("status") == "Up" }
                        TestStatus.PASS to "${a.optString("name")} ${a.optLong("linkSpeedBps") / 1_000_000} Mbps, gateway ${a.opt("gatewayLatencyMs")} ms"
                    }
                    ads.any { it.optString("status") == "Up" } -> TestStatus.WARNING to "Link up, gateway unreachable"
                    else -> TestStatus.WARNING to "Link down (${ads.joinToString { it.optString("status") }})"
                }
            }
            "bluetooth" -> {
                val radios = data.optJSONArray("radios")
                when {
                    radios == null || radios.length() == 0 -> TestStatus.NOT_AVAILABLE to "No radio"
                    (0 until radios.length()).any { radios.getJSONObject(it).optInt("errorCode") != 0 } -> TestStatus.FAIL to "Device error"
                    data.optString("service") == "Running" -> TestStatus.PASS to "Radio OK, bthserv Running"
                    else -> TestStatus.WARNING to "bthserv: ${data.optString("service")}"
                }
            }
            "charger" -> when {
                !data.optBoolean("batteryPresent", true) -> TestStatus.NOT_AVAILABLE to "No battery"
                data.optBoolean("sawAc") && data.optBoolean("sawBattery") -> TestStatus.PASS to "AC detected, ${data.optInt("transitions")} transitions"
                data.optBoolean("sawAc") -> TestStatus.WARNING to "AC always on (charger was not unplugged)"
                else -> TestStatus.FAIL to "AC adapter never detected"
            }
            "cpu_stress" -> {
                val tMax = data.optDouble("tempMaxC", Double.NaN); val pMin = data.optInt("perfPercentMin", -1); val whea = data.optInt("wheaDuringTest", 0)
                val txt = "${data.optDouble("mbPerSec")} MB/s, perf min ${if (pMin >= 0) "$pMin%" else "n/a"}, Tmax ${if (tMax.isNaN()) "n/a" else "$tMax °C"}"
                when { whea > 0 || (!tMax.isNaN() && tMax >= 95) -> TestStatus.FAIL to txt; pMin in 0..49 || (!tMax.isNaN() && tMax >= 88) -> TestStatus.WARNING to txt; else -> TestStatus.PASS to txt }
            }
            "sfc" -> when (if (data.isNull("violationsFound")) null else data.optBoolean("violationsFound")) {
                true -> TestStatus.FAIL to data.optString("tail"); false -> TestStatus.PASS to data.optString("tail"); else -> TestStatus.WARNING to data.optString("tail")
            }
            "fans" -> {
                val fans = data.optJSONArray("fans"); val rpm = (0 until (fans?.length() ?: 0)).map { fans!!.getJSONObject(it).optInt("rpm") }
                if (rpm.any { it > 0 }) TestStatus.PASS to "RPM: ${rpm.joinToString()}" else null to "RPM not exposed by hardware"
            }
            "usb" -> {
                val devs = data.optJSONArray("devices"); val ids = (0 until (devs?.length() ?: 0)).map { devs!!.getJSONObject(it) }
                if (baseline == null) null to "Baseline: ${ids.size} devices"
                else { val new = ids.filter { it.optString("id") !in baseline }
                    if (new.isNotEmpty()) TestStatus.PASS to "New: " + new.joinToString { it.optString("name") } else null to "No new device detected" }
            }
            "webcam" -> if ((data.optJSONArray("cameras")?.length() ?: 0) == 0) TestStatus.NOT_AVAILABLE to "No camera" else null to ""
            "microphone" -> if ((data.optJSONArray("inputs")?.length() ?: 0) == 0) TestStatus.WARNING to "No input endpoint" else null to (message ?: "")
            else -> null to (message ?: "")
        }
    }
}
