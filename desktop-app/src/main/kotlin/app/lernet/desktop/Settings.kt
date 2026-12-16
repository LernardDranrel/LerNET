package app.lernet.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.model.DnsPolicy
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.text.SettingsWords
import app.lernet.ui.controls.AppearanceControls
import app.lernet.ui.controls.ApplicationStrip
import app.lernet.ui.controls.EngineDefaultActions
import app.lernet.ui.controls.EngineDefaultsPanel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.ProxyCredentialsEditor
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SettingEffects
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsDirectory
import app.lernet.ui.controls.SettingsIndex
import app.lernet.ui.controls.SettingsPlatform
import app.lernet.ui.controls.SettingsTrail
import app.lernet.ui.controls.ToggleLayout
import app.lernet.ui.controls.rememberSettingsTrail

@Composable
internal fun Settings(
    saved: StoredState,
    controller: DesktopController,
    actions: DesktopSettingActions,
    localProxy: LocalProxyAccess? = null,
    locked: Boolean = false,
) {
    val session by controller.state.collectAsState()
    val trail = rememberSettingsTrail()
    val query = rememberSaveable { mutableStateOf("") }
    val screen = SettingScreen(saved, controller, actions, localProxy, locked, session, trail, query)
    screen.Page(trail.panel)
}

private class SettingScreen(
    val saved: StoredState,
    val controller: DesktopController,
    val actions: DesktopSettingActions,
    val localProxy: LocalProxyAccess?,
    val locked: Boolean,
    val session: DesktopUiState,
    val trail: SettingsTrail,
    query: MutableState<String>,
) {
    val startup = session.startup?.takeIf { it.requested == saved.autostart }
    var search by query
}

@Composable
private fun SettingScreen.Page(current: SettingPanel?) {
    LaunchedEffect(current) { actions.onContext(current) }
    key(current) {
        val scroll = rememberScrollState(trail.offset)
        val open: (SettingPanel) -> Unit = { panel ->
            if (panel == SettingPanel.APPS && actions.onOpenApps != null) actions.onOpenApps() else trail.open(panel, scroll.value)
        }
        Column(
            Modifier.fillMaxWidth().onKeyEvent { event ->
                when {
                    event.key != Key.Escape || event.type != KeyEventType.KeyDown -> false
                    current != null -> {
                        trail.back()
                        true
                    }
                    search.isNotEmpty() -> {
                        search = ""
                        true
                    }
                    else -> false
                }
            },
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (current != null) Back(current)
            if (current == SettingPanel.APPS) {
                ProgramsThroughVpn(saved.bypassApps, saved.mode == "PROXY", controller.settings::setBypassApps, Modifier.weight(1f)) {
                    ApplicationStrip(current, saved.settingEffects(localProxy), open)
                }
                return@Column
            }
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (current == null) Directory(open) else Section(current, open)
            }
        }
    }
}

@Composable
private fun SettingScreen.Back(current: SettingPanel) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val compact = maxWidth < 430.dp * scale
        val focus = remember { FocusRequester() }
        val input = LocalInputModeManager.current
        LaunchedEffect(current) {
            if (input.inputMode == InputMode.Keyboard) focus.requestFocus()
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            InstrumentAuxKey({ trail.back() }, Modifier.testTag("settings_back").focusRequester(focus)) {
                Text(if (compact || trail.previous != null) "‹ Назад" else "‹ Настройки")
            }
            if (compact) {
                Text(
                    current.title, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium, color = LightGuide.ink
                )
            } else {
                InstrumentHeading(current.title, Modifier.weight(1f), parent = trail.previous?.title)
            }
        }
    }
}

@Composable
private fun SettingScreen.Directory(open: (SettingPanel) -> Unit) {
    InstrumentHeading("Настройки")
    SettingsDirectory(
        { summary(it) },
        open,
        SettingsIndex(
            SettingsPlatform.WINDOWS,
            query = search,
            returnTo = trail.returnTo,
        ),
        { search = it },
    )
}

private fun SettingScreen.summary(panel: SettingPanel): String =
    when (panel) {
        SettingPanel.RUNTIME -> if (saved.mode == "PROXY") "Прокси" else "VPN"
        SettingPanel.DEFAULTS -> saved.directDnsServer
        SettingPanel.APPS -> if (saved.bypassApps.isEmpty()) SettingsWords.APPS_ALL else SettingsWords.appsSome(saved.bypassApps.size)
        SettingPanel.LOGGING -> saved.journalMaxMb.toString() + " МБ"
        SettingPanel.PROXY -> if (saved.proxyUsername.isBlank()) "Случайный" else "Свой вход"
        SettingPanel.PROTECTION -> protectionStatus()
        SettingPanel.RECOVERY -> saved.quickAttempts.toString() + " попыт."
        SettingPanel.INTEGRATION -> startupLabel()
        SettingPanel.APPEARANCE -> "${saved.interfaceScale} %"
        SettingPanel.UPDATES -> APP_VERSION
    }

private fun SettingScreen.protectionStatus() = listOf(saved.crashGuard, saved.strictRoute).count { it }.toString() + " из 2"

private fun SettingScreen.startupLabel() = startup?.label ?: if (saved.autostart) "Автостарт" else "Вручную"

@Composable
private fun SettingScreen.Section(current: SettingPanel, open: (SettingPanel) -> Unit) {
    when (current) {
        SettingPanel.RUNTIME -> Panel(Modifier.testTag("settings_run_mode")) {
            SettingsRunMode(saved, controller, actions.onRequestElevation, localProxy, locked)
        }
        SettingPanel.PROXY -> Panel {
            if (localProxy != null) LocalProxyCard(localProxy)
            ProxyPasswordSettings(saved, controller)
        }
        SettingPanel.PROTECTION -> Protection()
        SettingPanel.DEFAULTS -> EngineDefaultsPanel(
            saved.engineDefaults(),
            DnsPolicy.fromStorage(saved.defaultDnsPolicy),
            actions = EngineDefaultActions(
                onDnsPolicy = controller.settings::setDefaultDnsPolicy,
                onDnsServer = controller.settings::setDirectDnsServer,
                onMtu = controller.settings::setTunMtu,
                onSingleChannel = controller.settings::setXmuxSingleChannel,
                onFragmentTls = controller.settings::setTlsRecordFragment,
                onKeyShare = controller.settings::setRealityKeyShare,
            ),
        )
        SettingPanel.RECOVERY -> Recovery()
        SettingPanel.LOGGING -> Logging()
        SettingPanel.INTEGRATION -> Integration()
        SettingPanel.APPEARANCE -> AppearanceControls(
            saved.interfaceScale, saved.reduceMotion,
            controller.settings::setInterfaceScale, controller.settings::setReduceMotion
        )
        SettingPanel.UPDATES -> Updates()
        SettingPanel.APPS -> Unit
    }
    ApplicationStrip(current, saved.settingEffects(localProxy).copy(startupStatus = startup?.label), open)
}

@Composable
private fun SettingScreen.Protection() {
    Panel {
        Text(SecurityTexts.PANEL_BODY, color = muted, fontSize = 12.sp)
        SecurityToggle(
            SecurityTexts.CRASH_GUARD,
            SecurityTexts.CRASH_GUARD_HINT,
            saved.crashGuard,
            controller.settings::setCrashGuard
        )
        SecurityToggle(
            SecurityTexts.STRICT_ROUTE,
            SecurityTexts.STRICT_ROUTE_HINT,
            saved.strictRoute,
            controller.settings::setStrictRoute
        )
        Text(SecurityTexts.APPLIES_ON_RECONNECT, color = muted, fontSize = 12.sp)
    }
}

@Composable
private fun SettingScreen.Recovery() {
    RecoverySettings(saved, controller)
    if (actions.onOpenNetwork != null) {
        Panel {
            SettingsLink(SettingsWords.NETWORK, "", tag = "settings_network", onClick = actions.onOpenNetwork)
        }
    }
}

@Composable
private fun SettingScreen.Logging() {
    JournalSettings(saved, controller)
    Panel {
        SettingsLink(
            "Сохранить журнал",
            "В файле могут остаться адреса сайтов и серверов. Проверьте его перед передачей.",
            tag = "settings_share_log", onClick = { chooseJournalTarget(controller) }
        )
    }
}

private const val RESUME_VALIDATION_HINT =
    "LerNET сверит кассету, режим и правила с последним запущенным подключением. " +
        "Если они изменились, потребуется ручной запуск."

@Composable
private fun SettingScreen.Integration() {
    Panel {
        var retried by remember { mutableStateOf(false) }
        SettingsSwitch(SettingsWords.BOOT, SettingsWords.BOOT_HINT, saved.autostart, controller.settings::setAutostart)
        if (saved.autostart) {
            Text(
                RESUME_VALIDATION_HINT,
                style = MaterialTheme.typography.bodySmall, color = muted
            )
        }
        session.resumeWarning?.let { Text(it, color = LightGuide.warning, style = MaterialTheme.typography.bodySmall) }
        when (val result = startup?.outcome) {
            is WindowsAutostart.Outcome.Failed -> {
                Text(result.message, style = MaterialTheme.typography.bodySmall, color = LightGuide.warning)
                InstrumentAuxKey({
                    retried = true
                    controller.settings.syncAutostart()
                }, Modifier.testTag("retry_autostart")) {
                    Text("Повторить")
                }
            }
            WindowsAutostart.Outcome.NotInstalled ->
                Text("Запуск при входе доступен в собранном LerNET.exe.", color = muted, fontSize = 12.sp)
            null -> if (startup != null) {
                Text(
                    "Проверяем настройку в Windows…",
                    modifier = Modifier.testTag("startup_pending"), style = MaterialTheme.typography.bodySmall
                )
            }
            WindowsAutostart.Outcome.Done -> if (retried) {
                Text(
                    if (saved.autostart) "Запуск при входе включён" else "Запуск при входе выключен",
                    modifier = Modifier.testTag("startup_done"), color = LightGuide.accent,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        SettingsSwitch(
            "Сигнал у края экрана · бета",
            "При потере связи у края экрана появится знак для быстрой проверки и смены конфига.",
            saved.edgeAlert, controller.settings::setEdgeAlert
        )
    }
}

@Composable
private fun SettingScreen.Updates() {
    Panel {
        DesktopUpdateCard()
        HorizontalDivider(color = desktopColors.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(SettingsWords.VERSION + " " + APP_VERSION)
                Text(
                    SettingsWords.CORE + " sing-box-lx " + WindowsBoxProcess.PINNED_CORE_VERSION,
                    color = muted,
                    fontSize = 12.sp
                )
            }
            // S8: an explicit copy button instead of a hidden gesture.
            val copy = LocalUserCopy.current
            InstrumentAuxKey(onClick = {
                val ok = copy("LerNET $APP_VERSION · sing-box-lx ${WindowsBoxProcess.PINNED_CORE_VERSION}")
                controller.showMessage(if (ok) "Версия скопирована" else "Буфер обмена недоступен")
            }) {
                Text(SettingsWords.COPY)
            }
        }
    }
}

@Composable
private fun SettingsLink(title: String, subtitle: String, value: String = "", tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) Text(subtitle, color = muted, fontSize = 12.sp)
        }
        Text(if (value.isEmpty()) "›" else "$value ›", color = muted, fontSize = if (value.isEmpty()) 20.sp else 14.sp)
    }
}

/** A row with a switch, as the phone's «Включать VPN после перезагрузки». */
@Composable
internal fun SettingsSwitch(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    InstrumentToggleRow(
        checked,
        onChange,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
        layout = ToggleLayout(padding = PaddingValues(vertical = 6.dp)),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (hint.isNotBlank()) Text(hint, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
internal fun LocalProxyCard(access: LocalProxyAccess) {
    RunningProxyPanel(access, LocalUserCopy.current)
}

@Composable
private fun ProxyPasswordSettings(saved: StoredState, controller: DesktopController) {
    ProxyCredentialsEditor(saved.proxyUsername, saved.proxyPassword) { user, password ->
        controller.settings.setProxyCredentials(user, password)
    }
}

@Composable
private fun SecurityToggle(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    InstrumentToggleRow(checked, onChange, role = Role.Checkbox) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(hint, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

internal fun chooseJournalTarget(controller: DesktopController) {
    runCatching {
        DesktopDocument.journal().choose()?.let(controller.journal::save)
    }.onFailure { controller.showMessage("Не удалось выбрать место для журнала. Повторите попытку.") }
}

internal fun StoredState.settingEffects(localProxy: LocalProxyAccess?) = SettingEffects(
    mode == "PROXY", localProxy?.address, proxyUsername.isNotBlank(), defaultDnsPolicy, tunMtu, bypassApps.size,
    journalMaxMb, logLevel, edgeAlert, interfaceScale, reduceMotion, APP_VERSION,
    guard = crashGuard, strict = strictRoute, boot = autostart,
    probeHost = HealthEndpoint.saved(healthUrl)?.host,
    attempts = quickAttempts, maxPauseSeconds = backoffCapSeconds.toLong(),
    profileOverrides = profiles.count { it.modeOverride != null },
)
