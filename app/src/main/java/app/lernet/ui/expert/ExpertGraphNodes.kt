package app.lernet.ui.expert

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import app.lernet.engine.text.SchemaWords
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbModuleState
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.routes.PcbViewport
import app.lernet.ui.routes.PcbWorkspaceActions
import io.github.xingray.compose.infinitecanvas.CanvasNode

internal class ExpertGraphNodes(
    private val view: PcbViewport,
    private val shape: ExpertTopology,
    private val source: ExpertGraphSource,
    private val actions: ExpertGraphActions,
    private val selection: ExpertGraphSelection,
    private val trace: ExpertGraphTrace,
    private val path: ExpertGraphPath,
    private val workspace: PcbWorkspaceActions?,
    private val readOnly: Boolean,
) {
    private val root = shape.root

    fun nodes(): List<CanvasNode> = buildList {
        add(input())
        shape.ordered.forEach { node ->
            val key = PolicyCanvasKeys.node(node.id)
            if (key in view.board.parts) add(rule(key, node))
        }
        shape.terminalTargets.forEachIndexed { index, (target, _) -> add(outlet(index, target)) }
        shape.channels.forEach { add(channel(it)) }
    }

    private fun input() = component(
        root, "branch-map-root",
        { if (workspace != null) workspace.pick(null, false) else selection.onSelect?.invoke(root) ?: actions.onRoot() },
        workspace?.let { { it.pick(null, true) } }
    ) { surface ->
        RoutePcbTerminal(
            SchemaWords.ROOT_TITLE,
            null,
            PcbModuleState(
                enabled = true,
                selected = selection.selectedKey == root,
                matched = trace.highlightRoot,
            ),
            surface.sized,
        )
    }

    private fun rule(key: String, node: PolicyNode) = component(
        key, "branch-map-node:" + node.id,
        { if (workspace != null) workspace.pick(node.id, false) else selection.onSelect?.invoke(key) ?: actions.onEdit(node) },
        workspace?.let { { it.pick(node.id, true) } }
    ) { surface ->
        val otherwise = PolicyOtherwise.isOtherwise(node)
        val kids = shape.children[node.id].orEmpty().size
        val rank = if (otherwise) "↳" else (node.sortIndex + 1).toString()
        RoutePcbModule(
            view.board.plan.panels.getValue(node.id),
            if (kids == 0) PcbSocket.forTarget(node.target).mark else "ВЕТКИ",
            rank,
            PcbModuleState(
                enabled = node.enabled && !node.detached && node.id !in source.inactive,
                selected = selection.selectedKey == key,
                matched = key in path.matchedKeys,
            ),
            surface,
        )
    }

    private fun outlet(index: Int, target: PolicyTarget): CanvasNode {
        val key = shape.terminalKeys[index]
        return component(key, "board-outlet:" + index) { surface ->
            RoutePcbTerminal(
                targetTitle(target, source.bundle, source.policy),
                PcbSocket.forTarget(target),
                PcbModuleState(
                    enabled = true,
                    selected = false,
                    matched = key in path.verifiedOutlets,
                ),
                surface.sized,
                target,
            )
        }
    }

    private fun channel(channel: PolicyChannel): CanvasNode {
        val key = shape.channelKeys.getValue(channel.id)
        return component(key, "branch-map-channel:" + channel.id, {
            workspace?.clear?.invoke()
            actions.onChannel(channel.id)
        }) { surface ->
            RoutePcbTerminal(
                channel.name,
                PcbSocket.CHANNEL,
                PcbModuleState(
                    enabled = true,
                    selected = selection.selectedKey == key,
                    matched = channel.id in trace.highlightedChannels,
                ),
                surface.sized,
            )
        }
    }

    private fun component(
        key: String,
        tag: String,
        action: (() -> Unit)? = null,
        onMenu: (() -> Unit)? = null,
        content: @Composable (PcbFrame) -> Unit
    ): CanvasNode = view.node(key, tag, action.takeUnless { readOnly }, onMenu.takeUnless { readOnly }, content)
}
