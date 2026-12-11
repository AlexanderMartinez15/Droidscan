package com.droidscan.analysis

import com.droidscan.i18n.Lang
import java.util.Locale

object Fmt {
    fun gb(b: Long?): String? = b?.takeIf { it > 0 }?.let { if (it >= 1_000_000_000_000) String.format(Locale.US, "%.2f TB", it / 1e12) else String.format(Locale.US, "%.1f GB", it / 1_073_741_824.0) }
    fun diskSize(b: Long?): String? = b?.takeIf { it > 0 }?.let { if (it >= 1e12) String.format(Locale.US, "%.2f TB", it / 1e12) else String.format(Locale.US, "%.0f GB", it / 1e9) }
    fun pct(v: Number?) = v?.let { String.format(Locale.US, "%.0f %%", it.toDouble()) }
    fun temp(v: Number?) = v?.let { String.format(Locale.US, "%.0f °C", it.toDouble()) }
    fun mhz(v: Int?) = v?.takeIf { it > 0 }?.let { if (it >= 1000) String.format(Locale.US, "%.2f GHz", it / 1000.0) else "$it MHz" }
    fun speed(bps: Long?) = bps?.takeIf { it > 0 }?.let { if (it >= 1_000_000_000) "${it / 1_000_000_000} Gbps" else "${it / 1_000_000} Mbps" }
    fun date(iso: String?) = iso?.take(10)
    fun na(l: Lang) = l.t("No disponible", "Not available")
    fun yesNo(l: Lang, b: Boolean?) = when (b) { true -> l.t("Sí", "Yes"); false -> l.t("No", "No"); null -> na(l) }
    fun onOff(l: Lang, b: Boolean?) = when (b) { true -> l.t("Activado", "On"); false -> l.t("Desactivado", "Off"); null -> na(l) }
    fun sev(l: Lang, s: Severity) = when (s) { Severity.CRITICAL -> l.t("CRÍTICO", "CRITICAL"); Severity.HIGH -> l.t("ALTO", "HIGH"); Severity.MEDIUM -> l.t("MEDIO", "MEDIUM"); Severity.LOW -> l.t("BAJO", "LOW"); Severity.INFO -> "INFO" }
}

/** Estimación aproximada de tiempo/herramientas para la guía de reparación. Es una referencia, no un dato medido. */
object RepairEstimate {
    fun of(l: Lang, cat: Cat, severity: Severity, needsPart: Boolean): String {
        val part = if (needsPart) l.t("requiere pieza", "requires part") else l.t("sin piezas", "no parts")
        val time = when (cat) {
            Cat.STORAGE -> if (needsPart) l.t("30–60 min instalación", "30–60 min install") else l.t("15–30 min", "15–30 min")
            Cat.CPU -> l.t("30–60 min · limpieza/pasta térmica", "30–60 min · cleaning/thermal paste")
            Cat.RAM -> if (needsPart) l.t("10–20 min instalación", "10–20 min install") else l.t("10–20 min", "10–20 min")
            Cat.OS -> if (severity == Severity.HIGH || severity == Severity.CRITICAL) l.t("30–90 min", "30–90 min") else l.t("10–30 min", "10–30 min")
            Cat.SECURITY -> l.t("10–20 min", "10–20 min")
            Cat.BATTERY -> if (needsPart) l.t("20–40 min instalación", "20–40 min install") else l.t("10–20 min", "10–20 min")
            Cat.PERIPHERALS -> if (needsPart) l.t("15–30 min instalación", "15–30 min install") else l.t("10–20 min", "10–20 min")
        }
        return "$time · $part"
    }
    fun tier(l: Lang, s: Severity) = when (s) {
        Severity.CRITICAL -> l.t("Urgente — antes de entregar el equipo", "Urgent — before returning the device")
        Severity.HIGH -> l.t("Importante — resolver en este servicio", "Important — resolve in this service")
        Severity.MEDIUM -> l.t("Recomendado", "Recommended")
        Severity.LOW -> l.t("Preventivo", "Preventive")
        Severity.INFO -> l.t("Informativo", "Informational")
    }
}
