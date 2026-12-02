package app.lernet.ui.expert

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.icons.LerNetSymbols

/** Actions stay with their node; menu closures never act on a different selection. */
@Composable
internal fun ExpertNodeActions(
    node: PolicyNode?, tree: PolicyTree, onEdit: () -> Unit, onAdd: () -> Unit,
    onOtherwise: () -> Unit, onMove: (Int) -> Unit, onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        InstrumentAuxKey(onEdit, Modifier.weight(1f)) {
            Icon(LerNetSymbols.edit(), contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.expert_selected_properties))
        }
        ExpertNodeMenu(node, tree, onAdd, onOtherwise, onMove, onDelete)
    }
}

@Composable
internal fun ExpertNodeMenu(
    node: PolicyNode?, tree: PolicyTree, onAdd: () -> Unit, onOtherwise: () -> Unit,
    onMove: (Int) -> Unit, onDelete: () -> Unit, onEdit: (() -> Unit)? = null, onChannel: (() -> Unit)? = null,
    canAdd: Boolean = node == null || ExpertEdits.canAddChild(node),
    showOtherwise: Boolean = node != null && canAddMissingOtherwise(tree, node),
    extraItems: @Composable (close: () -> Unit) -> Unit = {},
) {
    var expanded by remember(tree.scope, node?.id) { mutableStateOf(false) }
    Box {
        InstrumentIconKey({ expanded = true }) {
            Icon(LerNetSymbols.more(), contentDescription = stringResource(R.string.expert_node_options))
        }
        InstrumentMenu(expanded, onDismissRequest = { expanded = false }) {
            if (onEdit != null) {
                InstrumentMenuItem(text = { Text(stringResource(R.string.expert_selected_properties)) },
                    onClick = { expanded = false; onEdit() })
            }
            if (onChannel != null) {
                InstrumentMenuItem(text = { Text(stringResource(R.string.expert_channel_incoming)) },
                    onClick = { expanded = false; onChannel() })
            }
            InstrumentMenuItem(
                text = { Text(stringResource(R.string.route_add_child)) },
                enabled = canAdd,
                onClick = { expanded = false; onAdd() },
            )
            if (showOtherwise) {
                InstrumentMenuItem(text = { Text(stringResource(R.string.expert_add_otherwise)) },
                    onClick = { expanded = false; onOtherwise() })
            }
            if (node != null && !PolicyOtherwise.isOtherwise(node)) {
                listOf(-1 to R.string.expert_move_up, 1 to R.string.expert_move_down).forEach { (direction, label) ->
                    InstrumentMenuItem(text = { Text(stringResource(label)) },
                        enabled = PolicyBranchEditing.canMoveNode(tree, node.id, direction),
                        onClick = { expanded = false; onMove(direction) })
                }
                InstrumentMenuItem(text = { Text(stringResource(R.string.expert_remove)) },
                    onClick = { expanded = false; onDelete() })
            }
            extraItems { expanded = false }
        }
    }
}
