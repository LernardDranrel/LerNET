package app.lernet.ui.expert

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope

/** Never recreate destructive approval across a rotation or a different template. */
internal class BranchRemoval(
    val node: PolicyNode,
    val scope: PolicyScope,
    val base: NetworkPolicy,
    val inventory: TransferBundle,
) {
    val result = ExpertEdits.removeNode(base, scope, node.id)
    val descendants = (ExpertEdits.tree(base, scope).nodes.size - ExpertEdits.tree(result, scope).nodes.size - 1).coerceAtLeast(0)

    fun current(session: ExpertSchemaSession): Boolean =
        scope == session.scope && base == session.policy && inventory == session.bundle && result != session.policy
}

internal class ExpertSchemaDialogs(
    chooseScopeState: MutableState<Boolean>,
    changesState: MutableState<Boolean>,
    helpState: MutableState<Boolean>,
    editingState: MutableState<PolicyNode?>,
    deletingState: MutableState<BranchRemoval?>,
    channelTrailState: MutableState<List<String>>,
    transferOpenState: MutableState<Boolean>,
) {
    var chooseScope by chooseScopeState
    var changes by changesState
    var help by helpState
    var editing by editingState
    var deleting by deletingState
    var channelTrail by channelTrailState
    var transferOpen by transferOpenState

    val channelDetail get() = channelTrail.lastOrNull()
    val open get() = editing != null || deleting != null || channelDetail != null || chooseScope || help || changes || transferOpen

    fun openChannel(id: String) {
        val existing = channelTrail.indexOf(id)
        channelTrail = if (existing < 0) channelTrail + id else channelTrail.take(existing + 1)
    }

    fun resetOwner() {
        editing = null
        deleting = null
        channelTrail = emptyList()
    }
}

@Composable
internal fun rememberSchemaDialogs(
    version: ExpertBoardVersion,
    scope: PolicyScope,
    policy: NetworkPolicy,
    formMemory: ExpertFormMemory,
) = ExpertSchemaDialogs(
    remember { mutableStateOf(false) },
    remember(version.hasActions) { mutableStateOf(false) },
    remember { mutableStateOf(false) },
    formMemory.rememberField<PolicyNode?> { null },
    remember(scope) { mutableStateOf<BranchRemoval?>(null) },
    remember(scope, policy.channels) { mutableStateOf(emptyList<String>()) },
    rememberSaveable(scope) { mutableStateOf(false) },
)
