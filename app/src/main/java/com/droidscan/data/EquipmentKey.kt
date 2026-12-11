package com.droidscan.data

/**
 * Identificador estable de una computadora para agrupar sus visitas en una ficha.
 * Prioridad: número de serie válido → UUID SMBIOS válido → fabricante+modelo+nombre de equipo.
 */
object EquipmentKey {
    private val badSerial = listOf("to be filled", "default", "o.e.m", "oem", "system serial", "not applicable", "not specified",
        "none", "123456789", "chassis serial", "serial number", "invalid", "unknown")
    private val badUuid = setOf("03000200-0400-0500-0006-000700080009", "00000000-0000-0000-0000-000000000000", "FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFFF")

    fun validSerial(s: String?): Boolean {
        val v = s?.trim() ?: return false
        if (v.length < 4 || v.all { it == v[0] }) return false
        val low = v.lowercase()
        return badSerial.none { low.contains(it) }
    }
    fun validUuid(u: String?): Boolean { val v = u?.trim()?.uppercase() ?: return false; return v.length >= 32 && v !in badUuid }

    fun of(i: Identity): String = when {
        validSerial(i.serial) -> "SN:" + i.serial!!.trim().uppercase()
        validUuid(i.uuid) -> "UUID:" + i.uuid!!.trim().uppercase()
        else -> "PC:" + listOf(i.manufacturer, i.model, i.computerName).joinToString("|") { it?.trim()?.uppercase() ?: "" }
    }

    /** Nombre de carpeta legible para Documents/DroidScan/Reportes/<carpeta>/ */
    fun folderName(manufacturer: String, model: String, serial: String, key: String): String {
        val id = if (validSerial(serial)) serial.trim() else key.substringAfter(':').takeLast(8)
        return listOf(manufacturer, model, id).filter { it.isNotBlank() }.joinToString("_")
            .replace(Regex("[^A-Za-z0-9._-]+"), "_").replace(Regex("_+"), "_").trim('_').take(70).ifBlank { "Equipo" }
    }
}
