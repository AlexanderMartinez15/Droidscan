package com.droidscan.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidscan.analysis.Fmt
import com.droidscan.analysis.Severity
import com.droidscan.i18n.LocalLang
import com.droidscan.tests.TestStatus
import com.droidscan.ui.theme.*

@Composable
fun ScoreRing(score: Int?, size: Dp = 168.dp, stroke: Dp = 14.dp, caption: String? = "Health Score") {
    val target = (score ?: 0) / 100f
    val p by animateFloatAsState(target, tween(1400, easing = FastOutSlowInEasing), label = "ring")
    val color = scoreColor(score)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = stroke.toPx(); val inset = s / 2
            drawArc(Line, 0f, 360f, false, Offset(inset, inset), Size(this.size.width - s, this.size.height - s), style = Stroke(s))
            drawArc(color, -90f, 360f * p, false, Offset(inset, inset), Size(this.size.width - s, this.size.height - s), style = Stroke(s, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (score == null) "--" else "${(p * 100).toInt()}", fontSize = (size.value / 3.6f).sp, fontWeight = FontWeight.Bold, color = TextMain)
            if (caption != null) Text(caption, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
    }
}

@Composable
fun Bar(value: Float, color: Color, modifier: Modifier = Modifier) {
    val p by animateFloatAsState(value.coerceIn(0f, 1f), tween(1000), label = "bar")
    LinearProgressIndicator(progress = { p }, modifier = modifier.height(8.dp).clip(RoundedCornerShape(4.dp)), color = color, trackColor = Line, drawStopIndicator = {})
}

@Composable
fun Chip(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(text, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}
@Composable fun StatusChip(s: TestStatus) = Chip(s.label(LocalLang.current), statusColor(s))
@Composable fun SeverityChip(s: Severity) = Chip(Fmt.sev(LocalLang.current, s), severityColor(s))

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Surface1)) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) { Text(title, style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(10.dp)) }
            content()
        }
    }
}

@Composable
fun KV(label: String, value: String?, valueColor: Color = TextMain) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.42f))
        Text(value ?: Fmt.na(LocalLang.current), color = if (value == null) Neutral else valueColor, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.58f))
    }
}

@Composable
fun StepRow(done: Boolean, text: String, detail: String? = null, active: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(if (done) Good else if (active) Action else Line), contentAlignment = Alignment.Center) {
            Text(if (done) "✓" else "", color = Color.White, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = if (done) TextMain else TextMain.copy(alpha = 0.85f))
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = TextMuted)
        }
    }
}

/** Animación de escaneo: ondas concéntricas que salen del icono de la PC. */
@Composable
fun ScanPulse(size: Dp = 200.dp, color: Color = Action, label: String = "") {
    val t = rememberInfiniteTransition(label = "scan")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "phase")
    val sweep by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "sweep")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2
            for (i in 0 until 3) { val f = (phase + i / 3f) % 1f; drawCircle(color.copy(alpha = (1 - f) * 0.5f), r * (0.35f + 0.65f * f), style = Stroke(2.dp.toPx())) }
            drawArc(color.copy(alpha = 0.35f), sweep, 60f, true, Offset(r * 0.15f, r * 0.15f), Size(r * 1.7f, r * 1.7f))
        }
        Text(label, color = TextMain, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    }
}
