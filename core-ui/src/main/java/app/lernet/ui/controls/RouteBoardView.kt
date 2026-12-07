package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.routing.BoardPart
import app.lernet.routing.RouteBoardLane
import app.lernet.routing.RouteBoardLayout

data class PcbBranchKey(val id: String, val title: String, val rank: String)

data class PcbCamera(val scale: Float, val offset: Offset)

fun BoardPart.pcbRect(): Rect = Rect(Offset(x, y), Size(width, height))

fun RouteBoardLayout.branchFrame(lane: RouteBoardLane): Rect = lane.plate.pcbRect().let {
    Rect(it.left - 6f, inputRailY + 7f, it.right + 6f, it.bottom + 5f)
}

fun fitPcbCamera(board: Rect, lane: Rect?, viewport: Size, density: Float, fitHeight: Boolean): PcbCamera {
    val target = lane ?: board
    val margin = 13f * density
    val freeWidth = (viewport.width - margin * 2f).coerceAtLeast(1f)
    val freeHeight = (viewport.height - margin * 2f).coerceAtLeast(1f)
    val widthFit = freeWidth / (target.width * density).coerceAtLeast(1f)
    val heightFit = freeHeight / (target.height * density).coerceAtLeast(1f)
    val preferred = if (fitHeight || lane == null) minOf(widthFit, heightFit) else widthFit
    val scale = preferred.coerceIn(.00001f, 1.06f)
    val factor = scale * density
    val x = viewport.width / 2f - target.center.x * factor
    val y = if (lane == null) viewport.height / 2f - target.center.y * factor else margin - target.top * factor
    return constrainPcbCamera(PcbCamera(scale, Offset(x, y)), board, lane, viewport, density)
}

fun constrainPcbCamera(camera: PcbCamera, board: Rect, lane: Rect?, viewport: Size, density: Float): PcbCamera {
    if (viewport.isEmpty()) return camera
    val factor = camera.scale * density
    val margin = 13f * density
    fun axis(start: Float, end: Float, size: Float, offset: Float, alignTop: Boolean = false): Float {
        val extent = (end - start) * factor
        val room = (size - margin * 2f).coerceAtLeast(0f)
        if (extent <= room) return (if (alignTop) margin else (size - extent) / 2f) - start * factor
        return offset.coerceIn(size - end * factor - margin, margin - start * factor)
    }
    val x = when {
        lane == null -> axis(board.left, board.right, viewport.width, camera.offset.x)
        lane.width * factor <= viewport.width - 2 * margin + 1f -> axis(board.left, board.right, viewport.width,
            viewport.width / 2f - lane.center.x * factor)
        else -> axis(lane.left, lane.right, viewport.width, camera.offset.x)
    }
    val vertical = lane ?: board
    return camera.copy(offset = Offset(x, axis(vertical.top, vertical.bottom, viewport.height, camera.offset.y, lane != null)))
}

fun canStepPcbLane(lane: Rect?, camera: PcbCamera, viewport: Size, density: Float): Boolean =
    lane != null && lane.width * camera.scale * density <= viewport.width - 26f * density + 1f

fun clampPcbMount(delta: Offset): Offset = Offset(
    delta.x.coerceIn(-RouteBoardLayout.MOUNT_TRAVEL_X, RouteBoardLayout.MOUNT_TRAVEL_X),
    delta.y.coerceIn(-RouteBoardLayout.MOUNT_TRAVEL_Y, RouteBoardLayout.MOUNT_TRAVEL_Y),
)

@Composable
fun RoutePcbBranchRack(keys: List<PcbBranchKey>, active: String?, onBranch: (String) -> Unit, modifier: Modifier = Modifier) {
    if (keys.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxWidth().background(Color(0xFF20352C)).padding(horizontal = 5.dp, vertical = 4.dp)
        .testTag("route-branch-rack")) {
        val direct = keys.size <= 5 && keys.size * 53f <= maxWidth.value
        val showRank = maxWidth >= 520.dp
        var menu by remember { mutableStateOf(false) }
        var query by remember { mutableStateOf("") }
        val keyFace: @Composable (PcbBranchKey, Modifier) -> Unit = { key, space ->
            RadioKey(if (showRank) "${key.rank} ${key.title}" else key.title, active == key.id, enabled = true,
                reducedMotion = LocalInstrumentMotionReduced.current,
                style = TextStyle(fontSize = (if (showRank) 13 else 11).sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold),
                modifier = space.height(40.dp).testTag("route-branch-key:" + key.id).semantics { contentDescription = key.title },
                height = 40.dp, glyph = null, onClick = { onBranch(key.id) })
        }
        if (direct) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                keys.forEach { keyFace(it, Modifier.weight(1f)) }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(keys, key = PcbBranchKey::id) { keyFace(it, Modifier.widthIn(min = 70.dp, max = 156.dp)) }
                }
                Box {
                    InstrumentIconKey({ menu = true; query = "" }, Modifier.testTag("route-branch-search")) {
                        KeyIcon(KeyGlyph.Search, description = "Найти ветку")
                    }
                    InstrumentMenu(menu, { menu = false }, Modifier.width(268.dp).heightIn(max = 410.dp)) {
                        InstrumentSearch(query, { query = it }, "Найти ветку", Modifier.padding(7.dp))
                        val hits = keys.filter { it.title.contains(query.trim(), ignoreCase = true) || it.rank == query.trim() }
                        if (hits.isEmpty()) Text("Ветки не найдены", Modifier.padding(14.dp), color = LightGuide.muted)
                        hits.take(40).forEach { key ->
                            InstrumentMenuItem({ Text(listOf(key.rank, key.title).filter(String::isNotBlank).joinToString("  ")) },
                                { menu = false; onBranch(key.id) })
                        }
                        if (hits.size > 40) Text("Уточните название ветки", Modifier.padding(12.dp), color = LightGuide.muted)
                    }
                }
            }
        }
    }
}

@Composable
fun RoutePcbBranchHeader(key: PcbBranchKey, onFit: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clickable(role = Role.Button, onClick = onFit)
        .semantics { contentDescription = "Вписать ветку «${key.title}»" }
        .testTag("route-branch-fit:" + key.id)
        .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(key.rank, color = Color(0xFFE0C28A), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(key.title, color = Color(0xFFE3EBD9), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp,
            fontWeight = FontWeight.Bold)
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
        drawRoundRect(Brush.linearGradient(listOf(Color(0xFF294538), Color(0xFF1B322A)),
            start = area.topLeft, end = area.bottomRight), area.topLeft, area.size, corner)
        drawRoundRect(if (lane.rootId == active) Color(0xFFB1BE92) else Color(0xFF668775),
            area.topLeft, area.size, corner, style = Stroke((1.3f * factor).coerceAtLeast(.4f)))
    }
}

/** Enter each lane from the common rail. Parent-to-child tracks stay in their own lane. */
fun pcbBoardTrack(
    layout: RouteBoardLayout,
    from: Rect,
    to: Rect,
    fromLane: RouteBoardLane?,
    toLane: RouteBoardLane?,
    fromInput: Boolean,
    toSocket: Boolean,
    walls: List<Rect>,
): List<Offset> {
    if (fromInput && toLane != null) {
        val x = toLane.plate.x + 8f
        val feed = from.left + 5f
        val rail = layout.inputRailY
        return listOf(Offset(feed, from.bottom - 1f), Offset(feed, rail), Offset(x, rail),
            Offset(x, to.top + 51f), Offset(to.left + 4f, to.top + 51f))
    }
    if (!toSocket && fromLane != null && fromLane == toLane && to.top > from.bottom) {
        val inner = minOf(from.left + 10f, to.left - 8f)
        val busy = walls.any { it != from && it != to && inner in it.left..it.right && it.top < to.top + 51f && it.bottom > from.bottom }
        val x = if (busy) fromLane.plate.x + 9f else inner
        return listOf(Offset(from.left + 10f, from.bottom - 1f), Offset(from.left + 10f, from.bottom + 7f),
            Offset(x, from.bottom + 7f), Offset(x, to.top + 51f), Offset(to.left + 4f, to.top + 51f))
    }
    if (toSocket && fromLane != null && to.top > fromLane.plate.y + fromLane.plate.height) {
        val bus = layout.outputs.first().y - 13f
        val x = fromLane.plate.x + fromLane.plate.width + 7f
        return listOf(Offset(from.right - 2f, from.bottom - 14f), Offset(x, from.bottom - 14f),
            Offset(x, bus), Offset(to.center.x, bus), Offset(to.center.x, to.top + 4f))
    }
    return routePcbCopper(from, to, walls, fromInput, toSocket)
}
