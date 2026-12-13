package app.lernet.ui.settings

import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsDirectory
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.AppearanceControls

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSwitch
import app.lernet.ui.controls.EngineDefaultsPanel

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.BuildConfig
import app.lernet.R
import app.lernet.engine.RunMode
import app.lernet.ui.components.PanelCard
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.theme.lernetButton
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onIntent: (SettingsIntent) -> Unit,
    onBack: () -> Unit,
    onShareLogs: () -> Unit,
    onOpenDiag: () -> Unit = {},
    onOpenNetwork: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    fromExpert: Boolean = false,
) {
    val snackbar = remember { SnackbarHostState() }
    val metrics = rememberCompactMetrics()
    var page by rememberSaveable { mutableStateOf<SettingPanel?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val directoryScroll = rememberScrollState()
    val back = {
        when {
            page != null -> page = null
            search.isNotEmpty() -> search = ""
            else -> onBack()
        }
    }
    BackHandler(enabled = page != null || search.isNotEmpty(), onBack = back)
    Scaffold(modifier = Modifier.instrumentDesk(), containerColor = androidx.compose.ui.graphics.Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground, snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(Modifier.fillMaxWidth().padding(horizontal = metrics.gutter, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                InstrumentIconKey(back) { Icon(LerNetSymbols.arrowBack(), stringResource(R.string.back)) }
                InstrumentHeading(page?.title ?: "Настройки", if (page != null) "Настройки" else null)
            }
        }) { inset ->
        androidx.compose.runtime.key(page) {
        Column(Modifier.fillMaxSize().padding(inset).verticalScroll(if (page == null) directoryScroll else rememberScrollState())
            .padding(horizontal = metrics.gutter, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (page == null) {
                if (fromExpert) Text(stringResource(R.string.settings_from_expert), Modifier.testTag("settings_from_expert"),
                    style = MaterialTheme.typography.bodySmall)
                SettingsDirectory({ item -> when (item) {
                    SettingPanel.RUNTIME -> if (state.settings.mode == RunMode.PROXY) "Прокси" else "VPN"
                    SettingPanel.DEFAULTS -> state.settings.engineDefaults.directDnsServer
                    SettingPanel.APPS -> state.settings.engineDefaults.bypassApps.size.let { if (it == 0) "Все" else "Исключений $it" }
                    SettingPanel.LOGGING -> state.settings.journalMaxMb.toString() + " МБ"
                    SettingPanel.PROXY -> if (state.settings.proxyUsername.isBlank()) "Случайный" else "Свой вход"
                    SettingPanel.PROTECTION -> "Android"
                    SettingPanel.RECOVERY -> state.settings.reconnect.maxAttempts.toString() + " попыт."
                    SettingPanel.INTEGRATION -> if (state.settings.edgeAlert) "Сигнал вкл." else "Сигнал выкл."
                    SettingPanel.APPEARANCE -> "${state.settings.interfaceScale} %"
                    SettingPanel.UPDATES -> BuildConfig.VERSION_NAME
                } }, { item -> if (item == SettingPanel.APPS) onOpenApps() else page = item },
                    app.lernet.ui.controls.SettingsPlatform.ANDROID, search, { search = it })
            } else {
                val panel = requireNotNull(page)
                SettingsPage(panel, state, onIntent, snackbar, onShareLogs, onOpenNetwork, onOpenDiag)
                val effects = with(state.settings) {
                    app.lernet.ui.controls.SettingEffects(mode == RunMode.PROXY, state.liveProxy?.address,
                        proxyUsername.isNotBlank(), defaultDnsPolicy.name, engineDefaults.tunMtu, engineDefaults.bypassApps.size,
                        journalMaxMb, logLevel, edgeAlert, interfaceScale, reduceMotion, BuildConfig.VERSION_NAME,
                        attempts = reconnect.maxAttempts, watchdogSeconds = reconnect.watchdogTimeoutMs / 1000L,
                        maxPauseSeconds = reconnect.backoffCapMs / 1000L)
                }
                app.lernet.ui.controls.ApplicationStrip(panel, effects) { next ->
                    if (next == SettingPanel.APPS) onOpenApps() else page = next
                }
            }
        }
        }
    }
}

@Composable
private fun SettingsPage(page: SettingPanel, state: SettingsUiState, onIntent: (SettingsIntent) -> Unit,
    snackbar: SnackbarHostState, onShareLogs: () -> Unit, onOpenNetwork: () -> Unit, onOpenDiag: () -> Unit) {
    val context = LocalContext.current
    val reconnect = state.settings.reconnect
    when (page) {
        SettingPanel.RUNTIME -> SettingsGroup(Modifier.testTag("settings_run_mode")) {
            Text(stringResource(R.string.settings_mode_row), style = MaterialTheme.typography.titleMedium)
            app.lernet.ui.expert.LerSegmented(
                listOf(stringResource(R.string.mode_vpn), stringResource(R.string.mode_proxy)),
                if (state.settings.mode == RunMode.PROXY) 1 else 0,
                { onIntent(SettingsIntent.SetMode(if (it == 1) RunMode.PROXY else RunMode.FULL_VPN)) },
                Modifier.fillMaxWidth().testTag("settings_mode_switch"),
            )
            Text(stringResource(R.string.settings_mode_profile_note) + " " + stringResource(R.string.settings_mode_next_connection),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingPanel.PROXY -> SettingsGroup {
                if (state.liveProxy != null) app.lernet.ui.home.ProxyAddressRow(state.liveProxy)
                else Text(stringResource(R.string.settings_proxy_not_running), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                ProxyCredentialsFields(state, onIntent)

        }
        SettingPanel.DEFAULTS -> EngineDefaultsPanel(state.settings.engineDefaults, state.settings.defaultDnsPolicy,
            onDnsPolicy = { onIntent(SettingsIntent.SetDefaultDnsPolicy(it)) },
            onDnsServer = { onIntent(SettingsIntent.SetDirectDnsServer(it)) }, onMtu = { onIntent(SettingsIntent.SetTunMtu(it)) },
            onSingleChannel = { onIntent(SettingsIntent.SetXmuxSingleChannel(it)) },
            onFragmentTls = { onIntent(SettingsIntent.SetTlsRecordFragment(it)) },
            onKeyShare = { onIntent(SettingsIntent.SetRealityKeyShare(it)) })
        SettingPanel.PROTECTION -> SettingsGroup(Modifier.testTag("settings_startup")) {
            LinkRow(stringResource(R.string.settings_leaks_row), stringResource(R.string.settings_leaks_value), tag = "settings_leaks") {
                runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_VPN_SETTINGS)) }
            }
            Text(stringResource(R.string.settings_leaks_help), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
        }
        SettingPanel.RECOVERY -> {
        PanelCard {
            Text(stringResource(R.string.settings_connection), style = MaterialTheme.typography.titleMedium)
            SettingNumberRow(stringResource(R.string.max_attempts), reconnect.maxAttempts, 1..20, stringResource(R.string.settings_attempts_help)) {
                onIntent(SettingsIntent.SetMaxAttempts(it))
            }
            SettingNumberRow(stringResource(R.string.watchdog_seconds), (reconnect.watchdogTimeoutMs / 1000L).toInt(), 5..120, stringResource(R.string.settings_watchdog_help)) {
                onIntent(SettingsIntent.SetWatchdogSeconds(it))
            }
            SettingNumberRow(stringResource(R.string.backoff_cap_seconds), (reconnect.backoffCapMs / 1000L).toInt(), 2..120, stringResource(R.string.settings_backoff_help)) {
                onIntent(SettingsIntent.SetBackoffCapSeconds(it))
            }
        }
            SettingsGroup {
                LinkRow(stringResource(R.string.settings_network_row), "", tag = "settings_network", onClick = onOpenNetwork)
                LinkRow("Журнал запросов", "", onClick = onOpenDiag)
            }
        }
        SettingPanel.LOGGING -> {
            JournalDefaultsCard(state, onIntent)
            SettingsGroup { LinkRow(stringResource(R.string.settings_share_log_row), "", tag = "settings_share_log", onClick = onShareLogs) }
            DebugPipeCard(onIntent)
        }
        SettingPanel.INTEGRATION -> SettingsGroup {
            BootRestoreRow()
            HorizontalDivider()
            EdgeAlertSetting(state.settings.edgeAlert) { onIntent(SettingsIntent.SetEdgeAlert(it)) }
        }
        SettingPanel.APPEARANCE -> AppearanceControls(state.settings.interfaceScale, state.settings.reduceMotion,
            { onIntent(SettingsIntent.SetInterfaceScale(it)) }, { onIntent(SettingsIntent.SetReduceMotion(it)) })
        SettingPanel.UPDATES -> SettingsGroup { UpdatesRows(); HorizontalDivider(); AboutRows(state, snackbar) }
        SettingPanel.APPS -> Unit
    }
}

/** Inside the «Журнал» card, as on Windows: how detailed, what each level means, what is cut out. */
@Composable
internal fun LogLevelRows(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    Text(stringResource(R.string.log_level), style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("warn" to R.string.log_warn, "info" to R.string.log_info, "debug" to R.string.log_debug).forEach { (level, label) ->
            InstrumentChoice(
                selected = state.settings.logLevel == level,
                onClick = { onIntent(SettingsIntent.SetLogLevel(level)) },
                label = { Text(stringResource(label)) },
                modifier = Modifier.lernetButton(),
            )
        }
    }
    Text(stringResource(when (state.settings.logLevel) {
        "info" -> R.string.log_info_help
        "debug" -> R.string.log_debug_help
        else -> R.string.log_warn_help
    }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.log_redact_hint), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun GroupHeader(title: Int) {
    Text(
        stringResource(title).uppercase(), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp),
    )
}

@Composable
private fun SettingsGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    InstrumentPlate(modifier, content = content)
}

@Composable
private fun LinkRow(title: String, value: String, hint: String? = null, tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", Modifier.padding(end = 4.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Same behaviour as «Запускать при входе в систему» on Windows: a VPN left on comes back after a restart. */
@Composable
private fun BootRestoreRow() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(app.lernet.vpn.BootRestorePreference.enabled(context)) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Switch) {
            enabled = !enabled
            app.lernet.vpn.BootRestorePreference.set(context, enabled)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_boot_row), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.settings_boot_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        InstrumentSwitch(checked = enabled, onCheckedChange = null, modifier = Modifier.testTag("settings_boot_restore"))
    }
}

@Composable
private fun DebugPipeCard(onIntent: (SettingsIntent) -> Unit) {
    if (!BuildConfig.DEBUG) return
    PanelCard(Modifier.padding(top = 16.dp)) {
        Text(stringResource(R.string.debug_simulate_pipe_silent), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.debug_simulate_pipe_silent_hint),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        InstrumentKey(
            onClick = { onIntent(SettingsIntent.SimulatePipeSilent) },
            modifier = Modifier.fillMaxWidth().lernetButton(),
        ) {
            Text(stringResource(R.string.debug_simulate_pipe_silent))
        }
    }
}

/** Audit S8: version and core with a visible «Скопировать», no hidden triple tap. */
@Composable
private fun AboutRows(state: SettingsUiState, snackbar: SnackbarHostState) {
    val clipboard = LocalClipboardManager.current
    val copied = stringResource(R.string.settings_copied)
    val scope = rememberCoroutineScope()
    val text = "LerNET ${state.appVersion} · ${state.engineVersion}"
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_version_row) + " " + state.appVersion, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.settings_core_row) + " " + state.engineVersion, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        InstrumentAuxKey(
            onClick = {
                clipboard.setText(AnnotatedString(text))
                scope.launch { snackbar.showSnackbar(copied) }
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("settings_copy_version"),
        ) { Text(stringResource(R.string.settings_copy)) }
    }
}

@Composable
private fun SettingNumberRow(label: String, value: Int, range: IntRange, help: String, onChange: (Int) -> Unit) {
    var draft by remember(label, value) { mutableStateOf(value.toString()) }
    app.lernet.ui.controls.InstrumentNumberField(label, draft, { draft = it }, range, hint = help, initial = value,
        trailingKeys = true, onCommit = { raw ->
            val next = raw.toIntOrNull()?.coerceIn(range) ?: value
            draft = next.toString()
            if (next != value) onChange(next)
        })
}
