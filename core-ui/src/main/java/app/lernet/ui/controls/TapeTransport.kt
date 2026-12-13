package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.TransferMark
import app.lernet.engine.site.mark
import kotlin.math.*

private val mint = Color(0xff79f7c2)
private val copper = Color(0xffffb568)
private val coral = Color(0xffff7661)

internal fun TransferMark.tint(): Color = when (this) {
    TransferMark.RECEIVED -> mint
    TransferMark.SILENT -> coral
    TransferMark.BLOCKED -> LightGuide.warning
    TransferMark.OPEN -> Color(0xff97d4ed)
    TransferMark.EMPTY -> LightGuide.muted
}

/** Honor vertical page scrolling. Only take over after horizontal slop, or on an actual tap. */
@Composable
private fun Modifier.seekTape(tape: ConnectionTape, index: Int, change: (Int) -> Unit): Modifier {
    val seek by rememberUpdatedState(change)
    val last = tape.entries.lastIndex
    return testTag("tape_seek").semantics {
        contentDescription = "Перемотка по соединениям"
        stateDescription = "${index + 1} из ${last + 1}"
        progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..last.toFloat(), (last - 1).coerceAtLeast(0))
        if (last > 0) setProgress { seek(it.roundToInt().coerceIn(0, last)); true }
    }.onKeyEvent {
        if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
        val target = when (it.key) {
            Key.DirectionLeft -> index - 1
            Key.DirectionRight -> index + 1
            Key.MoveHome -> 0
            Key.MoveEnd -> last
            else -> return@onKeyEvent false
        }
        seek(target.coerceIn(0, last))
        true
    }.focusable().pointerInput(tape) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var dragging = false
            while (true) {
                val event = awaitPointerEvent()
                val pointer = event.changes.find { it.id == down.id } ?: break
                if (pointer.isConsumed || event.changes.size > 1) break
                val delta = pointer.position - down.position
                if (!dragging && delta.getDistance() > viewConfiguration.touchSlop) {
                    if (abs(delta.y) >= abs(delta.x)) break
                    dragging = true
                }
                if (dragging || !pointer.pressed) {
                    val cell = (pointer.position.x / size.width.coerceAtLeast(1) * (last + 1)).toInt()
                    seek(cell.coerceIn(0, last))
                    pointer.consume()
                }
                if (!pointer.pressed) break
            }
        }
    }
}

/** Each column is one connection. Both halves share the same logarithmic byte scale. */
@Composable
internal fun TapeScope(tape: ConnectionTape, index: Int, modifier: Modifier, seek: ((Int) -> Unit)? = null) {
    val peak = remember(tape) { ln(1.0 + tape.entries.maxOf { maxOf(1L, it.download, it.upload) }) }
    val interactive = seek != null
    Canvas(if (seek == null) modifier else modifier.seekTape(tape, index, seek)) {
        val px = 1.dp.toPx()
        val h = size.height
        val w = size.width
        val margin = if (interactive) 11 * px else 2 * px
        val half = (h / 2 - margin).coerceAtLeast(px)
        val pitch = w / tape.entries.size
        val width = (pitch * .57f).coerceIn(1f, 9 * px)
        val mid = center.y
        val head = pitch * (index + .5f)
        if (interactive) {
            drawRect(Brush.radialGradient(listOf(Color(0x291bd19b), Color.Transparent), center, w * .63f + 1))
            for (n in 0..8) {
                val y = mid + half * (n - 4) / 4
                drawLine(Color(0x304f8a78), Offset(0f, y), Offset(w, y))
            }
            for (n in 0..60) {
                val x = w * n / 60
                if (n % 5 == 0) drawLine(Color(0x404f8a78), Offset(x, margin), Offset(x, h - margin))
                drawLine(Color(0x889cb8aa), Offset(x, 0f), Offset(x, (if (n % 5 == 0) 5 else 2) * px))
            }
        }
        drawLine(Color(0x885a9083), Offset(0f, mid), Offset(w, mid), px)
        fun bar(x: Float, bytes: Long, sign: Int, ink: Color) {
            if (bytes <= 0) return
            val v = (ln(1.0 + bytes) / peak).toFloat() * half
            val start = Offset(x, mid + sign * px)
            val end = Offset(x, mid + sign * max(2 * px, v))
            if (interactive) drawLine(ink.copy(alpha = .09f), start, end, width + 4 * px)
            drawLine(ink.copy(alpha = .78f), start, end, width)
            drawLine(ink, end - Offset(width / 2, 0f), end + Offset(width / 2, 0f), px)
        }
        tape.entries.forEachIndexed { i, item ->
            val x = pitch * (i + .5f)
            val mark = item.mark
            val tone = mark.tint()
            bar(x, item.download, -1, mint)
            bar(x, item.upload, 1, if (mark == TransferMark.SILENT) coral else copper)
            if (mark == TransferMark.SILENT) {
                drawLine(coral, Offset(x, mid - half * .28f), Offset(x, mid - half * .6f), 1.8f * px)
                drawCircle(coral, 1.5f * px, Offset(x, mid - half * .14f))
            } else if (mark == TransferMark.BLOCKED) {
                val p = Offset(x, mid - half * .36f)
                val d = Offset(2.5f * px, 2.5f * px)
                drawLine(tone, p - d, p + d, 1.6f * px)
                drawLine(tone, p + Offset(-d.x, d.y), p + Offset(d.x, -d.y), 1.6f * px)
            } else if (item.download == 0L) {
                drawCircle(tone, 1.8f * px, Offset(x, mid - 4 * px))
            }
        }
        if (interactive) {
            drawLine(Color(0x26ffe196), Offset(head, 0f), Offset(head, h), 9 * px)
            // Leave the selected mark visible in the upper half, including on a dense phone display.
            if (tape.entries[index].download == 0L) {
                drawLine(Color(0xffffefb8), Offset(head, 0f), Offset(head, mid - half * .75f), 1.25f * px)
                drawLine(Color(0xffffefb8), Offset(head, mid), Offset(head, h), 1.25f * px)
            } else drawLine(Color(0xffffefb8), Offset(head, 0f), Offset(head, h), 1.25f * px)
            val r = 5 * px
            for (bottom in listOf(false, true)) {
                val y = if (bottom) h else 0f
                drawPath(Path().apply {
                    moveTo(head - r, y); lineTo(head + r, y)
                    lineTo(head, y + if (bottom) -r * 1.5f else r * 1.5f); close()
                }, Color(0xffffdf93))
            }
        }
    }
}

private val steelFinish = listOf(0xff697d7b, 0xffece9d2, 0xff54605d, 0xffa3afaa, 0xff525e5b,
    0xffe6e3cb, 0xff697d7b).map { Color(it) }

/** The tape pack grows by area. Spokes move with the hub, the reflection stays under the lamp. */
@Composable
private fun TapeSpool(fraction: Float, modifier: Modifier) {
    val winding by animateFloatAsState(fraction, tween(if (LocalInstrumentMotionReduced.current) 0 else 115), label = "winding")
    Canvas(modifier) {
        val r = size.minDimension / 2
        val roll = sqrt(.23f + .49f * winding.coerceIn(0f, 1f)) * r
        val steel = Brush.sweepGradient(steelFinish, center)
        drawCircle(Color(0xff0a1112), r)
        drawCircle(steel, r * .98f, style = Stroke(r * .032f))
        drawCircle(Color(0xff394343), r * .89f, style = Stroke(r * .022f))
        drawCircle(Brush.radialGradient(listOf(Color(0xff161111), Color(0xff83513a), Color(0xff37241d)), center, roll), roll)
        for (i in 0..13) {
            val radius = r * .45f + (roll - r * .45f) * i / 13
            drawCircle(Color(0x807b5231), radius, style = Stroke(r * .012f))
        }
        drawCircle(Color(0xff0c1415), r * .46f)
        drawCircle(steel, r * .42f)
        drawCircle(Color(0xff293334), r * .33f)
        rotate(1080 * (roll / r)) {
            repeat(6) { i ->
                rotate(i * 60f) {
                    drawRoundRect(if (i == 0) copper else Color(0xffc7c8b7),
                        center - Offset(.052f * r, .37f * r), Size(.104f * r, .17f * r), CornerRadius(r * .028f))
                }
            }
        }
        drawCircle(steel, .17f * r)
        drawCircle(Color(0xff17201f), .075f * r)
        drawCircle(Brush.linearGradient(listOf(Color(0x30ffffff), Color.Transparent, Color(0x19000000)),
            Offset.Zero, Offset(size.width, size.height)), r * .94f)
    }
}

@Composable
internal fun TapeTransport(index: Int, count: Int, playing: Boolean, toggle: () -> Unit, seek: (Int) -> Unit) {
    val fraction = if (count > 1) index.toFloat() / (count - 1) else .5f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val spool = ((maxWidth - 156.dp) / 2).coerceIn(0.dp, 72.dp)
        val show = spool >= 33.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (show) TapeSpool(1f - fraction, Modifier.size(spool))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
                TransportKey("Назад на одно соединение", "tape_prev", index > 0, { seek(index - 1) }, -1)
                TransportKey(if (playing) "Пауза" else "Воспроизвести", "tape_play", count > 1, toggle, if (playing) 2 else 0)
                TransportKey("Вперёд на одно соединение", "tape_next", index < count - 1, { seek(index + 1) }, 1)
            }
            if (show) TapeSpool(fraction, Modifier.size(spool))
        }
    }
}

@Composable
private fun RowScope.TransportKey(label: String, tag: String, enabled: Boolean, action: () -> Unit, symbol: Int) {
    val cell = Modifier.weight(if (abs(symbol) == 1) 1f else 1.25f).height(48.dp)
    Box(cell, contentAlignment = Alignment.Center) {
        val key = Modifier.widthIn(max = 122.dp).fillMaxSize().testTag(tag).semantics { contentDescription = label }
        val cap: @Composable RowScope.() -> Unit = {
            val ink = androidx.compose.material3.LocalContentColor.current
            Canvas(Modifier.size(18.dp)) {
                val u = size.minDimension / 18
                if (symbol == 2) {
                    for (n in listOf(4, 11)) drawRect(ink, Offset(n * u, 2 * u), Size(3.2f * u, 14 * u))
                } else rotate(if (symbol < 0) 180f else 0f) {
                    val offset = if (symbol == 0) 2 * u else 0f
                    drawPath(Path().apply {
                        moveTo(offset + 2 * u, 2 * u); lineTo(offset + 13 * u, 9 * u)
                        lineTo(offset + 2 * u, 16 * u); close()
                    }, ink)
                    if (symbol != 0) drawRect(ink, Offset(13 * u, 2 * u), Size(2.5f * u, 14 * u))
                }
            }
        }
        if (abs(symbol) == 1) InstrumentKey(action, key, enabled, content = cap)
        else InstrumentCommand(action, key, enabled, content = cap)
    }
}
