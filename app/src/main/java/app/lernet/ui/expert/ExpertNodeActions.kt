package app.lernet.ui.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.icons.LerNetSymbols

/** Actions stay with their node; menu closures never act on a different selection. */
@Composable
internal fun ExpertNodeActions(
    node: PolicyNode?,
    tree: PolicyTree,
    onAdd: () -> Unit,
    onOtherwise: () -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onChannel: (() -> Unit)? = null,
    onChild: (() -> Unit)? = null,
    canAdd: Boolean = node == null || ExpertEdits.canAddChild(node),
    showOtherwise: Boolean = node != null && canAddMissingOtherwise(tree, node),
    close: () -> Unit,
    extraItems: @Composable (close: () -> Unit) -> Unit = {},
) {
    if (onEdit != null) {
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.expert_selected_properties)) },
            onClick = {
                close()
                onEdit()
            }
        )
    }
    if (onChannel != null) {
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.expert_channel_incoming)) },
            onClick = {
                close()
                onChannel()
            }, modifier = Modifier.testTag("branch-channel")
        )
    }
    if (onChild != null) {
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.expert_open_child_scheme)) },
            onClick = {
                close()
                onChild()
            }, modifier = Modifier.testTag("branch-scheme-open")
        )
    }
    InstrumentMenuItem(
        text = { Text(stringResource(R.string.route_add_child)) },
        enabled = canAdd,
        onClick = {
            close()
            onAdd()
        },
    )
    if (showOtherwise) {
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.expert_add_otherwise)) },
            onClick = {
                close()
                onOtherwise()
            }
        )
    }
    if (node != null && !PolicyOtherwise.isOtherwise(node)) {
        listOf(-1 to R.string.expert_move_up, 1 to R.string.expert_move_down).forEach { (direction, label) ->
            InstrumentMenuItem(
                text = { Text(stringResource(label)) },
                enabled = PolicyBranchEditing.canMoveNode(tree, node.id, direction),
                onClick = {
                    close()
                    onMove(direction)
                }
            )
        }
        InstrumentMenuItem(
            text = { Text(stringResource(R.string.expert_remove)) },
            onClick = {
                close()
                onDelete()
            }, modifier = Modifier.testTag("expert_delete_branch")
        )
    }
    extraItems(close)
}

@Composable
internal fun BranchOptionsKey(identity: String?, items: @Composable (close: () -> Unit) -> Unit) {
    var expanded by remember(identity) { mutableStateOf(false) }
    Box {
        InstrumentIconKey(
            { expanded = true },
            Modifier.testTag(if (identity == null) "branch-options-root" else "branch-options:" + identity)
        ) {
            Icon(LerNetSymbols.more(), contentDescription = stringResource(R.string.expert_node_options))
        }
        InstrumentMenu(expanded, onDismissRequest = { expanded = false }) {
            items { expanded = false }
        }
    }
}
