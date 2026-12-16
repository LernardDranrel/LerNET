package app.lernet.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.BuildConfig
import app.lernet.R
import app.lernet.engine.RunMode
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.controls.ApplicationStrip
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.SettingEffects
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsDirectory
import app.lernet.ui.controls.SettingsIndex
import app.lernet.ui.controls.SettingsPlatform
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.rememberSettingsTrail
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    state: SettingsUiState,
    onIntent: (SettingsIntent) -> Unit,
    navigation: SettingsNavigation,
    fromExpert: Boolean = false,
) {
    val snackbar = remember { SnackbarHostState() }
    val metrics = rememberCompactMetrics()
    val trail = rememberSettingsTrail()
    val page = trail.panel
    var search by rememberSaveable { mutableStateOf("") }
    val overlayAllowed = rememberOverlayAccess()
    val back = {
        when {
            page != null -> trail.back()
            search.isNotEmpty() -> search = ""
            else -> navigation.onBack()
        }
    }
    BackHandler(enabled = page != null || search.isNotEmpty(), onBack = back)
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground, snackbarHost = { InstrumentMessages(snackbar) },
        topBar = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = metrics.gutter, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                InstrumentIconKey(back) { Icon(LerNetSymbols.arrowBack(), stringResource(R.string.back)) }
                InstrumentHeading(
                    page?.title ?: "Настройки",
                    parent = if (page != null) trail.previous?.title ?: "Настройки" else null,
                )
            }
        }
    ) { inset ->
        key(page) {
            val scroll = rememberScrollState(trail.offset)
            val open: (SettingPanel) -> Unit = { item ->
                if (item == SettingPanel.APPS) navigation.onOpenApps() else trail.open(item, scroll.value)
            }
            val issue = state.writes.issues.lastOrNull { it.field.panel == page } ?: state.writes.issues.lastOrNull()
            LaunchedEffect(issue) { if (issue != null) scroll.scrollTo(0) }
            Column(
                Modifier.fillMaxSize().padding(inset).verticalScroll(scroll)
                    .padding(horizontal = metrics.gutter, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (issue != null) {
                    SettingsWriteCard(issue, page, open) { onIntent(SettingsIntent.Acknowledge(issue)) }
                }
                if (page == null) {
                    AndroidDirectory(state, overlayAllowed, fromExpert, search, trail.returnTo, open) { search = it }
                } else {
                    SettingsPage(page, state, onIntent, snackbar, navigation) {
                        BootRestoreRow(state.writes.boot, state.writes.bootBusy) { onIntent(SettingsIntent.SetBootRestore(it)) }
                        HorizontalDivider()
                        EdgeAlertSetting(state.settings.edgeAlert, overlayAllowed) { onIntent(SettingsIntent.SetEdgeAlert(it)) }
                    }
                    ApplicationStrip(page, state.effects(overlayAllowed), open)
                }
            }
        }
    }
}

private fun SettingsUiState.effects(overlayAllowed: Boolean) = with(settings) {
    SettingEffects(
        mode == RunMode.PROXY, liveProxy?.address,
        proxyUsername.isNotBlank(), defaultDnsPolicy.name, engineDefaults.tunMtu, engineDefaults.bypassApps.size,
        journalMaxMb, logLevel, edgeAlert, interfaceScale, reduceMotion, BuildConfig.VERSION_NAME,
        attempts = reconnect.maxAttempts, watchdogSeconds = reconnect.watchdogTimeoutMs / 1000L,
        maxPauseSeconds = reconnect.backoffCapMs / 1000L,
        probeHost = HealthEndpoint.saved(healthUrl)?.host,
        boot = writes.boot, overlayAllowed = overlayAllowed
    )
}

@Composable
private fun AndroidDirectory(
    state: SettingsUiState,
    overlayAllowed: Boolean,
    fromExpert: Boolean,
    search: String,
    returnTo: SettingPanel?,
    open: (SettingPanel) -> Unit,
    updateSearch: (String) -> Unit,
) {
    if (fromExpert) {
        Text(
            stringResource(R.string.settings_from_expert), Modifier.testTag("settings_from_expert"),
            style = MaterialTheme.typography.bodySmall
        )
    }
    val alertBlocked = stringResource(R.string.settings_alert_blocked)
    val resources = LocalResources.current
    val fieldLabels = remember(resources, LocalConfiguration.current) {
        SettingField.entries.groupBy({ it.panel }, { resources.getString(it.title) })
    }
    SettingsDirectory(
        { item -> state.summary(item, overlayAllowed, alertBlocked) },
        open,
        SettingsIndex(
            SettingsPlatform.ANDROID,
            query = search,
            returnTo = returnTo,
            fieldLabels = fieldLabels,
        ),
        updateSearch,
    )
}

private fun SettingsUiState.summary(
    item: SettingPanel,
    overlayAllowed: Boolean,
    alertBlocked: String,
) = when (item) {
    SettingPanel.RUNTIME -> if (settings.mode == RunMode.PROXY) "Прокси" else "VPN"
    SettingPanel.DEFAULTS -> settings.engineDefaults.directDnsServer
    SettingPanel.APPS -> settings.engineDefaults.bypassApps.size.let { if (it == 0) "Все" else "Исключений $it" }
    SettingPanel.LOGGING -> settings.journalMaxMb.toString() + " МБ"
    SettingPanel.PROXY -> if (settings.proxyUsername.isBlank()) "Случайный" else "Свой вход"
    SettingPanel.PROTECTION -> "Android"
    SettingPanel.RECOVERY -> settings.reconnect.maxAttempts.toString() + " попыт."
    SettingPanel.INTEGRATION -> alertSummary(overlayAllowed, alertBlocked)
    SettingPanel.APPEARANCE -> "${settings.interfaceScale} %"
    SettingPanel.UPDATES -> BuildConfig.VERSION_NAME
}

private fun SettingsUiState.alertSummary(overlayAllowed: Boolean, alertBlocked: String) = when {
    !settings.edgeAlert -> "Сигнал выкл."
    !overlayAllowed -> alertBlocked
    else -> "Сигнал вкл."
}

/** Same behaviour as «Запускать при входе в систему» on Windows: a VPN left on comes back after a restart. */
@Composable
private fun BootRestoreRow(enabled: Boolean?, busy: Boolean, change: (Boolean) -> Unit) {
    InstrumentToggleRow(
        enabled == true, change,
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .testTag("settings_boot_restore"),
        enabled = !busy
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_boot_row), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.settings_boot_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (enabled == null && !busy) {
        Text(
            stringResource(R.string.settings_boot_failed),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
    }
}
