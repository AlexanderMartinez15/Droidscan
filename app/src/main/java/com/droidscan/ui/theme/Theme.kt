package com.droidscan.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.droidscan.analysis.Severity
import com.droidscan.tests.TestStatus

val Bg = Color(0xFF0F172A)
val Surface1 = Color(0xFF1E293B)
val Surface2 = Color(0xFF273449)
val Line = Color(0xFF334155)
val TextMain = Color(0xFFE2E8F0)
val TextMuted = Color(0xFF94A3B8)
val Good = Color(0xFF22C55E)
val Warn = Color(0xFFEAB308)
val Bad = Color(0xFFEF4444)
val Action = Color(0xFF3B82F6)
val Neutral = Color(0xFF64748B)

fun scoreColor(s: Int?) = when { s == null -> Neutral; s >= 80 -> Good; s >= 60 -> Warn; else -> Bad }
fun statusColor(s: TestStatus) = when (s) { TestStatus.PASS -> Good; TestStatus.WARNING -> Warn; TestStatus.FAIL -> Bad; TestStatus.PENDING -> Line; else -> Neutral }
fun severityColor(s: Severity) = when (s) { Severity.CRITICAL -> Bad; Severity.HIGH -> Color(0xFFF97316); Severity.MEDIUM -> Warn; Severity.LOW -> Action; Severity.INFO -> Neutral }

private val scheme = darkColorScheme(
    primary = Action, onPrimary = Color.White, secondary = Good, tertiary = Warn, error = Bad,
    background = Bg, onBackground = TextMain, surface = Bg, onSurface = TextMain,
    surfaceVariant = Surface1, onSurfaceVariant = TextMuted, surfaceContainer = Surface1, surfaceContainerHigh = Surface2,
    surfaceContainerLow = Surface1, outline = Line, outlineVariant = Line
)
private val base = Typography()
private val type = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
)

@Composable
fun DroidScanTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = type, content = content)
