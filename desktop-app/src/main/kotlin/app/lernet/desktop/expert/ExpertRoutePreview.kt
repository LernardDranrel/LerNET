package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import app.lernet.engine.text.PathCheckWords
import app.lernet.routing.policy.PolicyStage
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.PathComparisonKey
import app.lernet.ui.controls.RecordedFlow
import app.lernet.ui.controls.RecordedFlowPicker
import app.lernet.ui.controls.RecordedRouteNote
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.recordedEndpoint
import app.lernet.ui.controls.title

private const val MISSING_SNAPSHOT_HINT =
    "Снимок схемы этого соединения не сохранён. " +
        "Его прежний путь нельзя подсветить, но можно выполнить расчёт по текущей схеме."

@Composable
internal fun ExpertRoutePreview(
    state: ExpertUiState,
    modifier: Modifier,
    onIntent: (ExpertIntent) -> Unit,
    openRoutes: () -> Unit,
    recordedFlow: ExpertConnection? = null,
    showRecordedPath: Boolean = false,
    requestToken: Long = 0,
) {
    val form = previewForm(state, onIntent, openRoutes)
    form.SyncHistory(recordedFlow, requestToken, showRecordedPath)
    if (form.cleared) return
    val run = form.rememberRun()
    run.Calculate()
    form.PickConnection()
    ExpertScrollableColumn(modifier) {
        ExpertPanel("") {
            form.Source()
            run.History()
            run.Versions()
            run.ExampleEditor()
            run.Validation()
        }
        run.Result()
        run.Diagram()
    }
}

@Composable
private fun PreviewForm.PickConnection() {
    if (historyOpen) {
        RecordedFlowPicker(
            "Соединение из истории",
            capture = { state.connections.map { it.historyRow(history) } },
            partial = state.connectionHistoryTruncated, dismiss = { historyOpen = false },
        ) { choice ->
            load(choice)
            historyOpen = false
        }
    }
}

@Composable
private fun PreviewForm.Source() {
    if (state.connections.isNotEmpty()) {
        if (!editable) Text(PathCheckWords.HINT, color = ExpertColors.muted, fontSize = 13.sp)
        InstrumentKey(
            { historyOpen = true },
            Modifier.fillMaxWidth().testTag("simulation_history")
        ) {
            Text(
                history?.let {
                    "${it.application} → " +
                        recordedEndpoint(it.destination, it.destinationPort)
                }
                    ?: PathCheckWords.CHOOSE
            )
        }
    }
    InstrumentActions(
        buildList {
            if (canCreate) {
                add(InstrumentAction(PathCheckWords.CREATE, ::create, enabled = true, tag = "simulation_create"))
            }
            if (hasInput) {
                add(
                    InstrumentAction(
                        if (editorOpen) PathCheckWords.HIDE_EDITOR else PathCheckWords.EDIT,
                        ::toggleEditor, tag = "simulation_edit",
                    )
                )
            }
        }
    )
    if (history != null || editable) {
        ExpertTag(
            if (history == null) {
                PathCheckWords.TAG_NEW
            } else if (editable) {
                PathCheckWords.TAG_MODIFIED
            } else {
                PathCheckWords.TAG_HISTORY
            }
        )
    }
}

@Composable
private fun PreviewRun.History() {
    with(form) {
        history?.let { flow ->
            Text("${flow.application} → ${flow.destination} · ${flow.protocol}", color = ExpertColors.text)
            if (version == PreviewVersion.RECORDED && policy != null) {
                RecordedRouteNote(policy.revision, policy != state.applied, editable)
            }
            Text("Наблюдалось: ${flow.decision}", color = ExpertColors.muted, fontSize = 12.sp)
            InstrumentAuxKey(onClick = {
                showRecorded = version != PreviewVersion.RECORDED || !showRecorded
                version = PreviewVersion.RECORDED
                editorOpen = false
                calculated = false
            }) {
                Text(
                    if (version == PreviewVersion.RECORDED &&
                        showRecorded
                    ) {
                        "Скрыть путь"
                    } else {
                        PathCheckWords.RECORDED + " · показать путь"
                    }
                )
            }
        }
        if (history == null && !editable) {
            Text(
                if (state.connections.isEmpty()) {
                    PathCheckWords.HISTORY_FIRST
                } else {
                    "Выбери соединение выше. Его исходные данные останутся неизменными."
                },
                color = ExpertColors.muted
            )
        }
    }
}

@Composable
private fun PreviewRun.Versions() {
    with(form) {
        if (history != null || editable) {
            if (versions.stages.size > 1) {
                InstrumentTabs(
                    versions.stages,
                    stage,
                    title = { it.title() },
                    onSelect = { selected ->
                        version = when (selected) {
                            PolicyStage.RUNNING -> PreviewVersion.APPLIED
                            PolicyStage.SAVED -> PreviewVersion.SAVED
                            PolicyStage.DRAFT -> PreviewVersion.DRAFT
                        }
                        showRecorded = false
                        calculated = true
                    },
                    options = TabOptions(tag = { "simulation_" + it.name }, reactivateSelected = true),
                )
            } else if (version == PreviewVersion.RECORDED) {
                InstrumentAuxKey({
                    version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
                    showRecorded = false
                    calculated = true
                }) { Text("Рассчитать по текущей схеме") }
            }
        }
        Availability()
    }
}

@Composable
private fun PreviewRun.Validation() {
    with(form) {
        if (invalidNetwork) ExpertMessage("Проверь сеть примера", "Уточни тип подключения, имя сети или слот SIM.", error = true)
        if (invalidPort || invalidSourcePort || invalidAddress) {
            ExpertMessage(
                "Проверь параметры примера",
                PathCheckWords.INVALID_EXAMPLE +
                    " Укажи одно имя сайта, IP без маски и порты от 1 до 65535. Пустое поле оставляет признак неизвестным.",
                error = true
            )
        }
        if (history != null || editable) {
            PathComparisonKey(
                versions, input,
                { target, policyAtStage -> ExpertPolicyEditing.targetName(target, state, policyAtStage) },
                enabled = valid
            )
        }
        if (history != null || editable) {
            InstrumentCommand(
                onClick = {
                    if (version == PreviewVersion.RECORDED) {
                        version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
                    }
                    if (calculationFailed) retry++
                    showRecorded = false
                    calculated = true
                }, modifier = Modifier.testTag("simulation_run"),
                enabled = valid
            ) { Text(PathCheckWords.RUN) }
        }
    }
}

internal fun ExpertConnection.historyRow(current: ExpertConnection? = null) =
    RecordedFlow(
        copy(inspection = null), id, application,
        recordedEndpoint(destination, destinationPort),
        network ?: protocol, startedAtMs, active,
        current?.let { it.id == id && it.identity == identity } == true,
        listOfNotNull(
            domain, destinationIp, sourceIp, sourcePort?.toString(), processName,
            processPath, sniffedProtocol, decision
        )
    )

@Composable
private fun PreviewRun.Availability() {
    with(form) {
        if (showRecorded && policy != null && unresolvedRecordedNodes.isNotEmpty()) {
            ExpertMessage(
                "Узлы записанного пути недоступны",
                "Узлов записи нет в доступной схеме. Подсветка не подтверждена; можно выполнить новый расчёт.", warning = true
            )
        }
        if (history != null && version == PreviewVersion.RECORDED && policy == null) {
            ExpertMessage(
                "Записанная схема недоступна",
                MISSING_SNAPSHOT_HINT,
                warning = true
            )
        }
    }
}
