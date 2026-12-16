package app.lernet.ui.controls

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Only the exposed back of the rack gets etched. There is no extra lazy item, no hit target,
 * and no dependency on layoutInfo in composition. Opening a folder covers the etching.
 */
fun Modifier.cassetteShelf(list: LazyListState): Modifier = drawWithCache {
    val unit = 1.dp.toPx()
    val edge = size.width
    val height = size.height
    val strip = minOf(edge * .24f, unit * 78)
    val shine = Color(0x295a7973)
    val recess = Color(0x6006090c)
    val copper = Color(0x458e8764)
    val eyelet = Color(0x588f9e89)
    val padPitch = 6 * unit
    val ventPitch = 6 * unit
    val slots = ((edge - strip * 2) / ventPitch).toInt().coerceIn(0, 15)
    onDrawBehind {
        val layout = list.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull() ?: return@onDrawBehind
        if (last.index != layout.totalItemsCount - 1 || edge < 122 * unit) return@onDrawBehind
        val top = last.offset + last.size + layout.beforeContentPadding + 15 * unit
        val free = height - top
        if (free < 54 * unit) return@onDrawBehind

        // Two rails and a shallow bank of vents, with a bevel on the bottom side of each cut.
        val bottom = height - 19 * unit
        for (edgeIndex in 0..1) {
            val right = edgeIndex == 1
            fun x(inset: Float) = if (right) edge - inset else inset
            val rail = x(11 * unit)
            drawLine(recess, Offset(rail, top), Offset(rail, bottom), 2 * unit)
            drawLine(shine, Offset(rail + unit, top), Offset(rail + unit, bottom), unit)
            val foot = Offset(rail, bottom)
            drawCircle(eyelet, 3 * unit, foot)
            drawCircle(recess, 2 * unit, foot)
            if (free < 126 * unit) continue
            val rise = minOf((free - 84 * unit) * .55f, 142 * unit)
            val count = if (right) 3 else 4
            val turn = bottom - rise - if (right) 0f else 19 * unit
            for (i in 0 until count) {
                val inset = (23 + 5 * i) * unit
                val elbow = Offset(x(inset), turn + i * unit * 2)
                val shift = strip * .43f
                val knee = Offset(x(inset + shift), elbow.y - shift)
                val contact = Offset(knee.x, knee.y - 12 * unit)
                drawLine(copper, Offset(elbow.x, bottom), elbow, unit)
                drawLine(copper, elbow, knee, unit)
                drawLine(copper, knee, contact, unit)
                drawCircle(eyelet, 2 * unit, contact)
                drawCircle(recess, unit, contact)
                drawLine(eyelet, Offset(elbow.x, bottom - padPitch), Offset(elbow.x, bottom), unit * 2)
            }
        }
        repeat(slots) { index ->
            val x = center.x + (index - (slots - 1) / 2f) * ventPitch
            val head = Offset(x, bottom - 10 * unit)
            val end = Offset(x, bottom + 2 * unit)
            drawLine(shine, head + Offset(unit, unit), end + Offset(unit, unit), unit * 3)
            drawLine(recess, head, end, unit * 3)
        }
    }
}
