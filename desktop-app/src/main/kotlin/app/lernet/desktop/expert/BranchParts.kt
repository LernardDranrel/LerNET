package app.lernet.desktop.expert

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.desktop.RouteCanvasTransform
import app.lernet.desktop.RouteEditorPositioned
import app.lernet.desktop.inspectorOrigin
import app.lernet.desktop.mountDrag
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbModuleState
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.pcbContextMenu

@Composable
internal fun BranchMapFrame.Part(key: String, rect: Rect, transform: RouteCanvasTransform) {
    val outlet = geometry.outletByKey[key]
    val channel = geometry.channelByKey[key]
    val node = if (outlet == null && key != PolicyCanvasKeys.ROOT) branches.byId[PolicyCanvasKeys.nodeId(key)] else null
    val id = node?.id
    val kids = if (outlet == null) branches.children[id].orEmpty() else emptyList()
    val title = outlet?.label ?: node?.let(::policyNodeTitle) ?: "Весь трафик"
    val selected = key == selectedKey
    val matched = matched(key, id, outlet)
    val open = if (key == geometry.rootKey) !view.collapsedOrigin else id in view.expanded
    RouteEditorPositioned(rect.topLeft, transform, if (key == dragging || selected) 1f else 0f) {
        val drag = mount(key, transform)
        val interact = interact(key, node, channel, outlet, selected)
        val tag = if (key == geometry.rootKey) "branch-map-root" else "branch-map-node:${id ?: key}"
        val part = PcbFrame(rect.width, rect.height, Modifier.testTag(tag).then(drag).then(interact))
        if (outlet != null || key == geometry.rootKey || node == null) {
            Terminal(key, title, outlet, selected, matched, part)
        } else {
            Module(node, kids, part, selected, matched, title, open)
        }
    }
}

private fun BranchMapFrame.matched(key: String, id: String?, outlet: BoardOutlet?): Boolean =
    if (pulse.packetMatched) {
        key in pulse.packetNodes || key in pulse.packetChannels || key == pulse.packetEnd
    } else {
        id in preview.highlighted || outlet?.sources?.any { PolicyCanvasKeys.nodeId(it) in preview.highlighted } == true
    }

@Composable
private fun BranchMapFrame.mount(key: String, transform: RouteCanvasTransform): Modifier = if (key != adjusting) {
    Modifier
} else {
    Modifier.mountDrag(
        key, transform.zoom,
        start = {
            menuOpen = false
            dragging = key
            dragDelta = Offset.Zero
        },
        move = { raw ->
            val next = geometry.storedOffset(key) + dragDelta + transform.canvasDelta(raw, density)
            // Only rule lanes can expand. The input and channel sockets have fixed gutters.
            dragDelta = (if (key in geometry.boardLanes) next else clampPcbMount(next)) - geometry.storedOffset(key)
        },
        finish = { commit ->
            if (commit && dragDelta != Offset.Zero) writeShift(key, geometry.storedOffset(key) + dragDelta)
            dragging = null
        },
    )
}

@Composable
private fun BranchMapFrame.interact(
    key: String,
    node: PolicyNode?,
    channel: BoardChannel?,
    outlet: BoardOutlet?,
    selected: Boolean,
): Modifier = when {
    !tools.foldEnabled -> Modifier
    channel != null -> Modifier.inspectorOrigin().pcbContextMenu(
        if (!layoutEnabled) {
            null
        } else {
            (
                {
                    actions.openChannel(channel.id)
                    placement = key
                }
                )
        },
    ).selectable(selected, role = Role.Button) {
        actionKey = null
        placement = null
        menuOpen = false
        actions.openChannel(channel.id)
    }
    outlet == null -> Modifier.inspectorOrigin().pcbContextMenu(
        tools.selectionActions?.let { { pick(key, node, true) } },
    ).selectable(selected, role = Role.Button) { pick(key, node, false) }
    else -> Modifier
}

@Composable
private fun BranchMapFrame.Module(
    node: PolicyNode,
    kids: List<PolicyNode>,
    part: PcbFrame,
    selected: Boolean,
    matched: Boolean,
    title: String,
    open: Boolean,
) {
    val id = node.id
    val otherwise = PolicyOtherwise.isOtherwise(node)
    val rank = if (otherwise) "↳" else branches.path(id).joinToString(".") { (it.sortIndex + 1).toString() }
    RoutePcbModule(
        geometry.panels.getValue(node.id),
        if (kids.isEmpty()) PcbSocket.forTarget(node.target).mark else "ВЕТКИ",
        rank,
        PcbModuleState(
            enabled = node.enabled && model.inactiveReason(node) == null,
            selected = selected,
            matched = matched,
        ),
        part,
        fold = if (kids.isEmpty() || !tools.foldEnabled || !selected) {
            null
        } else {
            (
                {
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).background(LightGuide.elevated)
                            .clickable(role = Role.Button) {
                                revealChild = if (open) null else PolicyCanvasKeys.node(kids.first().id)
                                actions.fold(id)
                            }.semantics {
                                contentDescription =
                                    (if (open) "Свернуть" else "Раскрыть") + " · " + title
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        KeyIcon(if (open) KeyGlyph.Remove else KeyGlyph.Add, tint = ExpertColors.blue)
                    }
                }
                )
        },
    )
}

@Composable
private fun BranchMapFrame.Terminal(
    key: String,
    title: String,
    outlet: BoardOutlet?,
    selected: Boolean,
    matched: Boolean,
    part: PcbFrame,
) {
    RoutePcbTerminal(
        title,
        outlet?.socket,
        PcbModuleState(
            enabled = true,
            selected = selected,
            matched = matched ||
                key == geometry.rootKey &&
                preview.highlightInput,
        ),
        part.sized,
        outlet?.target,
    )
}
