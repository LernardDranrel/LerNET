@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.text.ExpertWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.PolicyReviewKey

@Composable
internal fun ExpertDesktopFrame.ConfirmAction() {
    val action = confirmation ?: return
    val prompt = prompt(action) ?: return
    ExpertConfirm(
        prompt.title, prompt.body, prompt.button,
        {
            confirmation = null
            onIntent(action)
        },
        { confirmation = null },
    )
}

private class ExpertPrompt(val title: String, val body: String, val button: String)

private fun ExpertDesktopFrame.prompt(action: ExpertIntent): ExpertPrompt? =
    when (action) {
        ExpertIntent.Stop -> ExpertPrompt(
            "Остановить управление сетью?",
            "Туннель будет выключен. Правила внутри него перестанут действовать. " +
                if (state.protection.systemGuardEnforced) {
                    "Системная защита останется включённой и заблокирует Интернет. " +
                        "Чтобы вернуть обычную сеть, отдельно отключи защиту."
                } else {
                    "Защита вне туннеля не подтверждена: после остановки трафик может идти напрямую. " +
                        "Системные ограничения, если они остались, снимаются отдельно."
                },
            "Остановить",
        )
        ExpertIntent.DiscardDraft -> ExpertPrompt(
            "Отменить изменения?", "Черновик будет заменён последней сохранённой схемой. Работающая сеть не изменится.",
            "Отменить изменения",
        )
        ExpertIntent.ApplySaved -> ExpertPrompt(
            "Применить шаблон?",
            "«${state.templateChoices.firstOrNull { it.id == state.selectedTemplateId }?.name.orEmpty()}»\n\n" +
                "Когда ядро подтвердит переключение, новые соединения пойдут по сохранённым правилам этого шаблона.",
            "Применить",
        )
        ExpertIntent.RestoreAppliedToDraft -> ExpertPrompt(
            "Заменить черновик шаблона?",
            "В редакторе шаблона «${state.templateChoices.firstOrNull { it.id == state.selectedTemplateId }?.name.orEmpty()}» " +
                "вместо текущего черновика откроется копия действующей схемы. Для записи в шаблон потребуется «Сохранить».",
            "Заменить черновик",
        )
        ExpertIntent.EnableSystemGuard -> ExpertPrompt(
            "Защитить всё устройство?",
            "Windows сразу заблокирует обычный выход в сеть на всём компьютере, даже после закрытия LerNET. " +
                "Пока работает Эксперт, прямой выход будет доступен по правилам схемы.\n\n" +
                "Могут перестать работать другой VPN, корпоративная сеть и локальные соединения программ с localhost. " +
                "Изменение затронет и другие версии LerNET.\n\n" +
                "Чтобы вернуть обычный доступ, открой «Инструменты → Защита и DNS» и отключи системную защиту.",
            "Включить защиту",
        )
        ExpertIntent.DisableSystemGuard, ExpertIntent.RecoverSystemGuard -> ExpertPrompt(
            if (state.expertInUse) "Остановить Эксперт и снять защиту?" else "Вернуть обычный доступ?",
            (if (state.expertInUse) "Эксперт остановится. Текущие соединения через его туннель прервутся.\n\n" else "") +
                "LerNET снимет свои системные фильтры Windows со всего компьютера. Приложения смогут выходить в сеть напрямую. " +
                "Изменение затронет и другие версии LerNET. Сохранённые схемы останутся в библиотеке.",
            if (state.expertInUse) "Остановить и снять защиту" else "Снять защиту",
        )
        ExpertIntent.ClearConnectionHistory -> ExpertPrompt(
            "Очистить завершённую историю?",
            ExpertWords.CLEAR_HISTORY_NOTICE,
            "Очистить",
        )
        is ExpertIntent.EditPolicy, is ExpertIntent.UpdateLayout, is ExpertIntent.SelectScope,
        ExpertIntent.SaveDraft, ExpertIntent.Start,
        ExpertIntent.Refresh, ExpertIntent.OpenNetworkObservation,
        ExpertIntent.Import, ExpertIntent.Export, ExpertIntent.InspectSystemGuard,
        ExpertIntent.RefreshInterfaces, is ExpertIntent.SaveExternalExit,
        is ExpertIntent.WakeExit, is ExpertIntent.SleepExit -> null
    }

private val ExpertUiState.canSwitchLive: Boolean
    get() = capabilities.atomicRules && capabilities.preservesTun && capabilities.independentExits

@Composable
internal fun DraftActions(
    state: ExpertUiState,
    validation: List<String>,
    onIntent: (ExpertIntent) -> Unit,
    confirm: (ExpertIntent) -> Unit,
) {
    var allErrors by remember { mutableStateOf(false) }
    Surface(color = ExpertColors.panel, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, ExpertColors.border)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (validation.isNotEmpty()) {
                ExpertMessage(
                    "Исправь схему перед сохранением", validation.first(), error = true, bodyMaxLines = 2,
                )
            }
            if (validation.isNotEmpty()) {
                InstrumentAuxKey(
                    modifier = Modifier.testTag("expert_draft_errors"),
                    onClick = { allErrors = true }
                ) { Text("Показать замечания · ${validation.size}") }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                DraftStatus(state)
                if (state.hasDraftChanges) {
                    InstrumentCommand(onClick = { onIntent(ExpertIntent.SaveDraft) }, enabled = validation.isEmpty() && !state.busy) {
                        Text("Сохранить · Ctrl+S")
                    }
                    InstrumentKey(
                        modifier = Modifier.testTag("expert_draft_cancel"),
                        onClick = { confirm(ExpertIntent.DiscardDraft) },
                        enabled = !state.busy
                    ) { Text("Отменить изменения") }
                } else if (state.phase == ExpertPhase.RUNNING) {
                    InstrumentCommand(
                        onClick = { confirm(ExpertIntent.ApplySaved) },
                        modifier = Modifier.testTag("expert_apply_saved"),
                        enabled = !state.busy &&
                            state.templateChoices.any { it.id == state.selectedTemplateId } &&
                            state.canSwitchLive,
                    ) { Text("Применить сейчас") }
                }
            }
            if (!state.hasDraftChanges && state.phase == ExpertPhase.RUNNING && !state.canSwitchLive) {
                Text("На ходу эту схему не сменить. Выключи и включи — применится.", color = ExpertColors.amber, fontSize = 12.sp)
            }
        }
    }
    if (allErrors) {
        RouteEditorModal(
            "Проверка схемы",
            { allErrors = false },
            RouteCommit({ allErrors = false }, canSave = true, saveText = "Закрыть"),
            showCancel = false,
        ) {
            validation.forEachIndexed { index, error ->
                ExpertMessage("Замечание ${index + 1}", error, error = true)
            }
        }
    }
}

@Composable
private fun DraftStatus(state: ExpertUiState) {
    val liveTemplate = state.templateChoices.find { it.id == state.appliedTemplateId }
    val status = if (liveTemplate == null && state.applied != null && state.hasUnappliedChanges) {
        "В сети — предыдущая схема"
    } else if (liveTemplate != null && liveTemplate.id != state.selectedTemplateId) {
        "В сети — ${liveTemplate.name}"
    } else {
        ExpertPult.schemaLine(
            state.pultStatus, unsavedDraft = state.hasDraftChanges,
            unapplied = state.appliedRevision != null && state.hasUnappliedChanges,
            applied = state.appliedRevision != null,
        )
    }
    Text(status, color = ExpertColors.text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
    PolicyReviewKey(
        state.applied, state.saved, state.draft,
        profiles = remember(state.profiles) { state.profiles.associate { it.id to it.name } },
        folders = remember(state.folders) { state.folders.associate { it.id to it.name } }
    )
}
