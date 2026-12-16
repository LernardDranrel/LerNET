package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.RunMode
import app.lernet.engine.text.SettingsWords
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.HealthEndpointEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.RecoveryNumber
import app.lernet.ui.controls.SpringCommand
import app.lernet.ui.controls.TabLayout
import app.lernet.ui.controls.TabOptions

private const val RETRY_TIMING_HINT =
    "Первое подключение входит в счёт. После серии LerNET проверяет связь реже. " +
        "При подтверждённом сбое рабочий резерв может включиться раньше."

/** The saved probe address and the active session can differ until the next start. */
@Composable
internal fun JournalSettings(saved: StoredState, controller: DesktopController) {
    var journalMb by remember(saved.journalMaxMb) { mutableStateOf(saved.journalMaxMb.toString()) }
    var confirmJournal by remember { mutableStateOf<Int?>(null) }
    val journalValid = journalMb.toIntOrNull()?.let { it in 1..500 } == true
    Column(Modifier.fillMaxWidth().testTag("settings_experts"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel {
            SettingHeading("", SettingsWords.JOURNAL, SettingsWords.JOURNAL_HELP)
            val incomplete by controller.tunnel.journalIncomplete.collectAsState()
            if (incomplete) {
                Text(
                    "Часть журнала не удалось записать. Проверьте свободное место и доступ к папке LerNET.",
                    color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
                )
            }
            InstrumentNumberField(
                SettingsWords.JOURNAL_LIMIT,
                journalMb,
                { journalMb = it },
                NumberFormatSpec(
                    1..500,
                    initial = saved.journalMaxMb,
                    unit = SettingsWords.MEGABYTES,
                ),
            )
            // Reducing the limit can delete earlier records. Keep application explicit.
            InstrumentKey(
                onClick = { confirmJournal = journalMb.toInt() },
                modifier = Modifier.fillMaxWidth(),
                enabled = journalValid && journalMb.toIntOrNull() != saved.journalMaxMb
            ) { Text(SettingsWords.APPLY) }
            Text(SettingsWords.LOG_LEVEL, fontWeight = FontWeight.SemiBold)
            // Same three levels and words as on Android (audit-fixes); «Предупреждения» by default on both.
            SegmentedChoice(
                listOf("warn" to SettingsWords.LOG_WARN, "info" to SettingsWords.LOG_INFO, "debug" to SettingsWords.LOG_DEBUG),
                saved.logLevel
            ) {
                controller.settings.setLogLevel(it)
            }
            Text(
                if (saved.logLevel == "error") {
                    "Сейчас записываются только ошибки (настройка из прошлой версии). Выберите уровень, чтобы сменить."
                } else {
                    SettingsWords.logHelp(saved.logLevel)
                },
                color = muted, fontSize = 12.sp
            )
            Text(SettingsWords.LOG_REDACT, color = muted, fontSize = 12.sp)
        }
    }
    confirmJournal?.let { mb ->
        InstrumentDialog(
            onDismissRequest = { confirmJournal = null },
            title = { Text(SettingsWords.JOURNAL_CONFIRM_TITLE) },
            scroll = rememberScrollState(), text = { Text(SettingsWords.journalConfirm(mb)) },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    controller.settings.setJournalMaxMb(mb)
                    confirmJournal = null
                }) { Text(SettingsWords.APPLY) }
            },
            dismissButton = { InstrumentAuxKey(onClick = { confirmJournal = null }) { Text("Отмена") } }
        )
    }
}

@Composable
internal fun RecoverySettings(saved: StoredState, controller: DesktopController) {
    Column(Modifier.fillMaxWidth().testTag("settings_experts"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel {
            HealthEndpointEditor(saved.healthUrl, controller.liveSession.runningHealthUrl()) {
                controller.settings.setHealthUrl(it)
            }
        }
        Panel {
            Text("Восстановление соединения", style = MaterialTheme.typography.titleMedium)
            RecoveryNumber(
                "Попыток в короткой серии", saved.quickAttempts, 1..20,
                RETRY_TIMING_HINT
            ) {
                controller.settings.setQuickAttempts(it)
            }
            RecoveryNumber(
                "Предел паузы между попытками, с", saved.backoffCapSeconds, 5..120,
                "Ограничивает паузу в короткой серии. При потере сети или ограничении частоты запросов ожидание может быть дольше."
            ) {
                controller.settings.setBackoffCap(it)
            }
        }
    }
}

/** v2: the VPN/proxy choice moved off the home screen; full VPN stays the default. Words as on the phone. */
@Composable
internal fun SettingsRunMode(
    saved: StoredState,
    controller: DesktopController,
    onRequestElevation: () -> Unit,
    localProxy: LocalProxyAccess?,
    locked: Boolean
) {
    val selected = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
    val override = selected?.modeOverride
    val needsRights = DesktopStartup.needsElevation(saved, WindowsElevation.isElevated)
    var elevation by remember(saved, locked) { mutableStateOf(false) }
    Text(SettingsWords.MODE, fontWeight = FontWeight.SemiBold)
    SegmentedChoice(
        listOf(RunMode.FULL_VPN.name to SettingsWords.MODE_VPN, RunMode.PROXY.name to SettingsWords.MODE_PROXY),
        saved.mode, enabled = !locked,
    ) { value -> controller.modes.switchMode(null, RunMode.valueOf(value)) }
    Text(SettingsWords.MODE_NOTE + " " + SettingsWords.MODE_NEXT, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
    if (locked) Text("Дождитесь завершения переключения.", color = blue, fontSize = 12.sp)
    if (selected != null && override != null) {
        Text(
            "Кассета «${selected.name}» использует свой режим · " +
                if (override == RunMode.PROXY.name) "прокси" else "полный VPN",
            color = muted, fontSize = 12.sp
        )
        if (!SubscriptionFolders.owned(selected.subscriptionUrl)) {
            InstrumentAuxKey(
                onClick = { controller.modes.clearModeOverride(selected) },
                modifier = Modifier.testTag("mode_follow_global"), enabled = !locked
            ) { Text("Как для всех") }
        }
    }
    if (needsRights) {
        Text(
            "Для полного VPN нужны права администратора. Без них доступен только локальный прокси.",
            color = LightGuide.warning, fontSize = 12.sp, lineHeight = 18.sp
        )
        InstrumentAuxKey({ elevation = true }, Modifier.testTag("mode_request_admin"), enabled = !locked) {
            Text("Запросить права")
        }
        if (elevation) {
            val dismiss = { elevation = false }
            InstrumentDialog(
                onDismissRequest = dismiss, layout = DialogLayout(modifier = Modifier.testTag("mode_admin_dialog")),
                title = { Text("Перезапустить LerNET?") },
                scroll = rememberScrollState(), text = {
                    Text(
                        "Windows запросит права администратора. При согласии LerNET закроет текущий сеанс и откроется заново. " +
                            "Подключить VPN можно будет с пульта. Если отказаться, текущий сеанс продолжится.",
                        Modifier.fillMaxWidth()
                    )
                }, confirmButton = {
                    SpringCommand("Отмена", "Запросить", !locked, dismiss) {
                        if (elevation && controller.state.value.saved == saved) {
                            elevation = false
                            if (override != null || controller.modes.prepareVpnElevation(null)) onRequestElevation()
                        }
                    }
                }
            )
        }
    }
    if (localProxy != null || controller.modes.effectiveMode(selected) == RunMode.PROXY) {
        if (localProxy != null) {
            LocalProxyCard(localProxy)
        } else {
            Text(SettingsWords.PROXY_NOT_RUNNING, color = muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SegmentedChoice(
    choices: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean = true,
    onSelect: (String) -> Unit
) {
    val keys = choices.map { it.first }
    if (selected in keys) {
        InstrumentTabs(
            keys,
            selected,
            { id -> choices.first { it.first == id }.second },
            onSelect,
            options = TabOptions(enabled = { enabled }),
            layout = TabLayout(minKeyHeight = 42.dp),
        )
    }
}

@Composable
internal fun SettingHeading(@Suppress("UNUSED_PARAMETER") tag: String, title: String, description: String) {
    // S6: one heading style for every group; the old coloured plaques are gone.
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        if (description.isNotBlank()) Text(description, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
    }
}
