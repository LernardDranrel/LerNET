package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.PolicyChanges
import app.lernet.routing.policy.NetworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ReviewStep(val label: String) {
    PENDING("Сохранено"),
    EDITED("Черновик"),
    COMBINED("Итог")
}

/** Read-only, on demand. Reviewing a draft has no side effect on the tunnel or storage. */
@Composable
fun PolicyReviewKey(
    applied: NetworkPolicy?,
    saved: NetworkPolicy,
    draft: NetworkPolicy,
    profiles: Map<String, String>,
    folders: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    val pending = applied != null && applied != saved
    val editing = draft != saved
    if (!pending && !editing) return
    var dialog by rememberSaveable { mutableStateOf(false) }
    InstrumentAuxKey({ dialog = true }, modifier.testTag("expert_review_changes")) { Text("Что изменится") }
    if (!dialog) return

    val stages = buildList {
        if (pending && editing) add(ReviewStep.COMBINED)
        if (pending) add(ReviewStep.PENDING)
        if (editing) add(ReviewStep.EDITED)
    }
    var tab by rememberSaveable(stages) { mutableStateOf(stages.first()) }
    val step = tab.takeIf { it in stages } ?: stages.first()
    val from = if (step == ReviewStep.EDITED) saved else applied ?: saved
    val to = if (step == ReviewStep.PENDING) saved else draft
    val caption = when (step) {
        ReviewStep.PENDING -> "В работе · версия ${from.revision} → сохранено · версия ${to.revision}"
        ReviewStep.EDITED -> "Сохранено · версия ${from.revision} → черновик"
        ReviewStep.COMBINED -> "В работе · версия ${from.revision} → черновик"
    }
    val close = { dialog = false }
    InstrumentDialog(
        close, { InstrumentKey(close, Modifier.testTag("expert_review_close")) { Text("Закрыть") } },
        modifier = Modifier.testTag("expert_review"), title = { Text("Что изменится") },
        text = {
            key(step, from, to, profiles, folders) {
                val result by produceState<PolicyChanges?>(null) {
                    value = withContext(Dispatchers.Default) { PolicyChanges.compare(from, to, profiles::get, folders::get) }
                }
                var query by rememberSaveable { mutableStateOf("") }
                var onlyImportant by rememberSaveable { mutableStateOf(false) }
                val all = result
                val matching = remember(all, onlyImportant, query) {
                    val term = query.trim()
                    all?.entries.orEmpty().filter {
                        (!onlyImportant || it.reviewProtection) && (term.isEmpty() || it.matches(term))
                    }
                }
                DialogList(Modifier.fillMaxWidth().testTag("expert_review_list"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (stages.size > 1) {
                        item {
                            InstrumentTabs(stages, step, { it.label }, { tab = it }, tag = { "review_" + it.name })
                        }
                    }
                    item {
                        Text(caption, color = LightGuide.accent, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                all == null -> "Сравниваем настройки…"
                                all.entries.isEmpty() -> "Правила и настройки совпадают. Состав библиотеки проверяется отдельно."
                                all.presentationOnly -> "Изменилось только оформление схемы. Условия и выходы совпадают."
                                step == ReviewStep.EDITED -> "Сохранение обновит схему. Работающий туннель изменится после применения."
                                else ->
                                    "После применения новые соединения пойдут по обновлённой схеме. Открытые могут сохранить прежний путь."
                            },
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    }
                    if (all != null && all.entries.isNotEmpty()) {
                        if (all.attention > 0) {
                            item {
                                InstrumentChoice(
                                    onlyImportant, { onlyImportant = !onlyImportant },
                                    label = { Text("Требуют внимания · ${all.attention}") },
                                    modifier = Modifier.testTag("review_attention")
                                )
                            }
                        }
                        if (all.entries.size >= 7) {
                            item {
                                InstrumentSearch(
                                    query, { query = it }, "Поиск по изменениям", Modifier.fillMaxWidth(),
                                    inputModifier = Modifier.testTag("expert_review_search")
                                )
                            }
                        }
                        if (matching.isEmpty()) {
                            item {
                                InstrumentAuxKey({
                                    query = ""
                                    onlyImportant = false
                                }) { Text("Совпадений нет · сбросить") }
                            }
                        }
                        itemsIndexed(matching) { index, entry ->
                            Column(
                                Modifier.fillMaxWidth().testTag("review_change_$index").semantics(mergeDescendants = true) {},
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PrintedDivider()
                                val title = if (entry.reviewProtection) "Проверь · " + entry.subject else entry.subject
                                Text(
                                    title, style = MaterialTheme.typography.titleSmall,
                                    color = if (entry.reviewProtection) LightGuide.hold else LightGuide.ink
                                )
                                entry.details.forEach { detail ->
                                    Text(
                                        detail, color = if (entry.presentationOnly) LightGuide.muted else LightGuide.ink,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}
