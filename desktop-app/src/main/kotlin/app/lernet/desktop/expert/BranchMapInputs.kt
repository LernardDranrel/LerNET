package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import app.lernet.desktop.DesktopWireTools
import app.lernet.desktop.InspectedWire
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.PcbProbeResult

internal class BranchMapModel(
    val tree: PolicyTree,
    val branches: DesktopRuleBranches,
    val targetName: (PolicyNode) -> String,
    val inactiveReason: (PolicyNode) -> String?,
    val channels: List<BoardChannel>,
)

internal class BranchMapView(
    val focusId: String?,
    val selectedId: String?,
    val expanded: Set<String>,
    val collapsedOrigin: Boolean,
    val cameraRequest: Int,
    val selectedChannel: String?,
) {
    val selectedKey = selectedChannel?.let(PolicyCanvasKeys::channel) ?: selectedId?.let(PolicyCanvasKeys::node)
        ?: PolicyCanvasKeys.ROOT
}

internal class BranchMapActions(
    val select: (PolicyNode?) -> Unit,
    val fold: (String?) -> Unit,
    val move: (String, PolicyCanvasPoint) -> Unit,
    val openChannel: (String) -> Unit,
    val arrange: () -> Unit,
    val onBranch: (PolicyNode) -> Unit = {},
    val onEditPart: ((PolicyNode?) -> Unit)? = null,
    val onAddPart: (PolicyNode?) -> (() -> Unit)? = { null },
)

internal class BranchMapPreview(
    val highlighted: Set<String>,
    val packet: PcbProbeResult?,
    val highlightInput: Boolean = false,
    val tentative: Boolean = false,
)

internal class BranchMapTools(
    val layoutEnabled: Boolean,
    val foldEnabled: Boolean = true,
    val toolsOpen: Boolean? = null,
    val closeTools: () -> Unit = {},
    val selectionActions: (@Composable (PolicyNode?, close: () -> Unit) -> Unit)? = null,
    val wireTools: DesktopWireTools? = null,
    val onWiring: (Boolean, InspectedWire?) -> Unit = { _, _ -> },
)
