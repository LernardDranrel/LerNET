package app.lernet.ui.routes

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteTerminal
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.icons.LerNetSymbols

@Composable
internal fun ActionChips(
    node: RuleNodeRecord,
    nodes: List<RuleNodeRecord>,
    namingNodeId: String?,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val branching = nodes.any { it.parentId == node.id }
    var choosingTerminal by remember(node.id, branching) { mutableStateOf(false) }
    if (branching) {
        Text(stringResource(R.string.route_branch), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.route_branch_help), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        ChildRuleButton(node.id, onIntent)
        if (!choosingTerminal) {
            InstrumentKey(onClick = { choosingTerminal = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.route_branch_terminal))
            }
            return
        }
    }
    // v2: a ban is an Expert feature; the basic editor offers it only to keep an old rule visible.
    val legacyBlock = rememberSaveable(node.id) { node.action.equals("block", true) }
    val choices = basicOutcomeChoices(legacyBlock)
    Text(stringResource(R.string.rule_section_action), style = MaterialTheme.typography.titleSmall)
    val labels = choices.map { stringResource(it.second) }
    val keys = choices.map { it.first }
    InstrumentTabs(
        keys,
        if (branching) "" else node.action.lowercase(),
        { labels[keys.indexOf(it)] },
        { onIntent(RouteEditorIntent.RequestOutcome(node.id, choiceFor(it))) },
        options = TabOptions(tag = { "route_outcome_" + it }),
    )
    if (legacyBlock) {
        Text(
            stringResource(R.string.rule_block_expert_only),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.testTag("rule_block_expert_only"),
        )
    }
    if (node.action.equals("proxy", ignoreCase = true)) {
        Text(stringResource(R.string.rule_section_mode), style = MaterialTheme.typography.titleSmall)
        ProxyModeChips(node, nodes, namingNodeId, onIntent)
    }
    val help = choices.firstOrNull { node.action.equals(it.first, ignoreCase = true) }?.third
        ?: R.string.action_proxy_help
    Text(
        stringResource(help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!branching) ChildRuleButton(node.id, onIntent)
}

@Composable
private fun ChildRuleButton(nodeId: String, onIntent: (RouteEditorIntent) -> Unit) {
    InstrumentKey(
        onClick = { onIntent(RouteEditorIntent.AddChild(nodeId)) },
        modifier = Modifier.fillMaxWidth().testTag("route_child"),
    ) {
        Icon(LerNetSymbols.add(), contentDescription = null)
        Text(stringResource(R.string.route_add_child))
    }
}

@Composable
private fun ProxyModeChips(
    node: RuleNodeRecord,
    nodes: List<RuleNodeRecord>,
    namingNodeId: String?,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val kids = nodes.count { it.parentId == node.id }
    val parsed = RouteAction.entries.firstOrNull { it.name.equals(node.action, ignoreCase = true) } ?: return
    val stored = RouteTerminal.proxyMode(parsed, node.pipeName, kids)
    val shown = if (namingNodeId == node.id && node.pipeName.isBlank() && kids == 0) {
        RouteTerminal.ProxyMode.NAMED
    } else {
        stored
    }
    if (node.pipeName.isNotBlank() && kids > 0) {
        Text(stringResource(R.string.else_err_pipe_fork), color = MaterialTheme.colorScheme.error)
    }
    val options = buildList {
        add(RouteTerminal.ProxyMode.AUTO to OutcomeChoice.AUTO)
        add(RouteTerminal.ProxyMode.NAMED to OutcomeChoice.NAMED)
    }
    val labels = options.map { stringResource(modeLabel(it.first)) }
    val keys = options.map { it.first }
    InstrumentTabs(
        keys,
        shown ?: RouteTerminal.ProxyMode.FORK,
        { labels[keys.indexOf(it)] },
        { onIntent(RouteEditorIntent.RequestOutcome(node.id, options[keys.indexOf(it)].second)) },
        options = TabOptions(tag = { "route_mode_" + it.name }),
    )
}

private fun choiceFor(storage: String): OutcomeChoice = when (storage) {
    "direct" -> OutcomeChoice.DIRECT
    "block" -> OutcomeChoice.BLOCK
    "proxy" -> OutcomeChoice.AUTO
    else -> OutcomeChoice.AUTO
}

private fun modeLabel(mode: RouteTerminal.ProxyMode): Int = when (mode) {
    RouteTerminal.ProxyMode.AUTO -> R.string.mode_auto
    RouteTerminal.ProxyMode.NAMED -> R.string.mode_named
    RouteTerminal.ProxyMode.FORK -> R.string.mode_fork
}

internal fun showsNamedPipe(node: RuleNodeRecord, nodes: List<RuleNodeRecord>, namingNodeId: String?): Boolean {
    if (!node.action.equals("proxy", ignoreCase = true)) return false
    if (node.pipeName.isNotBlank()) return true
    return namingNodeId == node.id && nodes.none { it.parentId == node.id }
}

/** Basic-mode outcomes: VPN or direct. «Запрет» stays listed only for an existing old ban rule. */
internal fun basicOutcomeChoices(legacyBlock: Boolean): List<Triple<String, Int, Int>> = buildList {
    add(Triple("proxy", R.string.action_proxy, R.string.action_proxy_help))
    add(Triple("direct", R.string.action_direct, R.string.action_direct_help))
    if (legacyBlock) add(Triple("block", R.string.action_block, R.string.action_block_help))
}
