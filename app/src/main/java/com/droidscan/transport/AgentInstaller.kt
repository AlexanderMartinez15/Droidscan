package com.droidscan.transport

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

/**
 * Copia el agente portátil a Documents/DroidScan/Agent/ (visible en la PC por MTP) y crea
 * Documents/DroidScan/Inbox/ para la recepción alternativa por archivo. Usa MediaStore (Android 10+ sin permisos).
 */
class AgentInstaller(private val ctx: Context) {
    companion object {
        const val VERSION = "1.1.0"
        const val AGENT_DIR = "Documents/DroidScan/Agent/"
        const val INBOX_DIR = "Documents/DroidScan/Inbox/"
        const val REPORT_DIR = "Documents/DroidScan/Reportes/"
    }
    private val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun install(force: Boolean = false): Boolean = try {
        write(AGENT_DIR, "DroidScan.cmd", "application/octet-stream", ctx.assets.open("agent/DroidScan.cmd").use { it.readBytes() }, force)
        write(AGENT_DIR, "LEEME.txt", "text/plain", ctx.assets.open("agent/LEEME.txt").use { it.readBytes() }, force)
        write(INBOX_DIR, "LEEME.txt", "text/plain", "DroidScan: carpeta de recepción de diagnósticos por MTP. No borrar.\r\n".toByteArray(), false)
        true
    } catch (e: Exception) { false }

    private fun find(dir: String, name: String): Uri? {
        ctx.contentResolver.query(files, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(dir, name), null)?.use { c ->
            if (c.moveToFirst()) return Uri.withAppendedPath(files, c.getLong(0).toString())
        }
        return null
    }

    private fun write(dir: String, name: String, mime: String, bytes: ByteArray, force: Boolean) {
        val existing = find(dir, name)
        if (existing != null) {
            if (!force) return
            ctx.contentResolver.openOutputStream(existing, "wt")?.use { it.write(bytes) }; return
        }
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(files, v) ?: return
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    /** Guarda un reporte en Documents/DroidScan/Reportes/ y devuelve su Uri (compartible con permiso temporal). */
    fun saveReport(name: String, mime: String, bytes: ByteArray, subFolder: String? = null): Uri? {
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, REPORT_DIR + (subFolder?.let { "$it/" } ?: "")); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(files, v) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }
}
