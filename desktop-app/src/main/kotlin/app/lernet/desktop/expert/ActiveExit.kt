package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.engine.policy.ExitPhase
import app.lernet.ui.controls.ExitHistoryButton
import app.lernet.ui.controls.InstrumentKey

@Composable
internal fun ExitFrame.ActiveExit() {
    if (selected != null && state.exits.none { it.id == selected }) SideEffect { selected = null }
    state.exits.firstOrNull { it.id == selected }?.let { exit ->
        RouteEditorModal(
            "Сведения о выходе",
            { selected = null },
            RouteCommit({ selected = null }, canSave = true, saveText = "Закрыть"),
            showCancel = false,
        ) {
            Text(exit.name, fontWeight = FontWeight.SemiBold, color = ExpertColors.text)
            ExpertTag(exitDisplayName(exit, state), exitDisplayColor(exit, state))
            ReadingRow("Цель", exit.targetDescription)
            ProfileBinding(exit)
            ExitHealth(exit)
            ExitHistory(exit)
            ReadingRow(
                "Сон",
                if (exit.coldStart) {
                    exit.idleRemainingMs?.let { "Через ${it / 1000} секунд тишины" }
                        ?: "Холодный старт включён"
                } else {
                    "Выход поддерживается активным"
                }
            )
            ExpertMessage("Почему такое состояние", exit.reason ?: "Ядро ещё не передало подробную причину.")
            ExitTransportQualification(exit, state)
            ColdStart(exit)
            val references = remember(state.draft, exit.channelId, exit.folderId, exit.profileId) {
                liveExitReferences(state.draft, exit)
            }
            DraftReferenceLinks(references, state) { owner ->
                selected = null
                onIntent(ExpertIntent.SelectScope(owner))
                navigation.openRoutes()
            }
            if (!interfaceBoundExit(exit, state)) {
                Text(
                    "Здоровье выхода определяется запросом через него. " +
                        "Доступный сервер с мёртвым каналом не считается рабочим выходом.",
                    color = ExpertColors.muted, fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun ExitFrame.ProfileBinding(exit: ExpertExit) {
    exit.profileId?.let { id ->
        val external = state.externalProfiles.firstOrNull { it.id == id }
        external?.let { profile ->
            InstrumentKey(onClick = {
                selected = null
                externalDetails = profile
            }) { Text("Настройки внешнего конфига") }
        }
        if (external == null) {
            state.profiles.firstOrNull { it.id == id && it.interfaceBinding != null }?.let { profile ->
                InstrumentKey(onClick = {
                    selected = null
                    importedInterfaceDetails = profile
                }) {
                    Text("Сохранённая привязка интерфейса")
                }
            }
        }
    }
}

@Composable
private fun ExitFrame.ExitHealth(exit: ExpertExit) {
    ReadingRow("Проверка", exit.lastCheck ?: "Подтверждённой проверки ещё нет")
    ReadingRow("Отклик через выход", exit.latencyMs?.let { "$it мс" } ?: "Нет замера")
    ReadingRow("Используется", "${exit.activeFlows} активных · ${exit.pendingFlows} в очереди")
    if (exit.drainingFlows > 0) ReadingRow("Из них по прежней схеме", exit.drainingFlows.toString())
    when {
        exit.canSleep -> InstrumentKey(
            { onIntent(ExpertIntent.SleepExit(exit.id)) },
            Modifier.testTag("exit_sleep"), enabled = !state.busy
        ) { Text("Усыпить") }
        exit.canWake -> InstrumentKey(
            { onIntent(ExpertIntent.WakeExit(exit.id)) },
            Modifier.testTag("exit_wake"), enabled = !state.busy
        ) {
            Text(if (exit.phase == ExitPhase.DEGRADED) "Восстановить выход" else "Разбудить")
        }
        exit.activeFlows > 0 || exit.pendingFlows > 0 -> Text(
            "Есть соединения или очередь. После их завершения выход можно усыпить.", color = ExpertColors.muted, fontSize = 12.sp
        )
    }
}

@Composable
private fun ExitFrame.ExitHistory(exit: ExpertExit) {
    val users = state.connections.filter { it.exitId == exit.id }
    ExitHistoryButton(
        users.size, state.connectionHistoryTruncated, state.historyChange,
        capture = { users.map { it.historyRow() } }
    ) { captured, close ->
        val row = users.firstOrNull { it.id == captured.id && it.identity == captured.identity }
            ?: captured.copy(active = captured.active.takeIf { it == false })
        fun inspect(historical: Boolean) {
            close()
            selected = null
            navigation.onSimulate?.invoke(row.copy(inspection = null), historical)
        }
        ExpertConnectionDetails(
            row, state, close,
            if (navigation.onSimulate == null) null else ({ inspect(false) }),
            if (navigation.onSimulate == null) null else ({ inspect(true) }), false
        )
    }
}

@Composable
private fun ExitFrame.ColdStart(exit: ExpertExit) {
    val channel = exit.channelId?.let { id -> state.draft.channels.firstOrNull { it.id == id } }
    val folder = exit.folderId?.let { id -> state.folders.firstOrNull { it.id == id } }
    val profile = exit.profileId?.let { id -> state.profiles.firstOrNull { it.id == id } }
    when {
        channel != null -> {
            val active = state.applied?.channels?.firstOrNull { it.id == channel.id }
            if (active != null && active != channel) {
                Text(
                    "Канал в черновике уже изменён. Здесь показан работающий выход.",
                    color = ExpertColors.amber, fontSize = 12.sp
                )
            }
            InstrumentKey(onClick = { editingChannel = channel }, enabled = !state.busy) {
                Text("Настроить холодный старт и сон канала")
            }
        }
        exit.channelId != null -> Text("Канала уже нет в черновике.", color = ExpertColors.muted)
        folder != null -> InstrumentKey(onClick = { editingFolder = folder.id }, enabled = !state.busy) {
            Text("Настроить холодный старт папки")
        }
        exit.folderId != null -> Text("Папки уже нет в библиотеке.", color = ExpertColors.muted)
        profile != null && !SubscriptionFolders.owned(profile.subscriptionUrl) ->
            InstrumentKey(onClick = { editingProfile = profile.id }, enabled = !state.busy) {
                Text("Настроить холодный старт конфига")
            }
        profile == null && exit.profileId != null -> Text("Конфига уже нет в библиотеке.", color = ExpertColors.muted)
    }
}

@Composable
private fun ReadingRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = ExpertColors.muted, fontSize = 12.sp)
        Text(value, color = ExpertColors.text, fontSize = 14.sp)
    }
}
