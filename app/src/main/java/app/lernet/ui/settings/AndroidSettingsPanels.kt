package app.lernet.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.BuildConfig
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.engine.RunMode
import app.lernet.engine.live.ChannelHealth
import app.lernet.ui.components.PanelCard
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.AppearanceControls
import app.lernet.ui.controls.EngineDefaultActions
import app.lernet.ui.controls.EngineDefaultsPanel
import app.lernet.ui.controls.HealthEndpointEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.RecoveryNumber
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.expert.LerSegmented
import app.lernet.ui.home.ProxyAddressRow
import app.lernet.ui.status.silenceBanner
import app.lernet.ui.status.silenceTitle
import app.lernet.ui.theme.lernetButton
import kotlinx.coroutines.launch

@Composable
internal fun SettingsPage(
    page: SettingPanel,
    state: SettingsUiState,
    onIntent: (SettingsIntent) -> Unit,
    snackbar: SnackbarHostState,
    navigation: SettingsNavigation,
    systemControls: @Composable () -> Unit,
) {
    when (page) {
        SettingPanel.RUNTIME -> RuntimeControls(state, onIntent)
        SettingPanel.PROXY -> ProxySettings(state, onIntent)
        SettingPanel.DEFAULTS -> EngineDefaultsPanel(
            state.settings.engineDefaults,
            state.settings.defaultDnsPolicy,
            actions = EngineDefaultActions(
                onDnsPolicy = { onIntent(SettingsIntent.SetDefaultDnsPolicy(it)) },
                onDnsServer = { onIntent(SettingsIntent.SetDirectDnsServer(it)) },
                onMtu = { onIntent(SettingsIntent.SetTunMtu(it)) },
                onSingleChannel = { onIntent(SettingsIntent.SetXmuxSingleChannel(it)) },
                onFragmentTls = { onIntent(SettingsIntent.SetTlsRecordFragment(it)) },
                onKeyShare = { onIntent(SettingsIntent.SetRealityKeyShare(it)) },
            ),
        )
        SettingPanel.PROTECTION -> SystemProtection(snackbar)
        SettingPanel.RECOVERY -> RecoveryControls(state, onIntent, navigation)
        SettingPanel.LOGGING -> JournalControls(state, onIntent, navigation.onShareLogs)
        SettingPanel.INTEGRATION -> SettingsGroup { systemControls() }
        SettingPanel.APPEARANCE -> AppearanceControls(
            state.settings.interfaceScale, state.settings.reduceMotion,
            { onIntent(SettingsIntent.SetInterfaceScale(it)) }, { onIntent(SettingsIntent.SetReduceMotion(it)) }
        )
        SettingPanel.UPDATES -> SettingsGroup {
            UpdatesRows()
            HorizontalDivider()
            AboutRows(state, snackbar)
        }
        SettingPanel.APPS -> Unit
    }
}

@Composable
private fun RuntimeControls(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    SettingsGroup(Modifier.testTag("settings_run_mode")) {
        Text(stringResource(R.string.settings_mode_row), style = MaterialTheme.typography.titleMedium)
        LerSegmented(
            listOf(stringResource(R.string.mode_vpn), stringResource(R.string.mode_proxy)),
            if (state.settings.mode == RunMode.PROXY) 1 else 0,
            { onIntent(SettingsIntent.SetMode(if (it == 1) RunMode.PROXY else RunMode.FULL_VPN)) },
            Modifier.fillMaxWidth().testTag("settings_mode_switch"),
        )
        Text(
            stringResource(R.string.settings_mode_profile_note) + " " + stringResource(R.string.settings_mode_next_connection),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ProxySettings(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    SettingsGroup {
        if (state.liveProxy != null) {
            ProxyAddressRow(state.liveProxy)
        } else {
            Text(
                stringResource(R.string.settings_proxy_not_running), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        ProxyCredentialsFields(state, onIntent)
    }
}

@Composable
private fun SystemProtection(snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    SettingsGroup(Modifier.testTag("settings_startup")) {
        val unavailable = stringResource(R.string.settings_vpn_unavailable)
        LinkRow(stringResource(R.string.settings_leaks_row), stringResource(R.string.settings_leaks_value), tag = "settings_leaks") {
            runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                .onFailure {
                    scope.launch { snackbar.showSnackbar(unavailable) }
                }
        }
        Text(
            stringResource(R.string.settings_leaks_help), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp)
        )
    }
}

@Composable
private fun RecoveryControls(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit, navigation: SettingsNavigation) {
    val reconnect = state.settings.reconnect
    PanelCard {
        HealthEndpointEditor(state.settings.healthUrl, state.runningHealthUrl) {
            onIntent(SettingsIntent.SetHealthUrl(it))
        }
    }
    PanelCard {
        Text(stringResource(R.string.settings_connection), style = MaterialTheme.typography.titleMedium)
        RecoveryNumber(
            stringResource(R.string.max_attempts),
            reconnect.maxAttempts,
            1..20,
            stringResource(R.string.settings_attempts_help)
        ) {
            onIntent(SettingsIntent.SetMaxAttempts(it))
        }
        RecoveryNumber(
            stringResource(R.string.watchdog_seconds),
            (reconnect.watchdogTimeoutMs / 1000L).toInt(),
            5..120,
            stringResource(R.string.settings_watchdog_help)
        ) {
            onIntent(SettingsIntent.SetWatchdogSeconds(it))
        }
        RecoveryNumber(
            stringResource(R.string.backoff_cap_seconds),
            (reconnect.backoffCapMs / 1000L).toInt(),
            5..120,
            stringResource(R.string.settings_backoff_help)
        ) {
            onIntent(SettingsIntent.SetBackoffCapSeconds(it))
        }
    }
    SettingsGroup {
        LinkRow(stringResource(R.string.settings_network_row), "", tag = "settings_network", onClick = navigation.onOpenNetwork)
        LinkRow("Журнал запросов", "", onClick = navigation.onOpenDiag)
    }
}

@Composable
private fun JournalControls(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit, onShareLogs: () -> Unit) {
    val context = LocalContext.current
    (context.applicationContext as? LerNetApp)?.logStore?.let { store ->
        val incomplete by store.incomplete.collectAsState()
        if (incomplete) {
            PanelCard {
                Text(stringResource(R.string.journal_incomplete), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    JournalDefaultsCard(state, onIntent)
    SettingsGroup {
        LinkRow(
            stringResource(R.string.settings_share_log_row), "", stringResource(R.string.journal_storage_hint),
            tag = "settings_share_log", onClick = onShareLogs
        )
        if (Build.VERSION.SDK_INT >= 29) {
            HorizontalDivider()
            LegacyJournalKey()
        }
    }
    DebugPipeCard()
}

/** Inside the «Журнал» card, as on Windows: how detailed, what each level means, what is cut out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LogLevelRows(state: SettingsUiState, onIntent: (SettingsIntent) -> Unit) {
    Text(stringResource(R.string.log_level), style = MaterialTheme.typography.labelLarge)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf("warn" to R.string.log_warn, "info" to R.string.log_info, "debug" to R.string.log_debug).forEach { (level, label) ->
            InstrumentChoice(
                selected = state.settings.logLevel == level,
                onClick = { onIntent(SettingsIntent.SetLogLevel(level)) },
                label = { Text(stringResource(label)) },
                modifier = Modifier.lernetButton(),
            )
        }
    }
    Text(
        stringResource(
            when (state.settings.logLevel) {
                "info" -> R.string.log_info_help
                "debug" -> R.string.log_debug_help
                else -> R.string.log_warn_help
            }
        ),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(
        stringResource(R.string.log_redact_hint), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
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
            if (value.isNotEmpty()) {
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            "›", Modifier.padding(end = 4.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DebugPipeCard() {
    if (!BuildConfig.DEBUG || ".preview." in BuildConfig.APPLICATION_ID) return
    var expanded by remember { mutableStateOf(false) }
    PanelCard(Modifier.padding(top = 16.dp)) {
        Text(
            stringResource(R.string.debug_simulate_pipe_silent_hint),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
        )
        InstrumentKey(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().lernetButton()) {
            Text(stringResource(if (expanded) R.string.debug_close_example else R.string.debug_simulate_pipe_silent))
        }
        if (expanded) {
            val channel = ChannelHealth.PIPE_SILENT
            Text(silenceTitle(channel, 1, 3), style = MaterialTheme.typography.titleMedium)
            Text(silenceBanner(channel, 1, 3), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The version and native engine can be copied without diagnostic logs. */
@Composable
private fun AboutRows(state: SettingsUiState, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val copyFailed = stringResource(R.string.clipboard_write_failed)
    val copied = stringResource(R.string.settings_copied)
    val scope = rememberCoroutineScope()
    val core = state.engineVersion.ifBlank { stringResource(R.string.settings_core_unknown) }
    val coreLine = stringResource(R.string.settings_core_row) + " " + core
    val text = "LerNET ${state.appVersion} · $coreLine"
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_version_row) + " " + state.appVersion, style = MaterialTheme.typography.bodyLarge)
            Text(
                coreLine, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        InstrumentAuxKey(
            onClick = {
                val ok = context.copyUserText(text, sensitive = false)
                scope.launch { snackbar.showSnackbar(if (ok) copied else copyFailed) }
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("settings_copy_version"),
        ) { Text(stringResource(R.string.settings_copy)) }
    }
}
