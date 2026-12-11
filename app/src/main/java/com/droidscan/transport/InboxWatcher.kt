package com.droidscan.transport

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.*

/**
 * Recepción alternativa: el agente copia DroidScan_*.json por MTP a Documents/DroidScan/Inbox.
 * Android 11+ no deja leer archivos creados por otros (la PC) sin autorización explícita,
 * por eso el técnico concede la carpeta una única vez con el selector del sistema (SAF).
 */
class InboxWatcher(private val ctx: Context, private val scope: CoroutineScope, private val treeUri: () -> String?, private val onJson: suspend (String) -> Unit) {
    companion object {
        val INITIAL_URI: Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/DroidScan/Inbox")
    }
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) { runCatching { poll() }; delay(3000) }
        }
    }

    private suspend fun poll() {
        val t = treeUri() ?: return
        val dir = DocumentFile.fromTreeUri(ctx, Uri.parse(t)) ?: return
        for (f in dir.listFiles()) {
            val n = f.name ?: continue
            if (!f.isFile || !n.startsWith("DroidScan_") || !n.endsWith(".json")) continue
            val text = ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: continue
            onJson(text.removePrefix("\uFEFF"))
            f.delete()
        }
    }
}
