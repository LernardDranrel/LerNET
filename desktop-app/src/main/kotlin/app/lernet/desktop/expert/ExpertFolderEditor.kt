package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.lernet.config.model.FolderRemoval
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.normalized
import app.lernet.ui.controls.ExitTimingEditor
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.rememberExitTiming
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private class FolderFields(
    val policy: MutableState<FolderPolicy>,
    val folderName: MutableState<String>,
    val confirmDelete: MutableState<FolderRemoval?>,
    val removalError: MutableState<String?>,
    val removing: MutableState<Boolean>,
)

@Composable
internal fun ExpertSubscriptionUpdate(
    folderId: String,
    enabled: Boolean,
    onRefreshing: (Boolean) -> Unit = {},
    update: suspend () -> String,
) {
    var busy by remember(folderId) { mutableStateOf(false) }
    var result by remember(folderId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    InstrumentKey(onClick = {
        if (enabled && !busy) {
            busy = true
            onRefreshing(true)
            result = null
            scope.launch {
                try {
                    result = update()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    result = "Не удалось обновить список. Повторите попытку."
                } finally {
                    busy = false
                    onRefreshing(false)
                }
            }
        }
    }, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().testTag("expert_subscription_refresh_$folderId")) {
        Text(if (busy) "Обновляем список…" else "Обновить список")
    }
    result?.let { Text(it, color = ExpertColors.text, fontSize = 13.sp) }
}

@Composable
internal fun ExpertFolderEditor(
    folderId: String,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    pending: Boolean = false,
    commands: SubscriptionCommands = SubscriptionCommands(),
    onSave: (FolderPolicy) -> Unit,
) {
    val initial = remember(folderId) { state.draft.folderPolicies.firstOrNull { it.folderId == folderId } ?: FolderPolicy(folderId) }
    val folder = state.folders.firstOrNull { it.id == folderId }
    val fields = FolderFields(
        policy = remember(folderId) { mutableStateOf(initial) },
        folderName = remember(folderId, folder?.name) { mutableStateOf(folder?.name.orEmpty()) },
        confirmDelete = remember(folderId, folder, state.profiles) { mutableStateOf<FolderRemoval?>(null) },
        removalError = remember(folderId) { mutableStateOf<String?>(null) },
        removing = remember(folderId) { mutableStateOf(false) },
    )
    val form = FolderForm(folderId, state, pending, initial, fields, commands)
    form.Editor(onDismiss, onSave)
}

private class FolderForm(
    val folderId: String,
    val state: ExpertUiState,
    val pending: Boolean,
    val initial: FolderPolicy,
    fields: FolderFields,
    commands: SubscriptionCommands,
) {
    val onRename = commands.onRename
    val onRefresh = commands.onRefresh
    val onDelete = commands.onDelete
    var policy by fields.policy
    var folderName by fields.folderName
    var confirmDelete by fields.confirmDelete
    var removalError by fields.removalError
    var removing by fields.removing
    val folder = state.folders.firstOrNull { it.id == folderId }
    val subscription = SubscriptionFolders.owned(folder?.subscriptionUrl)
    val members = run {
        val profiles = state.profiles.associateBy { it.id }
        folder?.members?.mapNotNull(profiles::get) ?: state.profiles.filter { it.folderId == folderId }
    }
    val namePending = subscription && onRename != null && folderName != folder?.name.orEmpty()
    val missingPreferred = policy.preferredProfileId != null && members.none { it.id == policy.preferredProfileId }
    val editable = !pending && !removing && !state.busy
}

@Composable
private fun FolderForm.Editor(onDismiss: () -> Unit, onSave: (FolderPolicy) -> Unit) {
    val timing = rememberExitTiming(policy.lifecycle, folderId)
    RouteEditorModal(
        "Политика папки",
        onDismiss,
        RouteCommit(
            { timing.value()?.let { onSave(policy.copy(lifecycle = it)) } },
            canSave = editable && timing.value() != null && !namePending && !missingPreferred && folder != null,
            modified = policy != initial || timing.modified || namePending,
            pending = pending || removing,
        ),
    ) {
        EditorPersistenceNotice(state, pending)
        if (folder == null) ExpertMessage("Папка недоступна", "Библиотека изменилась. Выберите папку заново.", warning = true)
        Subscription()
        Strategy()
        HorizontalDivider(color = ExpertColors.border)
        Text("Холодный старт и сон папки", color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
        ExitTimingEditor(timing, enabled = editable)
        Text(
            "Эти настройки действуют для выхода папки. Если ветка использует отдельный канал, его настройки имеют приоритет.",
            color = ExpertColors.muted, fontSize = 12.sp
        )
    }
    Delete(onDismiss)
}

@Composable
private fun FolderForm.Subscription() {
    if (subscription && folder != null) {
        if (onRename != null) {
            InstrumentField(
                folderName,
                { folderName = it },
                Modifier.fillMaxWidth().testTag("expert_subscription_name"),
                input = FieldInput(enabled = editable, singleLine = true),
                content = FieldContent(label = { Text("Название папки") }),
            )
            val trimmed = folderName.trim()
            if (trimmed.isNotEmpty() && trimmed.none(Char::isISOControl) && trimmed != folder.name) {
                val rename = onRename
                InstrumentAuxKey(onClick = { rename(trimmed) }, enabled = editable) { Text("Переименовать") }
            }
            if (namePending) InstrumentAuxKey({ folderName = folder.name }, enabled = editable) { Text("Вернуть имя") }
        }
        if (onRefresh != null) ExpertSubscriptionUpdate(folderId, editable, update = onRefresh)
        if (onDelete != null) {
            InstrumentAuxKey(onClick = {
                removalError = null
                confirmDelete = FolderRemoval(
                    folder.id, folder.name, members.map { it.id }, folder.subscriptionUrl
                )
            }, enabled = editable, modifier = Modifier.testTag("expert_subscription_delete")) {
                Text(if (removing) "Удаляем подписку…" else "Удалить подписку", color = ExpertColors.red)
            }
            removalError?.let { Text(it, color = ExpertColors.red) }
        }
        Text(
            "Конфиги в этой папке приходят из подписки. Их нельзя менять или выносить. Можно скопировать себе.",
            color = ExpertColors.muted, fontSize = 13.sp,
        )
    }
}

@Composable
private fun FolderForm.Strategy() {
    ExpertSelect(
        "Как выбирать конфиг",
        listOf(
            FolderSelection.PREFERRED to "Предпочтительный",
            FolderSelection.STABLE to "Самый стабильный",
            FolderSelection.LATENCY_AT_SELECTION to "Задержка при выборе",
        ),
        policy.selection.normalized(), enabled = editable, tag = "expert_folder_strategy",
    ) { policy = policy.copy(selection = it) }
    ExpertMessage(folderStrategyTitle(policy.selection), folderStrategyText(policy.selection))
    ExpertSelect(
        "Предпочтительный конфиг",
        listOf(null to "Первый доступный") + members.map {
            it.id to it.name
        },
        policy.preferredProfileId, enabled = editable, tag = "expert_folder_preferred_pick",
    ) {
        policy = policy.copy(preferredProfileId = it)
    }
    if (missingPreferred) {
        ExpertMessage(
            "Конфига больше нет в папке",
            "Выберите другой конфиг или «Первый доступный».", warning = true
        )
    }
    ExpertToggle(
        "Автоматическая смена",
        "Когда активный выход перестаёт передавать данные, выбирается доступный сосед. " +
            "Без этой опции повторяется текущий конфиг.",
        policy.autoSwap, enabled = editable,
    ) { policy = policy.copy(autoSwap = it) }
    ExpertMessage(
        "Измеряем весь путь",
        "Ответ TCP/TLS сервера ещё не доказывает, что туннель работает. Для выбора используется свежая проверка через выход."
    )
    if (members.isEmpty()) {
        ExpertMessage(
            "Папка пуста",
            "Пока сюда не добавлен конфиг, трафик будет использовать заданное правило отказа.", warning = true
        )
    }
    Text(
        "Здоровый текущий выход сохраняется. Добавление конфига не должно вызывать лишнее переключение действующих соединений.",
        color = ExpertColors.muted, fontSize = 13.sp
    )
}

@Composable
private fun FolderForm.Delete(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val target = confirmDelete
    if (target != null && onDelete != null) {
        RemoveLibraryFolder(target, { confirmDelete = null }) {
            confirmDelete = null
            if (!removing) {
                removing = true
                scope.launch {
                    try {
                        removalError = onDelete(target)
                        if (removalError == null) onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        removalError = "Не удалось удалить подписку."
                    } finally {
                        removing = false
                    }
                }
            }
        }
    }
}

internal fun folderStrategyTitle(selection: FolderSelection): String = when (selection.normalized()) {
    FolderSelection.PREFERRED -> "Предпочтительный"
    FolderSelection.LATENCY_AT_SELECTION -> "Задержка при выборе"
    FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY -> "Самый стабильный"
}

internal fun folderStrategyText(selection: FolderSelection): String = when (selection.normalized()) {
    FolderSelection.PREFERRED -> "Работает выбранный конфиг. Соседи — только если он перестал отвечать."
    FolderSelection.LATENCY_AT_SELECTION -> "Среди проверенных выходов выбирается самый быстрый. Работающий выход сохраняется до сбоя."
    FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY ->
        "Рабочий выход не меняется. После сбоя берётся тот, у кого меньше всего сбоев за последние 30 минут."
}
