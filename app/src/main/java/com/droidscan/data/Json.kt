package com.droidscan.data

import org.json.JSONArray
import org.json.JSONObject

// Accesores tolerantes: PowerShell 5.1 puede serializar null, números como texto o arreglos de 1 elemento como objeto.
fun JSONObject?.str(k: String): String? {
    if (this == null || !has(k) || isNull(k)) return null
    return opt(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
}
fun JSONObject?.dbl(k: String): Double? {
    if (this == null || !has(k) || isNull(k)) return null
    return when (val v = opt(k)) { is Number -> v.toDouble(); is String -> v.replace(',', '.').toDoubleOrNull(); else -> null }
}
fun JSONObject?.lng(k: String): Long? = dbl(k)?.toLong()
fun JSONObject?.int(k: String): Int? = dbl(k)?.toInt()
fun JSONObject?.bool(k: String): Boolean? {
    if (this == null || !has(k) || isNull(k)) return null
    return when (val v = opt(k)) { is Boolean -> v; is String -> v.equals("true", true); is Number -> v.toInt() != 0; else -> null }
}
fun JSONObject?.obj(k: String): JSONObject? = if (this == null || isNull(k)) null else optJSONObject(k)
fun JSONObject?.objs(k: String): List<JSONObject> {
    if (this == null || !has(k) || isNull(k)) return emptyList()
    return when (val v = opt(k)) {
        is JSONArray -> (0 until v.length()).mapNotNull { v.optJSONObject(it) }
        is JSONObject -> listOf(v)
        else -> emptyList()
    }
}
fun JSONObject?.strs(k: String): List<String> {
    if (this == null || !has(k) || isNull(k)) return emptyList()
    return when (val v = opt(k)) {
        is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it)?.toString()?.takeIf { s -> s != "null" && s.isNotBlank() } }
        is String -> listOf(v)
        else -> emptyList()
    }
}
fun JSONObject?.ints(k: String): List<Int> = strs(k).mapNotNull { it.toDoubleOrNull()?.toInt() }
