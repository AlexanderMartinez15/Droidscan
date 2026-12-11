package com.droidscan.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

/** Idioma de la interfaz y de los reportes. Se resuelve en tiempo de ejecución (cambio sin reiniciar). */
enum class Lang { ES, EN;
    fun t(es: String, en: String) = if (this == ES) es else en
    companion object {
        fun resolve(pref: String): Lang = when (pref) {
            "es" -> ES
            "en" -> EN
            else -> if (Locale.getDefault().language == "es") ES else EN
        }
    }
}

val LocalLang = staticCompositionLocalOf { Lang.ES }

@Composable
fun tr(es: String, en: String): String = LocalLang.current.t(es, en)
