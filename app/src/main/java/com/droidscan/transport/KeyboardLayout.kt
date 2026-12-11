package com.droidscan.transport

/**
 * Traduce caracteres a códigos de tecla USB HID (Usage ID) + modificadores, según la distribución
 * de teclado configurada en la PC de destino. Un teclado HID envía la TECLA FÍSICA pulsada; es
 * Windows quien decide qué carácter produce según su distribución activa. Por eso, si se elige
 * la distribución equivocada, pueden salir símbolos distintos a los esperados.
 *
 * Solo cubre los caracteres que usa el comando de arranque del agente (letras, dígitos, espacio,
 * ":", "/", "\", "$", """, ";", ".", "-", "_"), no un teclado completo.
 */
enum class KbLayout(val label: String) { US_QWERTY("English (US)"), ES_LATAM("Español (Latinoamérica)"), ES_SPAIN("Español (España)") }

object Hid {
    const val MOD_NONE = 0x00; const val MOD_SHIFT = 0x02; const val MOD_ALT_GR = 0x40 // right-Alt = AltGr
    const val KEY_NONE = 0x00
    const val KEY_ENTER = 0x28; const val KEY_ESC = 0x29; const val KEY_TAB = 0x2B
    const val KEY_LEFT_GUI = 0xE3 // tecla Windows (se envía como bit de modificador, no como keycode)
    const val MOD_GUI = 0x08
    const val KEY_R = 0x15
}

/** Un carácter mapeado a una tecla física + los modificadores que hay que mantener presionados. */
data class KeyPress(val modifiers: Int, val usage: Int)

object KeyboardLayout {
    // Usage IDs de las teclas alfanuméricas en el diagrama QWERTY físico (independiente de idioma).
    private val letters = "abcdefghijklmnopqrstuvwxyz".mapIndexed { i, c -> c to (0x04 + i) }.toMap()
    private val digitsRow = mapOf('1' to 0x1E, '2' to 0x1F, '3' to 0x20, '4' to 0x21, '5' to 0x22, '6' to 0x23, '7' to 0x24, '8' to 0x25, '9' to 0x26, '0' to 0x27)

    /** Posiciones físicas usadas para símbolos; el carácter que producen depende de la distribución. */
    private const val POS_MINUS = 0x2D       // US: - _     ES: ' ?
    private const val POS_EQUAL = 0x2E       // US: = +     ES: ¡ ¿
    private const val POS_SEMI = 0x33        // US: ; :     ES: ñ Ñ
    private const val POS_QUOTE = 0x34       // US: ' "     ES: ´ ¨
    private const val POS_SLASH = 0x38       // US: / ?     ES: - _
    private const val POS_BACKSLASH = 0x31   // US: \ |     ES(Latam): { }   ES(España): ç Ç
    private const val POS_NON_US = 0x64      // teclado ISO: tecla extra junto a Shift izquierdo
    private const val POS_2 = 0x1F           // fila de dígitos, tecla "2"

    fun map(layout: KbLayout, c: Char): KeyPress? {
        letters[c.lowercaseChar()]?.let { return KeyPress(if (c.isUpperCase()) Hid.MOD_SHIFT else Hid.MOD_NONE, it) }
        digitsRow[c]?.let { return KeyPress(Hid.MOD_NONE, it) }
        if (c == ' ') return KeyPress(Hid.MOD_NONE, 0x2C)
        if (c == '.') return KeyPress(Hid.MOD_NONE, 0x37)
        return when (layout) {
            KbLayout.US_QWERTY -> when (c) {
                ':' -> KeyPress(Hid.MOD_SHIFT, POS_SEMI); ';' -> KeyPress(Hid.MOD_NONE, POS_SEMI)
                '/' -> KeyPress(Hid.MOD_NONE, POS_SLASH); '\\' -> KeyPress(Hid.MOD_NONE, POS_BACKSLASH)
                '$' -> KeyPress(Hid.MOD_SHIFT, 0x21); '"' -> KeyPress(Hid.MOD_SHIFT, POS_QUOTE)
                '-' -> KeyPress(Hid.MOD_NONE, POS_MINUS); '_' -> KeyPress(Hid.MOD_SHIFT, POS_MINUS)
                else -> null
            }
            KbLayout.ES_LATAM -> when (c) {
                // Distribución "Latinoamérica" de Windows: ':' está en Shift+ñ (POS_SEMI); '/' y '-' comparten la tecla junto al punto.
                ':' -> KeyPress(Hid.MOD_SHIFT, POS_SEMI); ';' -> KeyPress(Hid.MOD_NONE, POS_SEMI)
                '/' -> KeyPress(Hid.MOD_SHIFT, POS_SLASH); '-' -> KeyPress(Hid.MOD_NONE, POS_SLASH)
                '\\' -> KeyPress(Hid.MOD_ALT_GR, POS_NON_US); '"' -> KeyPress(Hid.MOD_SHIFT, POS_QUOTE)
                '$' -> KeyPress(Hid.MOD_NONE, POS_BACKSLASH); '_' -> KeyPress(Hid.MOD_SHIFT, POS_MINUS)
                else -> null
            }
            KbLayout.ES_SPAIN -> when (c) {
                ':' -> KeyPress(Hid.MOD_SHIFT, POS_SEMI); ';' -> KeyPress(Hid.MOD_NONE, POS_SEMI)
                '/' -> KeyPress(Hid.MOD_SHIFT, POS_SLASH); '-' -> KeyPress(Hid.MOD_NONE, POS_SLASH)
                '\\' -> KeyPress(Hid.MOD_ALT_GR, POS_NON_US); '"' -> KeyPress(Hid.MOD_SHIFT, 0x1F)
                '$' -> KeyPress(Hid.MOD_ALT_GR, 0x21); '_' -> KeyPress(Hid.MOD_SHIFT, POS_MINUS)
                else -> null
            }
        }
    }

    /** true si TODOS los caracteres del texto tienen mapeo conocido para esa distribución. */
    fun supports(layout: KbLayout, text: String): Boolean = text.all { map(layout, it) != null }
    fun unsupportedChars(layout: KbLayout, text: String): List<Char> = text.filter { map(layout, it) == null }.toList().distinct()
}
