package app.lernet.ui.expert

import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree

internal class ExpertGraphSource(
    val sourceTree: PolicyTree,
    val bundle: TransferBundle,
    val policy: NetworkPolicy,
    val inactive: Set<String>,
)

internal class ExpertGraphActions(
    val onEdit: (PolicyNode) -> Unit,
    val onChannel: (String) -> Unit,
    val onRoot: () -> Unit,
    val onPosition: (String, PolicyCanvasPoint) -> Unit,
    val onAlign: () -> Unit,
)

internal class ExpertGraphSelection(
    val selectedKey: String? = null,
    val focusBranch: String? = null,
    val onSelect: ((String) -> Unit)? = null,
)

internal class ExpertGraphTrace(
    val highlightedNodes: Set<String> = emptySet(),
    val highlightedChannels: Set<String> = emptySet(),
    val highlightRoot: Boolean = false,
    val playbackRun: Int? = null,
    val packetExit: PolicyExit? = null,
)
