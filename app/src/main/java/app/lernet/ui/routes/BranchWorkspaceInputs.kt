package app.lernet.ui.routes

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PcbProbeResult

internal class BranchDocument(
    val owner: Any,
    val ownerTitle: String,
    val index: RuleBranchIndex,
    val inactive: Set<String>,
    val targetLabel: @Composable (PolicyNode) -> String,
    val compilePacket: () -> PolicyProgram,
    val catalog: PcbProbeCatalog,
)

internal class BranchCommands(
    val canAdd: (PolicyNode?) -> Boolean,
    val onAdd: (PolicyNode?) -> Unit,
    val onEdit: (PolicyNode?) -> Unit,
    val nodeMenu: @Composable (PolicyNode?, close: () -> Unit) -> Unit,
    val onReorder: ((PolicyNode, Int) -> Unit)? = null,
)

internal class BranchTools(
    val onHelp: () -> Unit,
    val onTransfer: (() -> Unit)? = null,
    val onLeave: (() -> Unit)? = null,
    val history: @Composable (close: () -> Unit) -> Unit = {},
)

internal class BranchViews(
    val header: @Composable (branch: String?, goUp: (() -> Unit)?, actions: @Composable RowScope.() -> Unit) -> Unit,
    val board: @Composable (PcbProbeResult?, PcbWorkspaceActions) -> Unit,
)
