package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.text.PathCheckWords
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.RouteDecisionButton
import app.lernet.ui.controls.label
import app.lernet.ui.controls.possibleRouteLabel
import app.lernet.ui.controls.title
import kotlinx.coroutines.delay

@Composable
internal fun PreviewRun.Result() {
    with(form) {
        if (calculationFailed) {
            ExpertMessage(
                "Не удалось рассчитать путь",
                "Проверьте пример и схему, затем повторите расчёт.", error = true
            )
        }
        preview?.takeIf { !showRecorded }?.let { result ->
            ExpertPanel("Результат локального расчёта") {
                Text(versions.label(stage), color = ExpertColors.blue)
                Text(
                    when {
                        input.connectionObserved -> input.connection.asObservation().caption()
                        history != null && !editable -> "Сеть подключения не записана"
                        else -> "Сеть примера не задана"
                    },
                    color = ExpertColors.muted
                )
                val labels = remember(policy) {
                    policy?.let { (listOf(it.device) + it.trees).flatMap { tree -> tree.nodes }.associateBy { node -> node.id } }
                }
                when (result.confidence) {
                    PolicyPreviewConfidence.MATCHED -> {
                        Matched(result)
                    }
                    PolicyPreviewConfidence.INCOMPLETE -> Incomplete(result) { id -> labels?.get(id)?.title }
                    PolicyPreviewConfidence.NO_MATCH ->
                        ExpertMessage(PathCheckWords.NO_MATCH, "Подтверждённый путь не найден.", warning = true)
                    PolicyPreviewConfidence.INVALID ->
                        result.errors.forEach { ExpertMessage(PathCheckWords.INVALID, it, error = true) }
                }
                RouteDecisionButton(result) { id -> labels?.get(id)?.title }
            }
        }
    }
}

@Composable
private fun PreviewRun.Matched(result: PolicyRoutePreview) {
    with(form) {
        val rule = requireNotNull(result.selected).rule
        val color = if (rule.target.target == PolicyTarget.Block) ExpertColors.red else ExpertColors.green
        Text(
            ExpertPolicyEditing.targetName(rule.target.target, state, versions.policy(stage)),
            color = color,
            fontSize = 20.sp
        )
        if (rule.protected) ExpertTag("Прямой выход запрещён для всей ветки")
        rule.redirect?.let { redirect ->
            Text(
                "Перенаправление: ${redirect.address ?: "исходный адрес"}:${redirect.port ?: "исходный порт"}",
                color = ExpertColors.muted
            )
        }
        if (result.nodeIds.isEmpty()) Text("Применён путь по умолчанию.", color = ExpertColors.muted)
    }
}

@Composable
private fun PreviewRun.Incomplete(result: PolicyRoutePreview, title: (String) -> String?) {
    with(form) {
        ExpertMessage(
            PathCheckWords.INCOMPLETE,
            "Неизвестная ранняя ветка может изменить результат. Подтверждённый путь не выбран.",
            warning = true
        )
        result.missingFacts.forEach { Text("Нужно уточнить: $it", color = ExpertColors.muted) }
        ExpertSelect<Int?>(
            "Возможные ветки",
            listOf(null to "Выбери ветку для просмотра") + result.candidates.map {
                val target = ExpertPolicyEditing.targetName(it.rule.target.target, state, versions.policy(stage))
                it.ruleIndex to possibleRouteLabel(it, target) { id -> title(id) }
            },
            candidateIndex, tag = "simulation_candidate"
        ) { candidateIndex = it }
        selectedCandidate?.let { candidate ->
            Text(
                if (candidate.match.result == PolicyMatchResult.UNKNOWN) {
                    "Условия этой ветки известны не полностью."
                } else {
                    "Условия этой ветки совпали, но более ранняя неизвестная ветка может изменить выбор."
                },
                color = ExpertColors.amber
            )
            candidate.match.missingFacts.forEach { Text("Для этой ветки нужно: $it", color = ExpertColors.muted) }
        }
    }
}

@Composable
internal fun PreviewRun.Diagram() {
    with(form) {
        var shownNodes by remember(pathIds) { mutableStateOf(emptySet<String>()) }
        var shownScope by remember(policy, preview, showRecorded, candidateIndex) {
            mutableStateOf(initialScope())
        }
        LaunchedEffect(pathIds, state.reducedMotion) {
            shownNodes = emptySet()
            pathIds.forEach { id ->
                if (!state.reducedMotion) delay(180)
                shownNodes = shownNodes + id
            }
        }
        policy?.takeIf { recordedPathAvailable || !showRecorded && preview != null }?.let { selectedPolicy ->
            ExpertPanel(
                if (showRecorded) {
                    PathCheckWords.RECORDED
                } else if (selectedCandidate != null) {
                    "Возможная ветка · не подтверждена"
                } else {
                    versions.label(stage)
                }
            ) {
                if (showRecorded && pathIds.isEmpty()) {
                    Text(
                        "Узлы пути не переданы ядром. Подсветка недоступна.",
                        color = ExpertColors.muted
                    )
                }
                val scopes = (listOf(PolicyScope.Device) + selectedPolicy.trees.map { it.scope }).distinct()
                ExpertSelect(
                    "Участок пути",
                    scopes.map { it to ExpertPolicyEditing.scopeName(it, state) },
                    shownScope,
                    tag = "simulation_scope"
                ) {
                    shownScope = it
                }
                val graphState = state.copy(draft = selectedPolicy, selectedScope = shownScope)
                Board(graphState, shownScope, shownNodes)
                EditLinks()
            }
        }
    }
}

@Composable
private fun PreviewRun.Board(graphState: ExpertUiState, shownScope: PolicyScope, shownNodes: Set<String>) {
    with(form) {
        ExpertGraph(
            ExpertPolicyEditing.tree(graphState.draft, shownScope), graphState,
            Modifier.fillMaxWidth().height(380.dp),
            highlightedNodeIds = shownNodes,
            highlightedRoot = !showRecorded &&
                (preview?.confidence == PolicyPreviewConfidence.MATCHED || selectedCandidate != null),
            highlightedDefaultTarget = !showRecorded &&
                (
                    preview?.confidence == PolicyPreviewConfidence.MATCHED &&
                        preview?.nodeIds?.isEmpty() == true ||
                        selectedCandidate?.rule?.nodeIds?.isEmpty() == true
                    ),
            possiblePath = selectedCandidate != null
        )
    }
}

@Composable
private fun PreviewRun.EditLinks() {
    with(form) {
        if (!showRecorded && preview?.confidence == PolicyPreviewConfidence.MATCHED) {
            preview?.scopes
                .orEmpty().distinct().forEach { scope ->
                    InstrumentAuxKey(onClick = {
                        onIntent(ExpertIntent.SelectScope(scope))
                        openRoutes()
                    }) {
                        Text("Редактировать: ${ExpertPolicyEditing.scopeName(scope, state)}")
                    }
                }
        }
    }
}

private fun PreviewRun.initialScope(): PolicyScope = with(form) {
    if (recordedPathAvailable && policy != null) {
        (listOf(policy.device) + policy.trees)
            .firstOrNull { tree -> tree.nodes.any { it.id in pathIds } }?.scope ?: PolicyScope.Device
    } else {
        selectedCandidate?.rule?.scopes?.firstOrNull() ?: preview?.scopes?.firstOrNull() ?: PolicyScope.Device
    }
}
