package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun sessionElapsed(runningSinceEpochMs: Long?, clock: () -> Long = System::currentTimeMillis): String? {
    if (runningSinceEpochMs == null) return null
    val now by produceState(clock(), runningSinceEpochMs) {
        while (true) {
            value = clock()
            delay(1_000)
        }
    }
    val seconds = ((now - runningSinceEpochMs) / 1_000).coerceAtLeast(0)
    val minutes = seconds / 60
    val even = (if (minutes < 60) minutes else minutes % 60).toString().padStart(2, '0')
    return if (minutes < 60) "$even:${(seconds % 60).toString().padStart(2, '0')}"
        else "${minutes / 60}:$even"
}

/** The readout spans both bays. Source selection and power keep separate targets. */
@Composable
fun ConnectionConsole(
    status: String,
    hint: String?,
    signal: Color,
    modifier: Modifier = Modifier,
    power: @Composable (Dp) -> Unit,
    source: (@Composable () -> Unit)? = null,
    actionLabel: String? = null,
    elapsed: String? = null,
    controlLabel: String = "ПИТАНИЕ",
    statusTag: String = "home_state",
    sourceLabel: String = "ИСТОЧНИК",
    sourceCaption: String = "УСТАНОВЛЕН",
    problem: BringIntoViewRequester? = null,
    meter: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxWidth().testTag("home_center").instrumentPlate(fasteners = true)) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val twoBays = source != null && maxWidth >= 566.dp * fontScale
        val horizontalPower = !twoBays && maxWidth >= 288.dp * fontScale
        val diameter = if (twoBays) (maxWidth * .25f).coerceIn(145.dp, 190.dp)
            else (maxWidth * .31f).coerceIn(91.dp, 128.dp)
        Column(Modifier.fillMaxWidth().padding(if (twoBays) 24.dp else 13.dp),
            verticalArrangement = Arrangement.spacedBy(if (twoBays) 21.dp else 9.dp)) {
            SessionDisplay(status, hint, signal, elapsed, statusTag, twoBays, problem)
            if (twoBays) {
                val powerWidth = diameter + 20.dp
                Row(Modifier.fillMaxWidth().drawBehind {
                    val x = (powerWidth + 12.dp).toPx() + .5.dp.toPx()
                    drawLine(LightGuide.outlineMuted, Offset(x, 17.dp.toPx()),
                        Offset(x, size.height - 4.dp.toPx()), 1.dp.toPx())
                }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PowerBay(diameter, controlLabel, actionLabel, Modifier.width(powerWidth), wide = true, power = power, meter = meter)
                    Spacer(Modifier.width(1.dp))
                    CassetteSourceBay(Modifier.weight(1f), sourceLabel, sourceCaption, source)
                }
            } else {
                if (horizontalPower) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Engraving(controlLabel, Modifier.weight(1f))
                        Box(Modifier.testTag("console_socket")) { power(diameter) }
                        PowerCaption(actionLabel, Modifier.weight(1f))
                    }
                } else {
                    PowerBay(diameter, controlLabel, actionLabel, Modifier.fillMaxWidth(), wide = false, power = power)
                }
                meter?.invoke()
                if (source != null) CassetteSourceBay(Modifier.fillMaxWidth(), sourceLabel, sourceCaption, source)
            }
        }
    }
}

@Composable
private fun SessionDisplay(
    status: String, hint: String?, signal: Color, elapsed: String?, statusTag: String, wide: Boolean,
    problem: BringIntoViewRequester?,
) {
    val scope = rememberCoroutineScope()
    val reveal = if (problem == null) Modifier else Modifier.testTag("home_problem")
        .clickable(role = Role.Button, onClickLabel = "Показать причину и действия") {
            scope.launch { problem.bringIntoView() }
        }
    val lamp: @Composable () -> Unit = {
        Canvas(Modifier.size(if (wide) 12.dp else 9.dp)) {
            drawCircle(signal.copy(alpha = .14f), size.minDimension / 2)
            drawCircle(signal, size.minDimension * .34f)
            drawCircle(Color.White.copy(alpha = .45f), size.minDimension * .13f, center + Offset(-.7.dp.toPx(), -.8.dp.toPx()))
        }
    }
    val message: @Composable (Modifier) -> Unit = { space ->
        Column(space, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val statusLines = if (wide) 1 else 2
            Text(status, Modifier.testTag(statusTag).semantics { liveRegion = LiveRegionMode.Polite },
                color = signal, style = if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold, minLines = statusLines, maxLines = statusLines, overflow = TextOverflow.Ellipsis)
            Text(hint.orEmpty(), color = LightGuide.muted, style = MaterialTheme.typography.bodySmall,
                minLines = 1, maxLines = if (problem != null && !wide) 3 else 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val timer: @Composable () -> Unit = {
        if (problem != null) Text("Что делать ↓", color = LightGuide.hold, fontWeight = FontWeight.SemiBold,
            style = if (wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
        else Text(elapsed ?: "—", color = LightGuide.phosphor,
            style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
            fontFamily = FontFamily.Monospace)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = if (wide) 81.dp else 68.dp).phosphorDisplay()
        .then(reveal)
        .padding(horizontal = if (wide) 17.dp else 11.dp, vertical = 10.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val characters = if (problem == null) elapsed?.length ?: 0 else 8
        val timerWidth = if (wide) maxOf(132.dp, (characters * 14).dp) * scale
            else maxOf(68.dp, (characters * 9).dp) * scale
        val stackClock = maxWidth < timerWidth + (if (wide) 288.dp else 157.dp) * scale
        if (stackClock) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    lamp()
                    message(Modifier.weight(1f))
                }
                HorizontalDivider(color = LightGuide.rim)
                Row(Modifier.fillMaxWidth().testTag("session_elapsed"), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    if (problem == null) Engraving("СЕАНС", align = TextAlign.Start)
                    timer()
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (wide) 13.dp else 8.dp)) {
                lamp()
                message(Modifier.weight(1f))
                VerticalDivider(Modifier.height(32.dp), color = LightGuide.rim)
                Column(Modifier.width(timerWidth).testTag("session_elapsed")) {
                    if (problem == null) Engraving("СЕАНС", align = TextAlign.Start)
                    timer()
                }
            }
        }
    }
}

@Composable
private fun PowerBay(
    diameter: Dp, controlLabel: String, actionLabel: String?, modifier: Modifier, wide: Boolean, power: @Composable (Dp) -> Unit,
    meter: (@Composable () -> Unit)? = null,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Engraving(controlLabel)
        Box(Modifier.testTag("console_socket")) { power(diameter) }
        // The lever already carries its own caption. Preserve the baseline of the circular power key.
        if (actionLabel != null) PowerCaption(actionLabel)
        if (meter != null) meter()
        else if (wide && actionLabel != null) {
            Canvas(Modifier.padding(top = 11.dp).size(73.dp, 20.dp)) {
                repeat(9) {
                    val x = size.width * (it + 1) / 10f
                    drawLine(Color(0xff171f21), Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                    drawLine(Color(0x60757D79), Offset(x + 1.7.dp.toPx(), 1.dp.toPx()),
                        Offset(x + 1.7.dp.toPx(), size.height), 1.dp.toPx())
                }
            }
        }
    }
}

@Composable
private fun CassetteSourceBay(modifier: Modifier, label: String, caption: String, source: @Composable () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Engraving(label, align = TextAlign.Start)
            Engraving(caption, align = TextAlign.End)
        }
        source()
    }
}

@Composable
private fun PowerCaption(text: String?, modifier: Modifier = Modifier) {
    Text(text.orEmpty(), modifier.clearAndSetSemantics {}, textAlign = TextAlign.Center,
        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Engraving(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) {
    Text(text, modifier, textAlign = align, color = LightGuide.muted, fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = .65.sp)
}
