package app.lernet.ui.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteDecisionButton
import app.lernet.ui.controls.possibleRouteLabel
import app.lernet.ui.controls.title

@Composable
internal fun ExpertPreview(preview: PolicyRoutePreview, policy: NetworkPolicy, bundle: TransferBundle, stageLabel: String) {
    PanelCard {
        val title = when (preview.confidence) {
            PolicyPreviewConfidence.MATCHED -> R.string.expert_simulation_matched
            PolicyPreviewConfidence.INCOMPLETE -> R.string.expert_simulation_incomplete
            PolicyPreviewConfidence.NO_MATCH -> R.string.expert_simulation_no_match
            PolicyPreviewConfidence.INVALID -> R.string.expert_simulation_invalid
        }
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(stageLabel, style = MaterialTheme.typography.labelSmall)
        preview.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
        if (preview.missingFacts.isNotEmpty()) {
            Text(stringResource(R.string.expert_simulation_missing, preview.missingFacts.joinToString(", ")))
        }
        val names = (listOf(policy.device) + policy.trees).flatMap { it.nodes }.associateBy { it.id }
        RouteDecisionButton(preview) { id -> names[id]?.title }
        preview.selected?.let { selected ->
            selected.rule.nodeIds.forEach { Text(names[it]?.title?.ifBlank { stringResource(R.string.expert_rule_unnamed) } ?: it) }
            if (selected.rule.nodeIds.isEmpty()) Text(stringResource(R.string.expert_simulation_default))
            val color = if (selected.rule.target.target == PolicyTarget.Block) {
                MaterialTheme.colorScheme.error
            } else {
                LightGuide.success
            }
            Text(targetTitle(selected.rule.target.target, bundle, policy), style = MaterialTheme.typography.titleSmall, color = color)
            if (selected.rule.protected) ExpertHint(R.string.expert_rule_protected)
            selected.rule.redirect?.let {
                Text(
                    "Назначение · " + listOfNotNull(it.address, it.port?.let { port -> "порт $port" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
internal fun ExpertSimulationPath(
    result: PolicyRoutePreview,
    policy: NetworkPolicy,
    bundle: TransferBundle,
) {
    var candidateIndex by remember(result) { mutableIntStateOf(0) }
    val candidate = result.selected ?: result.candidates.getOrNull(candidateIndex)
    if (candidate == null) return
    PanelCard {
        Text(
            stringResource(
                if (result.selected == null) {
                    R.string.expert_simulation_possible_path
                } else {
                    R.string.expert_simulation_confirmed_path
                }
            ),
            style = MaterialTheme.typography.titleMedium
        )
        if (result.selected == null) {
            var choose by remember(result) { mutableStateOf(false) }
            InstrumentAuxKey({ choose = true }, Modifier.fillMaxWidth().testTag("possible_branches")) {
                Text("Возможные ветки · ${candidateIndex + 1} из ${result.candidates.size}")
            }
            val labels = remember(policy) { (listOf(policy.device) + policy.trees).flatMap { it.nodes }.associateBy { it.id } }
            if (choose) {
                val choices = result.candidates.mapIndexed { index, option ->
                    val target = targetTitle(option.rule.target.target, bundle, policy)
                    index.toString() to possibleRouteLabel(option, target) { labels[it]?.title }
                }
                ChoiceSheet(
                    "Возможные ветки", choices, { choose = false },
                    chosen = candidateIndex.toString()
                ) { key ->
                    candidateIndex = key.toInt()
                    choose = false
                }
            }
            Text(
                possibleRouteLabel(
                    candidate,
                    targetTitle(candidate.rule.target.target, bundle, policy)
                ) { labels[it]?.title },
                style = MaterialTheme.typography.titleSmall
            )
            if (candidate.match.result == PolicyMatchResult.UNKNOWN) {
                Text(stringResource(R.string.expert_simulation_step_unknown, candidate.match.missingFacts.joinToString(", ")))
            } else {
                Text("Условия подходят, но выше есть ветка с неизвестными данными.")
            }
        }
        val trees = (listOf(policy.device) + policy.trees).filter { it.scope in candidate.rule.scopes || it.scope == PolicyScope.Device }
        trees.forEach { tree ->
            SimulationTree(
                tree, policy, bundle,
                ExpertGraphTrace(
                    highlightedNodes = candidate.rule.nodeIds.toSet(),
                    highlightedChannels = candidate.rule.target.channelPath.toSet(),
                    highlightRoot = true,
                ),
            )
        }
        Text(targetTitle(candidate.rule.target.target, bundle, policy), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun SimulationTree(tree: PolicyTree, policy: NetworkPolicy, bundle: TransferBundle, trace: ExpertGraphTrace) {
    Text(scopeTitle(tree.scope, bundle), style = MaterialTheme.typography.titleSmall)
    ExpertGraph(
        ExpertGraphSource(tree, bundle, policy, emptySet()),
        actions = ExpertGraphActions({}, {}, {}, { _, _ -> }, {}),
        modifier = Modifier.fillMaxWidth().height(340.dp),
        trace = trace,
        readOnly = true,
    )
}
