package app.lernet.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.lernet.routing.RouteBoardLayout
import app.lernet.ui.controls.PcbAddress
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbDirectory

internal data class RouteMapOverview(
    val cards: Map<String, Rect>,
    val edges: List<Pair<String, String>>,
    val selected: String,
    val dragging: Boolean,
    val layout: RouteBoardLayout,
    val branches: List<PcbBranchKey>,
    val initialBranch: String?,
    val probeRun: Int?,
    val probeBranch: String?,
    val onBranch: (String) -> Unit,
    val directory: (() -> PcbDirectory)? = null,
    val onLocate: (PcbAddress) -> Unit = {},
    val addFirst: (() -> Unit)? = null,
    val moveSelected: ((Offset) -> Unit)? = null,
    val wires: WireToolbar? = null,
)
