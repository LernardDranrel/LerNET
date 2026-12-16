package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.routing.BoardPart
import app.lernet.routing.RouteBoardLane
import app.lernet.routing.RouteBoardLayout
import kotlin.math.roundToInt

data class PcbBranchKey(val id: String, val title: String, val rank: String)

data class PcbCamera(val scale: Float, val offset: Offset)

fun pcbZoomLabel(scale: Float): String = if (scale < .01f) "<1%" else (scale * 100).roundToInt().toString() + "%"

fun BoardPart.pcbRect(): Rect = Rect(Offset(x, y), Size(width, height))

fun RouteBoardLayout.branchFrame(lane: RouteBoardLane): Rect = lane.plate.pcbRect().let {
    Rect(it.left - 6f, inputRailY + 7f, it.right + 6f, it.bottom + 5f)
}

fun fitPcbCamera(board: Rect, lane: Rect?, viewport: Size, density: Float, fitHeight: Boolean): PcbCamera {
    if (viewport.isEmpty() || board.isEmpty) return PcbCamera(1f, Offset.Zero)
    val target = lane ?: board
    val margin = 13f * density
    val freeWidth = (viewport.width - margin * 2f).coerceAtLeast(1f)
    // In the whole-board view the overview and the keys cover the bottom corners.
    val inset = if (lane == null) pcbControlInset(viewport, density) else 0f
    val freeHeight = (viewport.height - inset - margin * 2f).coerceAtLeast(1f)
    val widthFit = freeWidth / (target.width * density).coerceAtLeast(1f)
    val heightFit = freeHeight / (target.height * density).coerceAtLeast(1f)
    val preferred = if (fitHeight || lane == null) minOf(widthFit, heightFit) else widthFit
    val scale = preferred.coerceIn(.00001f, 1.06f)
    val factor = scale * density
    val x = viewport.width / 2f - target.center.x * factor
    val y = if (lane == null) (viewport.height - inset) / 2f - target.center.y * factor else margin - target.top * factor
    return constrainPcbCamera(PcbCamera(scale, Offset(x, y)), board, viewport, density, clearControls = lane == null)
}

/** Only explicit navigation focuses a part. Free panning never infers a new destination. */
fun readablePcbCamera(
    board: Rect,
    part: Rect,
    viewport: Size,
    density: Float,
    focus: Rect? = null,
): PcbCamera {
    if (viewport.isEmpty() || part.isEmpty) return PcbCamera(1f, Offset.Zero)
    val margin = 12f * density
    val space = viewport.height - pcbControlInset(viewport, density)
    val scale = ((viewport.width - 2f * margin) / (part.width * density)).coerceIn(.72f, 1.06f)
    val unit = density * scale
    val x = viewport.width / 2f - part.center.x * unit
    val readableHeight = space - margin * 2f
    val target = if (part.height * unit > readableHeight && focus != null) focus else part
    val y = if (target.height * unit > readableHeight) margin - target.top * unit else space / 2f - target.center.y * unit
    return constrainPcbCamera(PcbCamera(scale, Offset(x, y)), board, viewport, density, clearControls = true)
}

fun openingPcbCamera(board: Rect, lane: Rect?, selected: Rect?, viewport: Size, density: Float): PcbCamera {
    val fit = fitPcbCamera(board, lane, viewport, density, fitHeight = viewport.height >= 380f * density)
    if (selected == null) return fit
    val first = selected.top * fit.scale * density + fit.offset.y
    val last = selected.bottom * fit.scale * density + fit.offset.y
    if (fit.scale >= .70f && first >= 0f && last <= viewport.height - pcbControlInset(viewport, density)) return fit
    return readablePcbCamera(board, selected, viewport, density)
}

private fun pcbControlInset(viewport: Size, density: Float): Float = minOf(64f * density, viewport.height * .34f)

fun constrainPcbCamera(
    camera: PcbCamera,
    board: Rect,
    viewport: Size,
    density: Float,
    clearControls: Boolean = false,
): PcbCamera {
    if (viewport.isEmpty()) return camera
    val factor = camera.scale * density
    val margin = 13f * density
    fun axis(start: Float, end: Float, size: Float, offset: Float, inset: Float = 0f): Float {
        val extent = (end - start) * factor
        val room = (size - margin * 2f).coerceAtLeast(0f)
        val bottom = size - end * factor - margin - inset
        if (extent <= room) {
            val center = (size - extent) / 2f - start * factor
            val limit = if (extent <= room - inset) center - inset / 2f else bottom
            return offset.coerceIn(minOf(center, limit), center)
        }
        return offset.coerceIn(bottom, margin - start * factor)
    }
    val x = axis(board.left, board.right, viewport.width, camera.offset.x)
    val y = axis(
        board.top, board.bottom, viewport.height, camera.offset.y,
        if (clearControls) pcbControlInset(viewport, density) else 0f
    )
    return camera.copy(offset = Offset(x, y))
}

fun clampPcbMount(delta: Offset): Offset = Offset(
    delta.x.coerceIn(-RouteBoardLayout.MOUNT_TRAVEL_X, RouteBoardLayout.MOUNT_TRAVEL_X),
    delta.y.coerceIn(-RouteBoardLayout.MOUNT_TRAVEL_Y, RouteBoardLayout.MOUNT_TRAVEL_Y),
)

@Composable
fun RoutePcbBranchHeader(key: PcbBranchKey, onFit: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clickable(role = Role.Button, onClick = onFit)
            .semantics { contentDescription = "Вписать ветку «${key.title}»" }
            .testTag("route-branch-fit:" + key.id)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val rank = key.rank.toIntOrNull()?.toString()?.padStart(2, '0') ?: key.rank
        val print = LocalDensity.current
        Text(
            rank, color = Color(0xFFE0C28A), fontSize = with(print) { 12.dp.toSp() },
            lineHeight = with(print) { 15.dp.toSp() }, fontWeight = FontWeight.Bold
        )
        KeyIcon(KeyGlyph.FitView, Modifier.size(13.dp), tint = Color(0xFFBCD2BE))
    }
}

fun DrawScope.drawPcbLanes(layout: RouteBoardLayout, active: String?, factor: Float, origin: Offset) {
    val screen = Rect(Offset.Zero, size)
    for (lane in layout.lanes) {
        val part = lane.plate.pcbRect()
        val area = Rect(part.topLeft * factor + origin, part.bottomRight * factor + origin)
        if (!area.overlaps(screen)) continue
        val corner = CornerRadius(7f * factor)
        drawRoundRect(
            Brush.linearGradient(
                listOf(Color(0xB9294538), Color(0xAD1B322A)),
                start = area.topLeft, end = area.bottomRight
            ),
            area.topLeft, area.size, corner
        )
        drawRoundRect(
            if (lane.rootId == active) Color(0xFFB1BE92) else Color(0xFF668775),
            area.topLeft, area.size, corner, style = Stroke((1.3f * factor).coerceAtLeast(.4f))
        )
    }
}

/** Enter each lane from the common rail. Parent-to-child tracks stay in their own lane. */
fun pcbBoardTrack(
    layout: RouteBoardLayout,
    start: PcbTrackEnd,
    end: PcbTrackEnd,
    fromInput: Boolean,
    toSocket: Boolean,
    walls: List<Rect>,
): List<Offset> {
    val (from, fromLane) = start
    val (to, toLane) = end
    if (fromInput && toLane != null) {
        val x = to.center.x
        val feed = from.center.x
        val rail = layout.inputRailY
        return listOf(
            Offset(feed, from.bottom - 1f), Offset(feed, rail), Offset(x, rail),
            Offset(x, to.top - 6f)
        )
    }
    if (!toSocket && fromLane != null && fromLane == toLane && to.top > from.bottom) {
        val inner = minOf(from.left + 10f, to.left - 8f)
        val contact = to.top + PCB_RULE_CONTACT_Y
        val busy = walls.any { it != from && it != to && inner in it.left..it.right && it.top < contact && it.bottom > from.bottom }
        val x = if (busy) fromLane.plate.x + 9f else inner
        return listOf(
            Offset(from.left + 10f, from.bottom - 1f), Offset(from.left + 10f, from.bottom + 7f),
            Offset(x, from.bottom + 7f), Offset(x, contact), Offset(to.left + 2f, contact)
        )
    }
    if (toSocket && fromLane != null && to.top > fromLane.plate.y + fromLane.plate.height) {
        val bus = layout.outputs.first().y - 13f
        val x = maxOf(from.right + 16f, fromLane.plate.x + fromLane.plate.width + 4f)
        val contact = from.top + PCB_RULE_CONTACT_Y
        return listOf(
            Offset(from.right - 1f, contact), Offset(x, contact),
            Offset(x, bus), Offset(to.center.x, bus), Offset(to.center.x, to.top + 4f)
        )
    }
    return routePcbCopper(from, to, walls, fromInput, toSocket)
}
