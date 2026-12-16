package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyStage
import app.lernet.routing.policy.PolicyTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val VERSIONS_PREVIEW_HINT =
    "Один пример для всех версий. Сетевых запросов нет. " +
        "Для папки показано правило выбора, конкретная кассета зависит от связи."

fun PolicyStage.title() = when (this) {
    PolicyStage.RUNNING -> "В работе"
    PolicyStage.SAVED -> "Сохранено"
    PolicyStage.DRAFT -> "Черновик"
}

fun PolicyPathVersions.label(stage: PolicyStage) = when {
    stage == PolicyStage.RUNNING && !hasAcknowledgement -> "Оценка по доступной библиотеке"
    stage == PolicyStage.DRAFT -> "Черновик · на основе версии ${draft.revision}"
    else -> "${stage.title()} · версия ${policy(stage).revision}"
}

/** Same immutable packet, no DNS, HTTP or other active checks. */
@Composable
fun PathComparisonKey(
    versions: PolicyPathVersions,
    input: PolicySimulationInput,
    label: @Composable (PolicyTarget, NetworkPolicy) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (versions.stages.size < 2) return
    var show by rememberSaveable(versions, input) { mutableStateOf(false) }
    InstrumentAuxKey({ show = true }, modifier.testTag("path_compare_open"), enabled = enabled) { Text("Сравнить путь") }
    if (!show) return
    val close = { show = false }
    InstrumentDialog(
        close, { InstrumentKey(close, Modifier.testTag("path_compare_close")) { Text("Закрыть") } },
        modifier = Modifier.testTag("path_compare"), title = { Text("Путь по версиям") }, text = {
            PathCalculation(versions, input, label)
        }
    )
}

private sealed interface ComparisonState {
    data object Loading : ComparisonState
    data object Failed : ComparisonState
    class Complete(val rows: List<PolicyPathVersions.Result>) : ComparisonState
}

@Composable
private fun PathCalculation(
    versions: PolicyPathVersions,
    input: PolicySimulationInput,
    label: @Composable (PolicyTarget, NetworkPolicy) -> String,
) {
    // Own the job in the window that observes it. A fast completion cannot race the creation
    // of a separate dialog composition. Dismissal cancels publication into the next window.
    var attempt by remember(versions, input) { mutableIntStateOf(0) }
    var state by remember(versions, input, attempt) { mutableStateOf<ComparisonState>(ComparisonState.Loading) }
    LaunchedEffect(versions, input, attempt) {
        state = try {
            ComparisonState.Complete(withContext(Dispatchers.Default) { versions.compare(input) })
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            ComparisonState.Failed
        }
    }
    when (val current = state) {
        ComparisonState.Loading -> Text("Считаем путь…", Modifier.testTag("path_calculating"))
        ComparisonState.Failed -> DialogList(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item {
                Text("Не удалось сравнить версии. Проверьте пример и схему.", color = LightGuide.problem)
            }
            item {
                InstrumentAuxKey({ attempt++ }, Modifier.fillMaxWidth().testTag("path_retry")) { Text("Повторить расчёт") }
            }
        }
        is ComparisonState.Complete -> PathRows(versions, current.rows, label)
    }
}

@Composable
private fun PathRows(
    versions: PolicyPathVersions,
    rows: List<PolicyPathVersions.Result>,
    label: @Composable (PolicyTarget, NetworkPolicy) -> String,
) {
    DialogList(Modifier.fillMaxWidth().testTag("path_versions"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            Text(
                VERSIONS_PREVIEW_HINT,
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
        }
        itemsIndexed(rows) { i, row ->
            val preview = row.preview
            val policy = versions.policy(row.stage)
            Column(
                Modifier.fillMaxWidth().testTag("path_version_" + row.stage.name),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PrintedDivider()
                Text(versions.label(row.stage), style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
                when (preview.confidence) {
                    PolicyPreviewConfidence.MATCHED -> {
                        val rule = requireNotNull(preview.selected).rule
                        val where = rule.target.channelPath.mapNotNull { id ->
                            policy.channels.find { it.id == id }?.name
                        } + label(rule.target.target, policy)
                        Text(where.joinToString(" → "), style = MaterialTheme.typography.titleMedium)
                        val names = rule.nodeIds.mapNotNull { id ->
                            (sequenceOf(policy.device) + policy.trees.asSequence())
                                .mapNotNull { tree -> tree.nodes.firstOrNull { it.id == id } }
                                .firstOrNull()?.title?.takeIf(String::isNotBlank)
                        }
                        Text(
                            when {
                                rule.nodeIds.isEmpty() -> "По умолчанию"
                                names.isEmpty() -> "Шаг ${preview.selected!!.ruleIndex + 1}"
                                else -> names.joinToString(" → ")
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (rule.protected) Text("Прямой выход запрещён", color = LightGuide.phosphor)
                        rule.redirect?.let { redirect ->
                            Text("Назначение · " + listOfNotNull(redirect.address, redirect.port?.let { "порт $it" }).joinToString(" · "))
                        }
                        if (i > 0) {
                            rows[i - 1].sameDecision(row)?.let { same ->
                                Text(
                                    if (same) "Решение совпадает с предыдущим" else "Решение изменилось",
                                    style = MaterialTheme.typography.bodySmall, color = if (same) LightGuide.muted else LightGuide.hold
                                )
                            }
                        }
                    }
                    PolicyPreviewConfidence.INCOMPLETE -> Text(
                        "Нужны данные · " + preview.missingFacts.joinToString(),
                        color = LightGuide.warning
                    )
                    PolicyPreviewConfidence.INVALID -> Text(preview.errors.firstOrNull() ?: "Исправь схему", color = LightGuide.problem)
                    PolicyPreviewConfidence.NO_MATCH -> Text("Подходящего пути нет")
                }
            }
        }
    }
}
