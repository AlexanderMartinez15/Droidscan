package com.droidscan.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class AppSettings(
    val businessName: String = "",
    val businessContact: String = "",
    val technicianName: String = "",
    val language: String = "system",
    val autoPdf: Boolean = true,
    val inboxTreeUri: String? = null,
    val agentInstalledVersion: String? = null,
    val hasLogo: Boolean = false,
    val bleLayout: String = "ES_LATAM"
)

class SettingsStore(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("droidscan", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state
    val logoFile: File get() = File(ctx.filesDir, "business_logo.png")

    private fun load() = AppSettings(
        p.getString("business", "") ?: "", p.getString("contact", "") ?: "", p.getString("tech", "") ?: "",
        p.getString("lang", "system") ?: "system", p.getBoolean("autoPdf", true), p.getString("inbox", null),
        p.getString("agentVer", null), File(ctx.filesDir, "business_logo.png").exists(), p.getString("bleLayout", "ES_LATAM") ?: "ES_LATAM"
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val n = block(_state.value)
        p.edit().putString("business", n.businessName).putString("contact", n.businessContact).putString("tech", n.technicianName).putString("bleLayout", n.bleLayout)
            .putString("lang", n.language).putBoolean("autoPdf", n.autoPdf).putString("inbox", n.inboxTreeUri)
            .putString("agentVer", n.agentInstalledVersion).apply()
        _state.value = n.copy(hasLogo = logoFile.exists())
    }

    /** Copia el logo elegido (galería) a almacenamiento interno, reescalado a 512 px máx. */
    fun setLogo(uri: Uri?) {
        if (uri == null) { logoFile.delete() } else {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                val bmp = android.graphics.BitmapFactory.decodeStream(input) ?: return
                val scale = minOf(1f, 512f / maxOf(bmp.width, bmp.height))
                val out = android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
                logoFile.outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        _state.value = _state.value.copy(hasLogo = logoFile.exists())
    }
}
