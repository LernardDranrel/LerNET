package app.lernet.ui.routes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import io.github.xingray.compose.infinitecanvas.CanvasMode

/** Hit testing and the drawn copper share the same projection, including during pinch and pan. */
internal class RouteWiring(
    val plan: PcbWirePlan?,
    val inspecting: SchemaEdge?,
    view: PcbViewport,
    path: RouteBoardPath,
    input: MutableState<Boolean>,
    choices: MutableState<List<SchemaEdge>?>,
) {
    var chooseInput by input
    var candidates by choices
    val enabled get() = plan != null
    val screenCards = view.board.cards.mapValues { (_, card) -> card.project(view.factor, view.origin) }
    val screenEdges = path.signals.copper.mapNotNull { (edge, track) ->
        edge.editable?.let { it to track.map { p -> p * view.factor + view.origin } }
    }.toMap()

    fun pick(hits: List<SchemaEdge>, onIntent: (RouteEditorIntent) -> Unit) {
        if (hits.size > 1) candidates = hits else onIntent(RouteEditorIntent.SelectEdge(hits.singleOrNull()))
    }

    @Composable
    fun Pickers(onIntent: (RouteEditorIntent) -> Unit) {
        if (plan == null) return
        if (chooseInput) {
            val showExisting = {
                chooseInput = false
                candidates = screenEdges.keys.toList()
            }
            WireInputPicker(plan, { onIntent(RouteEditorIntent.Join(it)) }, showExisting.takeIf { screenEdges.isNotEmpty() }) {
                chooseInput = false
            }
        }
        candidates?.let { options ->
            ExistingWirePicker(plan, options, { edge ->
                candidates = null
                onIntent(RouteEditorIntent.SelectEdge(edge))
            }, { candidates = null })
        }
    }

    @Composable
    fun Observe(state: RouteEditorUiState, actions: RouteBoardActions, view: PcbViewport, pipes: List<String>) {
        val selected = state.canvasSelection
        val wiring = enabled
        val onIntent = actions.onIntent
        LaunchedEffect(screenEdges.keys, state.selectedEdge) {
            if (state.selectedEdge != null && state.selectedEdge !in screenEdges) onIntent(RouteEditorIntent.SelectEdge(null))
        }
        LaunchedEffect(wiring, selected, pipes) {
            if (!wiring && state.selectedEdge != null) onIntent(RouteEditorIntent.SelectEdge(null))
            val moving = actions.movingChannel
            if (wiring || moving !in pipes || moving?.let(CanvasIds::pipe) != selected) actions.movingChannel = null
        }
        BackHandler(enabled = actions.movingChannel != null || wiring) {
            when {
                actions.movingChannel != null -> actions.movingChannel = null
                chooseInput -> chooseInput = false
                candidates != null -> candidates = null
                inspecting != null -> onIntent(RouteEditorIntent.SelectEdge(null))
                else -> view.canvas.switchMode(CanvasMode.Pan)
            }
        }
    }
}

@Composable
internal fun rememberRouteWiring(
    view: PcbViewport,
    path: RouteBoardPath,
    shape: RouteTopology,
    state: RouteEditorUiState,
    titles: Map<String, String>,
    wiring: Boolean,
): RouteWiring {
    val visible = shape.visible
    val pipes = shape.pipes
    val selected = state.canvasSelection
    val resources = LocalResources.current
    val plan = if (wiring) {
        remember(visible, selected, pipes, titles, resources, LocalConfiguration.current) {
            PcbWirePlan(visible, selected, pipes, titles, resources)
        }
    } else {
        null
    }
    return RouteWiring(
        plan, path.inspecting, view, path,
        rememberSaveable(wiring, selected) { mutableStateOf(false) },
        remember(state.ownerId, wiring, visible) { mutableStateOf<List<SchemaEdge>?>(null) },
    )
}
