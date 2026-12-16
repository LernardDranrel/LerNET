package app.lernet.ui.routes

import androidx.compose.runtime.getValue
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.text.SchemaWords
import app.lernet.ui.controls.PcbModuleState
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import io.github.xingray.compose.infinitecanvas.CanvasNode

internal class RouteBoardNodes(
    private val view: PcbViewport,
    private val shape: RouteTopology,
    private val state: RouteEditorUiState,
    private val path: RouteBoardPath,
    private val actions: RouteBoardActions,
) {
    fun nodes(): List<CanvasNode> = buildList {
        add(input())
        shape.visible.forEach { node ->
            val id = CanvasIds.rule(node.id)
            if (id in view.board.parts) add(rule(id, node))
        }
        shape.sockets.keys.forEach { add(outlet(it)) }
        shape.pipes.forEach { add(channel(it)) }
    }

    private fun input() = view.node(
        CanvasIds.ROOT, "branch-map-root", { actions.select(CanvasIds.ROOT, false) }, { actions.select(CanvasIds.ROOT, true) }
    ) { face ->
        RoutePcbTerminal(
            SchemaWords.ROOT_TITLE,
            null,
            PcbModuleState(
                enabled = true,
                selected = state.canvasSelection == CanvasIds.ROOT,
                matched = false,
            ),
            face.sized,
        )
    }

    private fun rule(id: String, node: RuleNodeRecord) =
        view.node(id, "branch-map-node:" + node.id, { actions.select(id, false) }, { actions.select(id, true) }) { face ->
            val otherwise = node.isElseRule()
            val branching = node.id in shape.children
            RoutePcbModule(
                view.board.plan.panels.getValue(node.id),
                if (branching) "ВЕТКИ" else routeTone(node.action, node.pipeName).socket.mark,
                if (otherwise) "↳" else RouteFolders.priorityRank(shape.visible, node).toString(),
                PcbModuleState(
                    enabled = node.enabled && node.id !in shape.inactive,
                    selected = state.canvasSelection == id,
                    matched = node.id in path.hitRules,
                ),
                face,
            )
        }

    private fun outlet(socket: PcbSocket) =
        view.node(socketKey(socket), "board-outlet:" + socket.name) { face ->
            RoutePcbTerminal(
                socket.caption,
                socket,
                PcbModuleState(
                    enabled = true,
                    selected = false,
                    matched = path.hitExit?.let { it.channelId == null && PcbSocket.forTarget(it.target) == socket } == true,
                ),
                face.sized,
            )
        }

    private fun channel(name: String): CanvasNode {
        val id = CanvasIds.pipe(name)
        val move = if (state.routesLocked || state.saving) null else ({ actions.channel(name, move = true) })
        return view.node(id, "branch-map-channel:" + name, { actions.channel(name, move = false) }, move) { face ->
            RoutePcbTerminal(
                name,
                PcbSocket.CHANNEL,
                PcbModuleState(
                    enabled = true,
                    selected = state.canvasSelection == id,
                    matched = path.hitExit?.channelId == name,
                ),
                face.sized,
            )
        }
    }
}
