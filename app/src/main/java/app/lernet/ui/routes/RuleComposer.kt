package app.lernet.ui.routes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.ui.controls.ConditionCircuit
import app.lernet.ui.controls.ConnectionNetworkEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.RouteCountryEditor
import app.lernet.ui.controls.RoutePatternEditor
import app.lernet.ui.controls.RouteValueEditor
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton

@Composable
internal fun RuleComposer(node: RuleNodeRecord, hasChildren: Boolean, onIntent: (RouteEditorIntent) -> Unit) {
    val conditions = node.shownConditions()
    val commit = { next: RuleConditions -> onIntent(RouteEditorIntent.Update(node.withConditions(next))) }
    ConditionsComposer(conditions, commit, destination = outcomeCaption(node.action, node.pipeName, hasChildren))
}

/** Shared condition controls; adapters retain the identity and storage of each editor's node. */
@Composable
internal fun ConditionsComposer(
    conditions: RuleConditions,
    onChange: (RuleConditions) -> Unit,
    includeProcess: Boolean = false,
    requireBlocks: Boolean = true,
    destination: String = "Действие правила",
) {
    val commit = onChange
    Column(verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap)) {
        ConditionCircuit(conditions, destination, commit) { index, block ->
            BlockCard(
                block = block,
                onChange = { updated -> commit(conditions.copy(blocks = conditions.blocks.replaceAt(index, updated))) },
                onRemove = { commit(conditions.copy(blocks = conditions.blocks.filterIndexed { i, _ -> i != index })) },
            )
        }
        AddBlockMenu(includeProcess) { kind ->
            val values = if (kind == ConditionKind.PRIVATE) listOf("private") else emptyList()
            commit(conditions.copy(blocks = conditions.blocks + ConditionBlock(kind, values)))
        }
        if (requireBlocks && conditions.blocks.isEmpty()) {
            Text(
                stringResource(R.string.rule_blocks_required),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            stringResource(R.string.rule_block_model),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BlockCard(block: ConditionBlock, onChange: (ConditionBlock) -> Unit, onRemove: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth().padding(LerNetDimens.contentPadding),
            verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    blockTitle(block.kind),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                InstrumentIconKey(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                    Icon(
                        LerNetSymbols.delete(),
                        contentDescription = stringResource(R.string.rule_delete_condition, blockTitle(block.kind))
                    )
                }
            }
            BlockValues(block, onChange)
        }
    }
}

@Composable
private fun BlockValues(block: ConditionBlock, onChange: (ConditionBlock) -> Unit) {
    when (block.kind) {
        ConditionKind.CONNECTION_NETWORK -> ConnectionNetworkEditor(block.connection) {
            onChange(block.copy(connection = it))
        }
        ConditionKind.DOMAIN -> RoutePatternEditor(block, onChange)
        ConditionKind.CIDR, ConditionKind.PORT, ConditionKind.NETWORK ->
            RouteValueEditor(block, onChange)
        ConditionKind.APP -> {
            AppSelectionField(block.values) { onChange(block.copy(values = it)) }
            RoutePatternEditor(block, onChange)
        }
        ConditionKind.PROCESS -> {
            Text(
                stringResource(R.string.expert_inactive_android), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            RoutePatternEditor(block, onChange)
        }
        ConditionKind.GEOIP, ConditionKind.PRIVATE -> RouteCountryEditor(block, onChange)
    }
}

@Composable
private fun AddBlockMenu(includeProcess: Boolean, onAdd: (ConditionKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        InstrumentAuxKey(onClick = { open = true }, modifier = Modifier.fillMaxWidth().lernetButton().testTag("rule_add_condition")) {
            Icon(LerNetSymbols.add(), contentDescription = null)
            Text(stringResource(R.string.rule_add_block))
        }
        InstrumentMenu(
            expanded = open,
            onDismissRequest = { open = false },
            properties = PopupProperties(focusable = true, clippingEnabled = true),
        ) {
            ConditionKind.entries.filter { includeProcess || it != ConditionKind.PROCESS }.forEach { kind ->
                InstrumentMenuItem(
                    text = { Text(blockTitle(kind)) },
                    modifier = Modifier.testTag("rule_add_" + kind.name),
                    onClick = {
                        open = false
                        onAdd(kind)
                    },
                )
            }
        }
    }
}

@Composable
internal fun blockTitle(kind: ConditionKind): String = when (kind) {
    ConditionKind.DOMAIN -> stringResource(R.string.rule_block_domain)
    ConditionKind.GEOIP -> stringResource(R.string.rule_block_geo)
    ConditionKind.PRIVATE -> stringResource(R.string.rule_block_private)
    ConditionKind.CIDR -> stringResource(R.string.rule_block_cidr)
    ConditionKind.PORT -> stringResource(R.string.rule_block_port)
    ConditionKind.NETWORK -> stringResource(R.string.rule_block_transport)
    ConditionKind.APP -> stringResource(R.string.rule_block_app)
    ConditionKind.PROCESS -> stringResource(R.string.expert_condition_process)
    ConditionKind.CONNECTION_NETWORK -> stringResource(R.string.rule_block_connection_network)
}

private fun <T> List<T>.replaceAt(index: Int, value: T): List<T> =
    mapIndexed { i, item -> if (i == index) value else item }
