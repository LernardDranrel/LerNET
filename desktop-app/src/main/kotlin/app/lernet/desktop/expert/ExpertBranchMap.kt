package app.lernet.desktop.expert

import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon

import app.lernet.ui.controls.BranchGlyph
import app.lernet.ui.controls.chipHousing
import app.lernet.ui.controls.BranchIcon
import app.lernet.ui.controls.LightGuide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.RouteEditorCanvas
import app.lernet.desktop.inspectorOrigin
import app.lernet.desktop.RouteEditorPositioned
import app.lernet.desktop.RouteMapOverview
import app.lernet.desktop.routeEditorDrag
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.RouteTreeLayout
import app.lernet.routing.policy.*

internal class DesktopRuleBranches(tree: PolicyTree) {
    val ordered = tree.nodes.distinctBy { it.id }.sortedWith(compareBy<PolicyNode> { it.sortIndex }.thenBy { it.id })
    val byId = ordered.associateBy { it.id }
    val children = ordered.groupBy { it.parentId?.takeIf(byId::containsKey) }

    fun path(id: String?): List<PolicyNode> {
        val trail = mutableListOf<PolicyNode>()
        val visited = mutableSetOf<String>()
        var node = byId[id]
        while (node != null && visited.add(node.id)) {
            trail += node
            node = byId[node.parentId]
        }
        return trail.asReversed()
    }

    fun visible(origin: String?, expanded: Set<String>): List<PolicyNode> = buildList {
        fun appendChildren(id: String?) {
            for (child in children[id].orEmpty()) {
                add(child)
                if (child.id in expanded) appendChildren(child.id)
            }
        }
        appendChildren(origin)
    }
}

private const val cardWidth = 216f
private const val cardHeight = 62f

internal data class BoardChannel(val id: String, val name: String, val destination: String,
    val sources: List<String>, val nextChannel: String? = null)

@Composable
internal fun RuleBranchMap(
    tree: PolicyTree,
    branches: DesktopRuleBranches,
    targetName: (PolicyNode) -> String,
    inactiveReason: (PolicyNode) -> String?,
    focusId: String?,
    selectedId: String?,
    expanded: Set<String>,
    collapsedOrigin: Boolean,
    cameraRequest: Int,
    select: (PolicyNode?) -> Unit,
    fold: (String?) -> Unit,
    move: (String, PolicyCanvasPoint) -> Unit,
    channels: List<BoardChannel>, selectedChannel: String?, openChannel: (String) -> Unit,
    highlighted: Set<String>, layoutEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val rootKey = focusId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
    val visible = remember(branches, focusId, expanded, collapsedOrigin) {
        if (collapsedOrigin) emptyList() else branches.visible(focusId, expanded)
    }
    val layout = remember(visible) {
        RouteTreeLayout.vertical(visible.map { RouteLayoutNode(it.id, it.parentId) }, 80f, 274f, 0f, 0f)
    }
    // Keep saved coordinates relative to the complete tree even when a branch is folded.
    val original = remember(branches) {
        RouteTreeLayout.vertical(branches.ordered.map { RouteLayoutNode(it.id, it.parentId) }, 274f, 146f)
    }
    var dragging by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var revealChild by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    val channelByKey = channels.associateBy { PolicyCanvasKeys.channel(it.id) }
    val outletRow = (original.nodes.values.maxOfOrNull { it.y } ?: original.root.y) + 146f
    val channelBaselines = channels.mapIndexed { i, c -> PolicyCanvasKeys.channel(c.id) to Offset(40f+i*274f, outletRow) }.toMap()
    fun baseline(key: String): Offset {
        channelBaselines[key]?.let { return it }
        val p = if (key == PolicyCanvasKeys.ROOT) original.root else original.nodes.getValue(PolicyCanvasKeys.nodeId(key))
        return Offset(p.x, p.y)
    }
    fun storedOffset(key: String): Offset {
        val base = baseline(key)
        val old = tree.positions[key]?.takeIf { it.isValid() } ?: return Offset.Zero
        return Offset(old.y - base.y, old.x - base.x)
    }
    val cards = buildMap<String, Rect> {
        fun card(key: String, x: Float, y: Float) {
            val shift = storedOffset(key) + if (key == dragging) dragDelta else Offset.Zero
            put(key, Rect(Offset(x, y) + shift, Size(cardWidth, cardHeight)))
        }
        card(rootKey, layout.root.y, layout.root.x)
        visible.forEach { node -> val p = layout.nodes.getValue(node.id); card(PolicyCanvasKeys.node(node.id), p.y, p.x) }
        if (!collapsedOrigin) {
            val attached = channels.filter { c -> focusId == null || c.sources.any { containsKey(PolicyCanvasKeys.node(it)) } }
            val byId = channels.associateBy { it.id }
            val outlets = linkedSetOf<BoardChannel>()
            for (first in attached) {
                var c: BoardChannel? = first
                while (c != null && outlets.add(c)) c = byId[c.nextChannel]
            }
            val column = (layout.nodes.values.maxOfOrNull { it.y } ?: layout.root.y) + 274f
            outlets.forEachIndexed { index, c -> card(PolicyCanvasKeys.channel(c.id), column, index * 80f) }
        }
    }
    val edges = buildList {
        addAll(visible.mapNotNull { node ->
            if (node.detached || (node.parentId != null && node.parentId !in branches.byId)) return@mapNotNull null
            val parent = node.parentId?.takeIf { it in branches.byId }?.let(PolicyCanvasKeys::node) ?: rootKey
            parent to PolicyCanvasKeys.node(node.id)
        })
        for ((key, c) in channelByKey) {
            if (key !in cards) continue
            c.sources.map(PolicyCanvasKeys::node).filter(cards::containsKey).forEach { add(it to key) }
            c.nextChannel?.let(PolicyCanvasKeys::channel)?.takeIf(cards::containsKey)?.let { add(key to it) }
        }
    }
    val bounds = Rect(cards.values.minOf { it.left }, cards.values.minOf { it.top },
        cards.values.maxOf { it.right }, cards.values.maxOf { it.bottom })
    val selectedKey = selectedChannel?.let(PolicyCanvasKeys::channel) ?: selectedId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
    val trail = remember(branches, selectedId) { branches.path(selectedId).mapTo(mutableSetOf()) { PolicyCanvasKeys.node(it.id) } }
    val overview = RouteMapOverview(cards, edges, rootKey, selectedKey, dragging != null)
    RouteEditorCanvas(
        owner = Triple(tree.scope, focusId, cameraRequest), bounds = bounds, modifier = modifier, overview = overview,
        reveal = cards[revealChild], onRevealed = { revealChild = null },
        connections = { transform ->
            for ((from, to) in edges) {
                val parent = cards.getValue(from)
                val child = cards.getValue(to)
                val start = transform.project(Offset(parent.right, parent.center.y), density)
                val end = transform.project(Offset(child.left, child.center.y), density)
                val mid = (start.x + end.x) / 2
                val path = Path().apply { moveTo(start.x, start.y); cubicTo(mid, start.y, mid, end.y, end.x, end.y) }
                val color = when { to in channelByKey -> LightGuide.warning; to in trail -> ExpertColors.blue; else -> Color(0xFF586F86) }
                drawPath(path, color, style = Stroke((if (to in trail) 2.dp else 1.4.dp).toPx()))
                drawCircle(color, 2.8.dp.toPx(), end)
            }
        },
    ) { transform ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val upper = -transform.pan / (density * transform.zoom)
            val viewport = Rect(upper, Size(maxWidth.value / transform.zoom, maxHeight.value / transform.zoom))
            for ((key, rect) in cards) {
                if (key != dragging && !rect.overlaps(viewport)) continue
                val channel = channelByKey[key]
                val node = if (channel == null && key != PolicyCanvasKeys.ROOT) branches.byId[PolicyCanvasKeys.nodeId(key)] else null
                val id = node?.id
                key(key) {
                    val kids = if (channel == null) branches.children[id].orEmpty() else emptyList()
                    val title = channel?.name ?: node?.let(::policyNodeTitle) ?: "Весь трафик"
                    val inactive = node?.let(inactiveReason)
                    val subtitle = when {
                        channel != null -> channel.destination
                        inactive != null -> inactive
                        node == null -> "Начало схемы"
                        kids.isNotEmpty() -> "Вложенные правила · ${kids.size}"
                        else -> targetName(node)
                    }
                    RouteEditorPositioned(rect.topLeft, transform, if (key == dragging) 1f else 0f) {
                        val isOrigin = key == rootKey
                        val open = if (isOrigin) !collapsedOrigin else id in expanded
                        BranchCard(title, subtitle, kind = if (channel != null) BranchGlyph.CHANNEL else BranchGlyph.forNode(node?.target, kids.isNotEmpty()),
                            selected = key == selectedKey || id in highlighted, origin = isOrigin, inactive = inactive != null,
                            select = { if (channel == null) select(node) else openChannel(channel.id) }, fold = if (kids.isEmpty()) null else ({
                                revealChild = if (open) null else PolicyCanvasKeys.node(kids.first().id)
                                fold(id)
                            }), open = open,
                            drag = if (!layoutEnabled) Modifier else Modifier.routeEditorDrag(key, transform.zoom,
                                onStart = { dragging = key; dragDelta = Offset.Zero },
                                onDrag = { dragDelta += transform.canvasDelta(it, density) },
                                onEnd = {
                                    val shift = storedOffset(key) + dragDelta
                                    val base = baseline(key)
                                    val limit = PolicyCanvasPoint.MAX_COORDINATE
                                    move(key, PolicyCanvasPoint((base.x + shift.y).coerceIn(-limit, limit),
                                        (base.y + shift.x).coerceIn(-limit, limit)))
                                    dragging = null
                                },
                                onCancel = { dragging = null },
                            ))
                    }
                }
            }
        }
    }
}

@Composable
private fun BranchCard(
    title: String, subtitle: String, kind: BranchGlyph, selected: Boolean, origin: Boolean, inactive: Boolean,
    select: () -> Unit, fold: (() -> Unit)?, open: Boolean, drag: Modifier,
) {
    val tone = if (inactive) ExpertColors.muted else kind.signal
    Box(Modifier.size(cardWidth.dp, cardHeight.dp).chipHousing(selected, kind), contentAlignment = Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().then(drag).inspectorOrigin().selectable(selected, role = Role.Button, onClick = select)
                .padding(start = 8.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BranchIcon(kind, tone)
                Column {
                    Text(title, color = if (inactive) ExpertColors.muted else ExpertColors.text, fontSize = 14.sp,
                        lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, color = if (kind == BranchGlyph.EXIT && !inactive) ExpertColors.green else ExpertColors.muted,
                        fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (fold != null) Box(Modifier.padding(end = 7.dp).size(26.dp).clip(RoundedCornerShape(5.dp))
                .background(LightGuide.elevated).clickable(role = Role.Button, onClick = fold)
                .semantics { contentDescription = (if (open) "Свернуть" else "Раскрыть") + " · " + title },
                contentAlignment = Alignment.Center) { KeyIcon(if (open) KeyGlyph.Remove else KeyGlyph.Add, tint = ExpertColors.blue) }
        }
    }
}
