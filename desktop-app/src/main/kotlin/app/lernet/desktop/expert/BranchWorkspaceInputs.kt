package app.lernet.desktop.expert

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.lernet.desktop.DesktopWireTools
import app.lernet.desktop.InspectorDismissal
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.PcbProbeCatalog

internal class BranchBoard(
    val tree: PolicyTree,
    val branches: DesktopRuleBranches,
    val targetName: (PolicyNode) -> String,
    val inactiveReason: (PolicyNode) -> String?,
    val highlighted: Set<String> = emptySet(),
    val initialFocus: String? = null,
)

internal class BranchSelection(
    val selectedId: String?,
    val onSelect: (PolicyNode?) -> Unit,
    val channels: List<BoardChannel> = emptyList(),
    val wireTools: DesktopWireTools? = null,
    val selectedChannel: String? = null,
    val openChannel: (String) -> Unit = {},
)

internal class BranchCommands(
    val canAdd: (PolicyNode?) -> Boolean,
    val add: (PolicyNode?) -> Unit,
    val move: (String, PolicyCanvasPoint) -> Unit,
    val arrange: () -> Unit,
    val edit: (PolicyNode?) -> Unit,
    val delete: ((PolicyNode) -> Unit)? = null,
    val canDelete: (PolicyNode) -> Boolean = { true },
    val reorder: ((PolicyNode, Int) -> Unit)? = null,
)

internal class BranchChrome(
    val menuItems: @Composable (close: () -> Unit) -> Unit = {},
    val scopePicker: @Composable () -> Unit,
    val listExtras: LazyListScope.(select: (PolicyNode?) -> Unit) -> Unit = {},
    val listBadges: @Composable (PolicyNode) -> Unit = {},
    val inspector: @Composable (Modifier, InspectorDismissal, focusId: String?, go: (String?) -> Unit) -> Unit,
)

internal class BranchOptions(
    val layoutEnabled: Boolean = true,
    val overlayOpen: Boolean = false,
    val compilePacket: () -> PolicyProgram,
    val catalog: PcbProbeCatalog? = null,
)
