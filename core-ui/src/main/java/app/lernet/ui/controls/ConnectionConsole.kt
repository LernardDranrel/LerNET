package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
import app.lernet.engine.policy.VpnStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Count only on the visible console. Tray and history get one state change, not one event per second. */
@Composable
fun reserveWaitHint(
    status: VpnStatus,
    notBeforeMs: Long?,
    clock: () -> Long = { System.nanoTime() / 1_000_000L },
): String? {
    if (status != VpnStatus.RESERVE_WAIT || notBeforeMs == null) return null
    val left by produceState(notBeforeMs - clock(), notBeforeMs) {
        while (true) {
            val remaining = notBeforeMs - clock()
            value = remaining
            if (remaining <= 0L) break
            delay((remaining - 1L) % 1_000L + 1L)
        }
    }
    val seconds = left.takeIf { it > 0L }?.let { 1L + (it - 1L) / 1_000L }
    return status.consoleHint(seconds?.let { "$it с" })
}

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
    return if (minutes < 60) {
        "$even:${(seconds % 60).toString().padStart(2, '0')}"
    } else {
        "${minutes / 60}:$even"
    }
}

@Composable
internal fun shortConsoleHeight(width: Dp): Dp? {
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    return height.takeIf { width >= 420.dp && it in 1.dp..660.dp }
}

/** Only the first visible attention card can be linked from the readout. */
sealed class ConsoleLink(internal val tag: String, internal val action: String) {
    internal val anchor = BringIntoViewRequester()
    val target = Modifier.bringIntoViewRequester(anchor)

    class Problem : ConsoleLink("home_problem", "Показать причину и действия")
    class Reserve : ConsoleLink("home_reserve", "Показать, какой выход сменился")
    class Delayed : ConsoleLink("home_delayed", "Показать подробности задержки")
}

class ConsoleReading(
    val status: String,
    val hint: String?,
    val signal: Color,
    val elapsed: String? = null,
    val statusTag: String = "home_state",
    val link: ConsoleLink? = null,
)

class ConsolePower(
    val power: @Composable (Dp) -> Unit,
    val controlLabel: String = "ПИТАНИЕ",
    val actionLabel: String? = null,
    val meter: (@Composable () -> Unit)? = null,
)

class ConsoleSource(
    val source: (@Composable () -> Unit)?,
    val sourceControl: (@Composable (Modifier) -> Unit)? = null,
    val sourceLabel: String = "ИСТОЧНИК",
    val sourceCaption: String = "УСТАНОВЛЕН",
    val compactSource: Boolean = false,
)

/** The readout spans both bays. Source selection and power keep separate targets. */
@Composable
fun ConnectionConsole(
    reading: ConsoleReading,
    controls: ConsolePower,
    slot: ConsoleSource,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth().testTag("home_center").instrumentPlate(fasteners = true)) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val source = slot.source
        val windowHeight = shortConsoleHeight(maxWidth)
        if (windowHeight != null && source != null) {
            val sideBySide = maxWidth >= 486.dp + 130.dp * fontScale
            ShortConsole(reading, controls, slot, windowHeight < 435.dp, sideBySide, fontScale)
            return@BoxWithConstraints
        }
        val twoBays = source != null && maxWidth >= 566.dp * fontScale
        val shortPair = slot.compactSource && source != null && !twoBays && maxWidth >= 160.dp + 148.dp * fontScale
        val horizontalPower = !twoBays && maxWidth >= 288.dp * fontScale
        val diameter = if (twoBays) {
            (maxWidth * .25f).coerceIn(145.dp, 190.dp)
        } else {
            (maxWidth * .31f).coerceIn(91.dp, 128.dp)
        }
        Column(
            Modifier.fillMaxWidth().padding(if (twoBays) 24.dp else 13.dp),
            verticalArrangement = Arrangement.spacedBy(if (twoBays) 21.dp else 9.dp)
        ) {
            reading.SessionDisplay(wide = twoBays)
            when {
                twoBays -> controls.WideConsole(diameter, slot)
                shortPair -> controls.PairedConsole(diameter, slot)
                else -> controls.StackedConsole(diameter, slot, horizontalPower)
            }
        }
    }
}

@Composable
private fun ConsoleSource.SourceBay(modifier: Modifier) {
    source?.let { CassetteSourceBay(modifier, sourceLabel, sourceCaption, sourceControl, it) }
}

@Composable
private fun ShortConsole(
    reading: ConsoleReading,
    controls: ConsolePower,
    slot: ConsoleSource,
    landscapePhone: Boolean,
    sideBySide: Boolean,
    fontScale: Float,
) {
    val keySize = if (landscapePhone) 96.dp else 128.dp
    val powerRow: @Composable (Modifier) -> Unit = { space ->
        Column(space, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = if (landscapePhone) Alignment.Top else Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    Modifier.width(maxOf(keySize + 12.dp, 75.dp * fontScale)).testTag("console_action"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(Modifier.testTag("console_socket")) { controls.power(keySize) }
                    if (controls.actionLabel != null) PowerCaption(controls.actionLabel)
                }
                Box(Modifier.weight(1f)) {
                    reading.SessionDisplay(wide = false, compact = true)
                }
            }
            controls.meter?.invoke()
        }
    }
    if (sideBySide) {
        Row(Modifier.fillMaxWidth().padding(15.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            powerRow(Modifier.weight(1.48f))
            slot.SourceBay(Modifier.weight(1f))
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            powerRow(Modifier.fillMaxWidth())
            slot.SourceBay(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ConsolePower.WideConsole(diameter: Dp, slot: ConsoleSource) {
    val powerWidth = diameter + 20.dp
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = (powerWidth + 12.dp).toPx() + .5.dp.toPx()
            drawLine(
                LightGuide.outlineMuted, Offset(x, 17.dp.toPx()),
                Offset(x, size.height - 4.dp.toPx()), 1.dp.toPx()
            )
        },
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PowerBay(diameter, controlLabel, actionLabel, Modifier.width(powerWidth), wide = true, power = power, meter = meter)
        Spacer(Modifier.width(1.dp))
        slot.SourceBay(Modifier.weight(1f))
    }
}

@Composable
private fun ConsolePower.PairedConsole(diameter: Dp, slot: ConsoleSource) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PowerBay(diameter, controlLabel, actionLabel, Modifier.width(120.dp), wide = false, power = power)
        Column(
            Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Engraving(slot.sourceCaption)
            slot.source?.invoke()
        }
    }
    meter?.invoke()
}

@Composable
private fun ConsolePower.StackedConsole(diameter: Dp, slot: ConsoleSource, horizontalPower: Boolean) {
    if (horizontalPower) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Engraving(controlLabel, Modifier.weight(1f))
            Box(Modifier.testTag("console_socket")) { power(diameter) }
            PowerCaption(actionLabel, Modifier.weight(1f))
        }
    } else {
        PowerBay(diameter, controlLabel, actionLabel, Modifier.fillMaxWidth(), wide = false, power = power)
    }
    meter?.invoke()
    slot.SourceBay(Modifier.fillMaxWidth())
}

@Composable
private fun ConsoleReading.SessionDisplay(wide: Boolean, compact: Boolean = false) {
    val scope = rememberCoroutineScope()
    val problem = link is ConsoleLink.Problem
    val reveal = if (link == null) {
        Modifier
    } else {
        Modifier.testTag(link.tag)
            .clickable(role = Role.Button, onClickLabel = link.action) {
                scope.launch { link.anchor.bringIntoView() }
            }
    }
    val lamp: @Composable () -> Unit = { StatusLamp(signal, wide) }
    val message: @Composable (Modifier) -> Unit = { space -> StatusMessage(space, wide, compact) }
    val timer: @Composable () -> Unit = { SessionClock(wide, problem) }
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = if (wide) 81.dp else 68.dp).phosphorDisplay()
            .then(reveal)
            .padding(horizontal = if (wide) 17.dp else 11.dp, vertical = 10.dp)
    ) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val characters = if (!problem) elapsed?.length ?: 0 else 8
        val timerWidth = if (wide) {
            maxOf(132.dp, (characters * 14).dp) * scale
        } else {
            maxOf(68.dp, (characters * 9).dp) * scale
        }
        val stackClock = maxWidth < timerWidth + (if (wide) 288.dp else 157.dp) * scale
        if (stackClock) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    lamp()
                    message(Modifier.weight(1f))
                }
                HorizontalDivider(color = LightGuide.rim)
                Row(
                    Modifier.fillMaxWidth().testTag("session_elapsed"), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (!problem) Engraving("СЕАНС", align = TextAlign.Start)
                    timer()
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (wide) 13.dp else 8.dp)
            ) {
                lamp()
                message(Modifier.weight(1f))
                VerticalDivider(Modifier.height(32.dp), color = LightGuide.rim)
                Column(Modifier.width(timerWidth).testTag("session_elapsed")) {
                    if (!problem) Engraving("СЕАНС", align = TextAlign.Start)
                    timer()
                }
            }
        }
    }
}

@Composable
private fun StatusLamp(signal: Color, wide: Boolean) {
    Canvas(Modifier.size(if (wide) 12.dp else 9.dp)) {
        drawCircle(signal.copy(alpha = .14f), size.minDimension / 2)
        drawCircle(signal, size.minDimension * .34f)
        drawCircle(Color.White.copy(alpha = .45f), size.minDimension * .13f, center + Offset(-.7.dp.toPx(), -.8.dp.toPx()))
    }
}

@Composable
private fun ConsoleReading.StatusMessage(modifier: Modifier, wide: Boolean, compact: Boolean) {
    val problem = link is ConsoleLink.Problem
    val statusLines = if (wide) 1 else 2
    val heading = when {
        wide -> MaterialTheme.typography.headlineSmall
        compact -> MaterialTheme.typography.titleMedium
        else -> MaterialTheme.typography.titleLarge
    }
    val caption = MaterialTheme.typography.bodySmall
    // Reserve room for the longest state, but centre short readings next to the lamp.
    val minimum = with(LocalDensity.current) {
        heading.lineHeight.toDp() * statusLines + 2.dp + caption.lineHeight.toDp()
    }
    Column(modifier.heightIn(min = minimum), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Text(
            status, Modifier.testTag(statusTag).semantics { liveRegion = LiveRegionMode.Polite },
            color = signal, style = heading,
            fontWeight = FontWeight.SemiBold, maxLines = if (compact) 4 else statusLines, overflow = TextOverflow.Ellipsis
        )
        if (!hint.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    hint, Modifier.weight(1f, fill = false), color = LightGuide.muted, style = caption,
                    minLines = 1, maxLines = if (compact || link != null && !wide) 3 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (link != null && !problem) {
                    KeyIcon(KeyGlyph.Next, Modifier.size(14.dp).rotate(90f), tint = signal)
                }
            }
        }
    }
}

@Composable
private fun ConsoleReading.SessionClock(wide: Boolean, problem: Boolean) {
    if (problem) {
        Text(
            "Что делать ↓", color = LightGuide.hold, fontWeight = FontWeight.SemiBold,
            style = if (wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall
        )
    } else {
        Text(
            elapsed ?: "—", color = LightGuide.phosphor,
            style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun PowerBay(
    diameter: Dp,
    controlLabel: String,
    actionLabel: String?,
    modifier: Modifier,
    wide: Boolean,
    power: @Composable (Dp) -> Unit,
    meter: (@Composable () -> Unit)? = null,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Engraving(controlLabel)
        Box(Modifier.testTag("console_socket")) { power(diameter) }
        // The lever already carries its own caption. Preserve the baseline of the circular power key.
        if (actionLabel != null) PowerCaption(actionLabel)
        if (meter != null) {
            meter()
        } else if (wide && actionLabel != null) {
            Canvas(Modifier.padding(top = 11.dp).size(73.dp, 20.dp)) {
                repeat(9) {
                    val x = size.width * (it + 1) / 10f
                    drawLine(Color(0xff171f21), Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                    drawLine(
                        Color(0x60757D79), Offset(x + 1.7.dp.toPx(), 1.dp.toPx()),
                        Offset(x + 1.7.dp.toPx(), size.height), 1.dp.toPx()
                    )
                }
            }
        }
    }
}

@Composable
internal fun CassetteSourceBay(
    modifier: Modifier,
    label: String,
    caption: String,
    control: (@Composable (Modifier) -> Unit)?,
    source: @Composable () -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (control == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Engraving(label, align = TextAlign.Start)
                Engraving(caption, align = TextAlign.End)
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 3.dp)) {
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                if (maxWidth < 229.dp * scale) {
                    control(Modifier.fillMaxWidth())
                } else {
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Engraving(label, align = TextAlign.Start)
                        control(Modifier.width(162.dp * scale))
                    }
                }
            }
        }
        source()
    }
}

@Composable
private fun PowerCaption(text: String?, modifier: Modifier = Modifier) {
    Text(
        text.orEmpty(), modifier.clearAndSetSemantics {}, textAlign = TextAlign.Center,
        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
    )
}

@Composable
private fun Engraving(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) {
    Text(
        text, modifier, textAlign = align, color = LightGuide.muted, fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = .65.sp
    )
}
