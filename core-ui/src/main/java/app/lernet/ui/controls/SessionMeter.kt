package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.TrafficUnits
import kotlin.math.ln
import kotlinx.coroutines.delay

internal val sendingInk = Color(0xffffc285)
internal val receivingInk = Color(0xff90ebce)
internal fun speed(bps: Long?) = bps?.let(TrafficUnits::rate) ?: "—"

@Composable
fun sessionMeterSlot(
    trail: SessionTrail?,
    openJournal: (() -> Unit)?,
    openNear: ((Long) -> Unit)? = null
): (@Composable () -> Unit)? {
    if (trail == null) return null
    // Keep sample changes inside the meter. Only a new or cleared history changes the power bay.
    val sample = trail.latest.collectAsState()
    val present by remember(sample) { derivedStateOf { sample.value != null } }
    if (!present) return null
    // The meter moves from one bay to another as the available width changes.
    var open by remember(trail) { mutableStateOf(false) }
    if (open) SessionHistoryDialog(trail, openJournal, openNear, close = { open = false })
    return { SessionMeter(trail, sample.value) { open = true } }
}

/** A missing tick must expire even when all other inputs to the display stay unchanged. */
@Composable
internal fun freshReading(trail: SessionTrail, point: SessionTrail.Point): Boolean {
    var fresh by remember(trail, point) { mutableStateOf(trail.ageMs(point) in 0..SessionTrail.MAX_MS) }
    LaunchedEffect(trail, point) {
        val elapsed = trail.ageMs(point)
        if (elapsed in 0..SessionTrail.MAX_MS) delay(SessionTrail.MAX_MS + 1 - elapsed)
        fresh = false
    }
    return fresh
}

@Composable
private fun SessionMeter(trail: SessionTrail, latest: SessionTrail.Point?, open: () -> Unit) {
    val point = latest ?: return
    val fresh = freshReading(trail, point)
    if (point.status == VpnStatus.OFF) {
        LaunchedEffect(trail, point) {
            delay((SessionTrail.HISTORY_MS + 1 - trail.ageMs(point)).coerceAtLeast(0))
            trail.snapshot()
        }
    }
    val up = point.upBps.takeIf { fresh }
    val down = point.downBps.takeIf { fresh }
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(top = 3.dp).clip(InstrumentShapes.small).phosphorDisplay()
            .clickable(role = Role.Button, onClickLabel = "Открыть историю связи") { open() }
            .testTag("session_meter").heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val split = maxWidth < 285.dp * scale
        val narrow = maxWidth < 404.dp * scale
        val rateStyle = if (split) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
        val history: @Composable () -> Unit = {
            Text(
                if (narrow && !split) "История  ›" else "История связи  ›", color = LightGuide.phosphor,
                fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (split) 4.dp else 10.dp)
            ) {
                if (point.status != VpnStatus.OFF) {
                    Text("↑ " + speed(up), Modifier.weight(1f), color = sendingInk, style = rateStyle)
                    Text(
                        "↓ " + speed(down), Modifier.weight(1f), color = receivingInk, style = rateStyle,
                        textAlign = if (split) TextAlign.End else TextAlign.Start
                    )
                } else {
                    Text("Последний сеанс", Modifier.weight(1f), color = LightGuide.muted, style = MaterialTheme.typography.labelMedium)
                }
                if (!split) history()
            }
            TrafficConductors(up, down, trail, point)
            if (split) history()
        }
    }
}

/** Each positive delta launches one pulse. An idle, reset, expired or unmeasured counter cannot animate. */
@Composable
private fun TrafficConductors(up: Long?, down: Long?, trail: SessionTrail, point: SessionTrail.Point) {
    val reduced = LocalInstrumentMotionReduced.current
    val phase = remember { Animatable(1f) }
    val active = maxOf(up ?: 0L, down ?: 0L)
    LaunchedEffect(trail, point, reduced, active) {
        if (!reduced && active > 0L && trail.ageMs(point) in 0L..1_500L) {
            phase.snapTo(0f)
            phase.animateTo(1f, tween((940 - ln(active.toDouble() + 1.0) * 29).toInt().coerceIn(380, 930), easing = LinearEasing))
        } else {
            phase.snapTo(1f)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(17.dp).testTag("traffic_conductors")) {
        val px = 1.dp.toPx()
        val margin = 4 * px
        val span = size.width - 2 * margin
        if (span <= 0f) return@Canvas
        fun trace(y: Float, bytes: Long?, positive: Boolean, ink: Color) {
            val a = Offset(margin, y)
            val b = Offset(margin + span, y)
            drawLine(Color(0xff050d10), a, b, 4f * px)
            drawLine(Color(0xff9a6946), a, b, 1.9f * px)
            drawLine(Color(0xffd0a079), a - Offset(0f, .5f * px), b - Offset(0f, .5f * px), .5f * px)
            for (at in listOf(a, Offset(center.x, y), b)) {
                drawCircle(Color(0xffbf8857), 3.2f * px, at)
                drawCircle(Color(0xff102120), 2f * px, at)
            }
            if (bytes == null || bytes <= 0L) return
            val strength = (ln(bytes.toDouble() + 1.0) / 18).toFloat().coerceIn(.18f, 1f)
            drawLine(ink.copy(alpha = .27f + strength * .49f), a, b, 1.25f * px)
            drawCircle(ink, 1.65f * px, if (positive) b else a)
            val t = phase.value
            if (reduced || t >= 1f) return
            val head = if (positive) t else 1 - t
            val tail = (head + (if (positive) -1 else 1) * (.08f + .12f * strength)).coerceIn(0f, 1f)
            val here = Offset(margin + span * head, y)
            val start = Offset(margin + span * tail, y)
            if (start != here) {
                val gradient = Brush.linearGradient(listOf(Color.Transparent, ink), start, here)
                drawLine(gradient, start, here, 2.4f * px, StrokeCap.Round)
            }
            val glow = px * (5f + strength * 4f)
            drawCircle(Brush.radialGradient(listOf(ink, Color.Transparent), here, glow), glow, here)
            drawCircle(Color.White, 1.35f * px, here)
        }
        trace(size.height * .25f, up, true, sendingInk)
        trace(size.height * .75f, down, false, receivingInk)
    }
}
