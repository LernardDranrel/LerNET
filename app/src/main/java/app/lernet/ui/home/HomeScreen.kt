package app.lernet.ui.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionCause
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.modeSwitchOrigin
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.HomeWords
import app.lernet.log.rememberJournalExport
import app.lernet.ui.components.PanelCard
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.BoostLaunch
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.ConnectionPathStrip
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.ExpertControlPanel
import app.lernet.ui.controls.FailoverNotice
import app.lernet.ui.controls.FailoverPanel
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.HomeConsoleHeading
import app.lernet.ui.controls.HomeTracePanel
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentLamp
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.LaunchModeDialog
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.ProfileDnsPanel
import app.lernet.ui.controls.RunningProxyKey
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SourceChange
import app.lernet.ui.controls.SourceChangeExpired
import app.lernet.ui.controls.SpringCommand
import app.lernet.ui.controls.confirmedSessionStop
import app.lernet.ui.controls.homeBoostSlot
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.rememberCassetteInspection
import app.lernet.ui.controls.reserveWaitHint
import app.lernet.ui.controls.sessionMeterSlot
import app.lernet.ui.controls.sourceCaption
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.importcfg.FirstConfigFile
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.nav.LocalOpenInspector
import app.lernet.ui.nav.WorkspaceToolbar
import app.lernet.ui.status.HopPathLine
import app.lernet.ui.status.silenceBanner
import app.lernet.ui.status.silenceTitle
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton
import app.lernet.vpn.expert.AndroidVpnLockdown

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    onIntent: (HomeIntent) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiag: () -> Unit,
    onRefreshHop: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenExpert: (() -> Unit)? = null,
    expertControl: ExpertControl? = null,
    showCrashBanner: Boolean = true,
    onAddConfig: () -> Unit = onOpenDrawer,
    onFirstImport: (String) -> Unit = { onAddConfig() },
    onRestore: () -> Unit = onOpenDrawer,
    onChooseSource: () -> Unit = onOpenDrawer,
    onOpenTrace: (() -> Unit)? = null,
    onOpenRoutes: ((String) -> Unit)? = null,
    onOpenNetwork: (() -> Unit)? = null,
    onCancelHop: (() -> Unit)? = null,
    onOpenConfig: ((String) -> Unit)? = null,
    onCheckSite: (() -> Unit)? = null,
    sessionTrail: SessionTrail? = null,
    onJournalAt: ((Long) -> Unit)? = null,
    boostRuntime: BoostRuntime? = null,
    pathReading: PathReading? = null,
) {
    val snapshot = state.snapshot
    var confirmExit by remember(snapshot.activeProfileId, isSessionActive(snapshot.state)) { mutableStateOf(false) }
    ObserveConnectionFeedback(snapshot.state)
    KeepAwakeWhileConnecting(isConnecting(snapshot.state))
    BackHandler(enabled = isSessionActive(snapshot.state)) { confirmExit = true }
    if (confirmExit) {
        ExitSessionDialog(snapshot.mode, onStay = { confirmExit = false }, onExit = { confirmExit = false })
    }
    Scaffold(
        modifier = modifier.instrumentDesk(),
        containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Vertical),
        topBar = {
            WorkspaceToolbar(
                false, onOpenDrawer, onOpenDiag.takeIf { state.profiles.isEmpty() },
                onOpenSettings, {}, onOpenExpert
            )
        },
    ) { padding ->
        HomeBody(
            sessionTrail = sessionTrail,
            boostRuntime = boostRuntime, expertControl = expertControl,
            pathReading = pathReading,
            onJournalAt = onJournalAt,
            state = state,
            onIntent = onIntent,
            onOpenDrawer = onChooseSource,
            onRefreshHop = onRefreshHop,
            onCancelHop = onCancelHop,
            onOpenTrace = onOpenTrace,
            onOpenRoutes = onOpenRoutes,
            onOpenConfig = onOpenConfig,
            onOpenNetwork = onOpenNetwork,
            onOpenDiag = onOpenDiag,
            showCrashBanner = showCrashBanner,
            modifier = Modifier.padding(padding),
            onAddConfig = onAddConfig,
            onFirstImport = onFirstImport, onRestore = onRestore,
            onCheckSite = onCheckSite,
        )
    }
}

@Composable
private fun HomeBody(
    state: HomeUiState,
    boostRuntime: BoostRuntime?,
    pathReading: PathReading?,
    expertControl: ExpertControl?,
    sessionTrail: SessionTrail?,
    onJournalAt: ((Long) -> Unit)?,
    onCheckSite: (() -> Unit)?,
    onIntent: (HomeIntent) -> Unit,
    onOpenDrawer: () -> Unit,
    onRefreshHop: () -> Unit,
    onCancelHop: (() -> Unit)?,
    onOpenTrace: (() -> Unit)?,
    onOpenRoutes: ((String) -> Unit)?,
    onOpenConfig: ((String) -> Unit)?,
    onOpenNetwork: (() -> Unit)?,
    onOpenDiag: () -> Unit,
    showCrashBanner: Boolean,
    modifier: Modifier = Modifier,
    onAddConfig: () -> Unit = onOpenDrawer,
    onFirstImport: (String) -> Unit = { onAddConfig() },
    onRestore: () -> Unit = onOpenDrawer,
) {
    val snapshot = state.snapshot
    // As on Windows: no configs — no power button and no link card, only what to add and the button that adds it.
    val vpn = snapshot.vpnStatus
    val attempts = snapshot.tried.takeUnless { vpn == VpnStatus.RESERVE_WAIT }
    val liveMode = if (isSessionActive(snapshot.state) || snapshot.tried != null) snapshot.mode else state.effectiveMode
    val session = snapshot.modeSwitchOrigin(state.intentEpoch)
    val stop = confirmedSessionStop(vpn, session, liveMode == RunMode.PROXY) {
        onIntent(if (vpn == VpnStatus.ONLINE) HomeIntent.StopSession(session) else HomeIntent.Disconnect)
    }
    val selectedFolder = state.groups.firstOrNull { it.id == state.settings.selectedFolderId }
    val names = rememberLibraryLabels(state.profiles, state.groups)
    val path = state.selectedPathEvidence()
    val emptyFolder = selectedFolder?.takeIf { folder -> folder.subscriptionUrl == null && state.activeProfile == null }
    val saveJournal = rememberJournalExport { onIntent(HomeIntent.DismissLastLogs) }
    val crash: (@Composable () -> Unit)? = if (showCrashBanner && state.offerLastLogs) {
        { LastLogsBanner({ saveJournal(true) }, { onIntent(HomeIntent.DismissLastLogs) }) }
    } else {
        null
    }
    if ((state.profiles.isEmpty() || emptyFolder != null) && vpn.action == VpnAction.CONNECT) {
        FirstProfilePanel(
            onFirstImport, { onIntent(HomeIntent.CreateGroup(it)) }, onRestore,
            modifier, folderName = (emptyFolder ?: state.groups.singleOrNull { it.subscriptionUrl == null })?.name,
            leading = {
                if (expertControl != null) ExpertControlPanel(expertControl)
                crash?.invoke()
            }
        ) { receive ->
            FirstConfigFile(receive)
        }
        return
    }
    val context = LocalContext.current
    val metrics = rememberCompactMetrics()
    val waits = snapshot.liveReplies?.takeIf {
        it.delayed > 0 && snapshot.reportedChannel == ChannelHealth.PIPE_SILENT && vpn == VpnStatus.ONLINE
    }
    val partial = vpn == VpnStatus.ONLINE && snapshot.reportedChannel == ChannelHealth.PIPE_SILENT
    val targetTrace = state.traceForConnection()
    val traceAnchor = remember { BringIntoViewRequester() }
    val link = when {
        expertControl != null -> null
        vpn == VpnStatus.FAILED -> remember { ConsoleLink.Problem() }
        attempts != null -> null
        partial -> remember { ConsoleLink.Delayed() }
        vpn == VpnStatus.ONLINE && snapshot.banner != null -> remember { ConsoleLink.Reserve() }
        else -> null
    }
    val owner = homeRouteOwnerId(state)
    val cassette = state.profiles.firstOrNull { it.id == path.profileId } ?: state.activeProfile
    val inspection = if (cassette != null && onOpenConfig != null) {
        rememberCassetteInspection(
            selectedFolder?.id, if (expertControl == null) vpn.text else "Обычный режим · не запущен",
            if (owner != null && onOpenRoutes != null) ({ onOpenRoutes(owner) }) else null,
            { onOpenConfig(cassette.id) }, configName = names.profiles[cassette.id] ?: cassette.name, configId = cassette.id,
        )
    } else {
        null
    }
    val boost = selectedFolder?.let { folder ->
        val members = remember(names, folder.profileIds) {
            folder.profileIds.mapNotNull { id -> names.profiles[id]?.let { id to it } }
        }
        homeBoostSlot(
            names.folders.getValue(folder.id), folder.id, members, folder.connection, folder.autoFailover,
            BoostSession(
                folder.id, vpn, expertControl != null,
                BoostLaunch(snapshot.counterGeneration, state.intentEpoch),
                remember(state.profiles) { SavedBoostExits.from(state.profiles) }
            ),
            boostRuntime
        ) { swap, policy, reconnect ->
            onIntent(HomeIntent.SetFolderConnection(state, folder.id, swap, policy, reconnect))
            true
        }
    }
    val meter = sessionMeterSlot(sessionTrail, onOpenDiag, onJournalAt)
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = metrics.gutter, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
    ) {
        HomeConsoleHeading(
            stringResource(R.string.svetovod_console),
            traceAnchor.takeIf { targetTrace != null },
            onCheckSite
        )
        val source: @Composable () -> Unit = {
            val group = selectedFolder ?: state.groups.firstOrNull { cassette?.id in it.profileIds }
            ProfileLine(
                name = names.folders[selectedFolder?.id] ?: names.profiles[cassette?.id] ?: cassette?.name,
                group = group,
                folderName = names.folders[group?.id],
                empty = state.profiles.isEmpty(),
                onChange = onOpenDrawer.takeIf { expertControl == null },
                proxyMode = liveMode == RunMode.PROXY,
                sourceId = selectedFolder?.let { "folder/${it.id}" } ?: "profile/${cassette?.id.orEmpty()}",
                folderSource = selectedFolder != null,
                assignedCountry = cassette?.let { group?.connection?.countries?.get(it.id) },
                outboundJson = cassette?.selectedOutbound()?.singBoxJson,
                latencyMs = path.serverMs.takeIf { expertControl == null },
                verified = expertControl == null && path.session?.vpnStatus == VpnStatus.ONLINE,
                activeExit = path.session?.activeProfileId?.takeUnless { expertControl != null || snapshot.waitingForNetwork }
                    ?.let(names.profiles::get),
                inspection = inspection,
            )
        }
        if (expertControl != null) {
            ExpertControlPanel(expertControl, sourceControl = boost, source = source)
        } else {
            ConnectionHero(
                vpn = vpn,
                status = vpn.scheduledTitle(pathReading),
                enabled = vpn.action != VpnAction.WAIT && (state.activeProfile != null || vpn.action == VpnAction.DISCONNECT),
                onToggle = { if (vpn.action == VpnAction.DISCONNECT) stop() else onIntent(HomeIntent.ToggleConnect) },
                // Holding: «Выключить VPN» is right below; failed: the error card has «Повторить».
                showAction = attempts == null && vpn != VpnStatus.FAILED && vpn != VpnStatus.STOPPING,
                runningSinceEpochMs = snapshot.runningSinceEpochMs.takeIf { snapshot.state == ConnectionState.CONNECTED },
                delayed = partial,
                connectionHint = when (vpn) {
                    VpnStatus.RESERVE_WAIT -> reserveWaitHint(vpn, snapshot.reserveNotBeforeMs) ?: vpn.consoleHint()
                    VpnStatus.FAILED -> snapshot.cause?.titleRu()
                    VpnStatus.CHECKING, VpnStatus.RETRYING -> vpn.consoleHint(reading = pathReading)
                    VpnStatus.WAITING_NETWORK, VpnStatus.ALL_SILENT, VpnStatus.JAMMED ->
                        vpn.consoleHint(
                            snapshot.nextCheckAtMs?.let { at ->
                                RecheckJitter.label((at - System.currentTimeMillis()).coerceAtLeast(0L))
                            }
                        )
                    VpnStatus.ONLINE -> when {
                        waits != null -> stringResource(R.string.channel_wait_count, waits.delayed, waits.active)
                        partial -> silenceTitle(ChannelHealth.PIPE_SILENT, snapshot.pipeSilentCount, snapshot.pipeTunnelCount)
                        snapshot.banner != null -> HomeWords.RESERVE_ACTIVE
                        liveMode == RunMode.PROXY -> "Прокси отвечает"
                        else -> null
                    }
                    else -> null
                },
                link = link,
                sourceControl = boost,
                meter = meter,
                source = source,
            )
        }
        val inspectExit = LocalOpenInspector.current
        if (expertControl == null && owner != null && onOpenRoutes != null && onOpenNetwork != null) {
            val transport = LocalConnectionNetworkInventory.current.current.transport
            ConnectionPathStrip(
                network = if (snapshot.waitingForNetwork) {
                    "Нет связи"
                } else {
                    when (transport) {
                        "wifi" -> "Wi-Fi"
                        "cellular" -> "Мобильная"
                        "ethernet" -> "Ethernet"
                        else -> "Исходная"
                    }
                },
                scheme = state.groups.firstOrNull { RouteOwners.group(it.id) == owner }?.name ?: "Конфига",
                exit = vpn.exitLabel(liveMode == RunMode.PROXY),
                openNetwork = onOpenNetwork,
                openScheme = { onOpenRoutes(owner) },
                openExit = inspectExit,
            )
        }
        // Audit H7: one zone, most important first; the rest fold behind «Ещё N».
        val attention = buildList<@Composable ColumnScope.() -> Unit> {
            if (link is ConsoleLink.Problem) {
                add {
                    FailedCard(
                        cause = snapshot.cause,
                        onRetry = { onIntent(HomeIntent.ToggleConnect) },
                        onProfiles = onOpenDrawer,
                        onShareLogs = { saveJournal(false) },
                    )
                }
            }
            attempts?.takeIf { expertControl == null }?.let { report ->
                add {
                    FailoverReportCard(
                        report,
                        groupName = report.groupName ?: state.groups.firstOrNull { state.activeProfile?.id in it.profileIds }?.name,
                        boundary = failoverBoundary(liveMode, state.reportedLockdown),
                        onOtherFolder = onOpenDrawer,
                        onTurnOff = stop,
                    )
                }
            }
            if (expertControl == null && partial) {
                add {
                    PanelCard {
                        val detail = if (waits != null) {
                            stringResource(
                                R.string.channel_wait_detail, waits.delayed, waits.active,
                                TunnelProbeSchedule.SILENCE_MS / 1_000
                            )
                        } else {
                            silenceBanner(ChannelHealth.PIPE_SILENT, snapshot.pipeSilentCount, snapshot.pipeTunnelCount)
                        }
                        Text(detail, color = LightGuide.warning, style = MaterialTheme.typography.bodyMedium)
                        InstrumentAuxKey(onOpenDiag, Modifier.fillMaxWidth().lernetButton().testTag("home_wait_open")) {
                            Text(stringResource(R.string.channel_wait_action))
                        }
                    }
                }
            }
            if (expertControl == null && snapshot.banner != null) add { FailoverBannerCard(state, onIntent) }
            if (crash != null) add { crash() }
            if (state.skippedRules.isNotEmpty()) add { SkippedConditionsCard(state.skippedRules) }
            if (state.showLockdownHint) {
                add {
                    LockdownHintCard(
                        onOpenSettings = { openVpnSettings(context) },
                        onDismiss = { onIntent(HomeIntent.DismissLockdownHint) },
                    )
                }
            }
            if (state.showNotificationHint) {
                add {
                    NotificationHintCard(
                        onOpenSettings = { openNotificationSettings(context) },
                        onDismiss = { onIntent(HomeIntent.DismissNotificationHint) },
                    )
                }
            }
            if (expertControl == null &&
                !snapshot.waitingForNetwork &&
                liveMode != state.effectiveMode &&
                snapshot.state == ConnectionState.CONNECTED
            ) {
                add {
                    PanelCard {
                        Text(
                            stringResource(if (liveMode == RunMode.PROXY) R.string.next_mode_vpn else R.string.next_mode_proxy),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (!snapshot.waitingForNetwork && state.activeProfile?.id == snapshot.activeProfileId) {
                            InstrumentAuxKey(
                                { onIntent(HomeIntent.RequestModeApply) },
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_apply_mode")
                            ) {
                                Text(stringResource(R.string.apply_mode_now))
                            }
                        }
                    }
                }
            } else if (expertControl == null && !snapshot.waitingForNetwork && liveMode == RunMode.PROXY) {
                add { ProxyModeNote() }
            }
        }
        AttentionZone(attention, link?.target)
        if (expertControl == null && snapshot.state == ConnectionState.CONNECTED && liveMode == RunMode.PROXY) {
            state.proxyAccess?.let { access ->
                RunningProxyKey(access) { context.copyUserText(it) }
            }
        }
        targetTrace?.let { trace ->
            HomeTracePanel(onOpenTrace, traceAnchor) {
                HopPathLine(trace, onRefreshHop, onCancel = onCancelHop)
            }
        }
        cassette?.let { profile ->
            ProfileDnsPanel(
                profile.dnsJson, profile.selectedOutbound()?.tag ?: "proxy",
                profile.dnsPolicy, state.settings.engineDefaults.directDnsServer
            )
        }
        // While LerNET holds the tunnel the report card says what was tried; no configs: the line above says what to add.
        val holding = attempts != null
        val noConfigs = state.profiles.isEmpty()
        if (expertControl == null && !holding && !noConfigs) LinkCard(state, path, onIntent, sessionTrail)
        JournalRow(onOpenDiag)
        if (!state.engineAvailable) {
            Text(
                stringResource(R.string.engine_stub_hint),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(LerNetDimens.itemGap))
    }
}

internal fun homeRouteOwnerId(state: HomeUiState): String? {
    val profileId = (if (isSessionActive(state.snapshot.state)) state.snapshot.activeProfileId else null)
        ?.takeIf { activeId -> state.profiles.any { it.id == activeId } }
        ?: state.activeProfile?.id
        ?: return null
    return state.groups.firstOrNull { profileId in it.profileIds }
        ?.let { RouteOwners.group(it.id) }
        ?: profileId
}

@Composable
private fun LastLogsBanner(
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val crashCd = stringResource(R.string.crash_title)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = crashCd },
    ) {
        Column(
            Modifier.padding(LerNetDimens.contentPadding),
            verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
        ) {
            Text(stringResource(R.string.crash_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.crash_body), style = MaterialTheme.typography.bodySmall)
            InstrumentActions(
                listOf(
                    InstrumentAction(stringResource(R.string.share_last_log), onShare, tag = "home_crash_save"),
                    InstrumentAction(stringResource(R.string.dismiss_crash), onDismiss, tag = "home_crash_dismiss"),
                )
            )
        }
    }
}

@Composable
private fun FailedCard(
    cause: ConnectionCause?,
    onRetry: () -> Unit,
    onProfiles: () -> Unit,
    onShareLogs: () -> Unit,
) {
    val context = LocalContext.current
    val detail = remember(cause) { cause?.technicalDetail() }
    var expanded by remember(cause) { mutableStateOf(false) }
    var copied by remember(cause) { mutableStateOf(false) }
    InstrumentPlate {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentLamp(LightGuide.problem)
            Text(
                cause?.titleRu() ?: stringResource(R.string.state_failed),
                color = LightGuide.problem, style = MaterialTheme.typography.titleMedium
            )
        }
        if (!detail.isNullOrBlank()) {
            InstrumentAuxKey(onClick = { expanded = !expanded }, modifier = Modifier.lernetButton().testTag("home_failed_details")) {
                Text(stringResource(if (expanded) R.string.hide_details else R.string.details))
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap)) {
                    Text(detail, style = MaterialTheme.typography.bodySmall)
                    InstrumentAuxKey(
                        onClick = {
                            copied = context.copyUserText(detail)
                            if (!copied) {
                                Toast.makeText(
                                    context, R.string.clipboard_write_failed, Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        modifier = Modifier.lernetButton().testTag("home_failed_copy"),
                    ) {
                        Icon(LerNetSymbols.copy(), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(if (copied) R.string.copied else R.string.copy))
                    }
                }
            }
        }
        InstrumentActions(
            listOf(
                InstrumentAction(stringResource(R.string.retry), onRetry, tag = "home_failed_retry", primary = true),
                InstrumentAction(stringResource(R.string.to_profiles), onProfiles, tag = "home_failed_library"),
            )
        )
        InstrumentAuxKey(onClick = onShareLogs, modifier = Modifier.fillMaxWidth().lernetButton()) {
            Text(stringResource(R.string.share_logs))
        }
    }
}

@Composable
private fun FailoverBannerCard(state: HomeUiState, onIntent: (HomeIntent) -> Unit) {
    val banner = state.snapshot.banner ?: return
    val verified = state.snapshot.vpnStatus == VpnStatus.ONLINE
    FailoverNotice(
        banner.fromName, banner.toName, banner.groupName, verified,
        writeWarning = if (banner.selectionWriteFailed) stringResource(R.string.home_backup_write_failed) else null
    ) { onIntent(HomeIntent.DismissBanner(banner)) }
}

@Composable
private fun LockdownHintCard(onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    PanelCard {
        Text(stringResource(R.string.lockdown_hint_body), style = MaterialTheme.typography.bodyMedium)
        InstrumentActions(
            listOf(
                InstrumentAction(stringResource(R.string.lockdown_hint_open), onOpenSettings, tag = "home_lockdown_settings"),
                InstrumentAction(stringResource(R.string.dismiss), onDismiss, tag = "home_lockdown_dismiss"),
            )
        )
    }
}

@Composable
private fun NotificationHintCard(onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    PanelCard {
        Text(stringResource(R.string.notification_hint_body), style = MaterialTheme.typography.bodyMedium)
        InstrumentActions(
            listOf(
                InstrumentAction(stringResource(R.string.notification_hint_open), onOpenSettings, tag = "home_notifications_settings"),
                InstrumentAction(stringResource(R.string.dismiss), onDismiss, tag = "home_notifications_dismiss"),
            )
        )
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    openSystemSettings(
        context, intent,
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
    )
}

private fun openVpnSettings(context: Context) {
    openSystemSettings(
        context, Intent(Settings.ACTION_VPN_SETTINGS),
        Intent(Settings.ACTION_WIRELESS_SETTINGS)
    )
}

private fun openSystemSettings(context: Context, vararg screens: Intent) {
    for (screen in screens) {
        try {
            context.startActivity(screen)
            return
        } catch (_: ActivityNotFoundException) {
            // Some devices provide only the parent page.
        } catch (_: SecurityException) {
            // A restricted profile may still have access to the parent page.
        }
    }
    Toast.makeText(context, R.string.home_system_settings_unavailable, Toast.LENGTH_LONG).show()
}

@Composable
internal fun ProxyAddressRow(access: LocalProxyAccess?) {
    if (access == null) return
    val context = LocalContext.current
    RunningProxyPanel(access) { context.copyUserText(it) }
}

@Composable
internal fun HomeActivationDialogs(state: HomeUiState, onIntent: (HomeIntent) -> Unit) {
    val review = state.review ?: return
    val target = review.target
    val names = rememberLibraryLabels(state.profiles, state.groups)
    val dismiss = { onIntent(HomeIntent.AnswerReview(review, false)) }
    val confirm = { onIntent(HomeIntent.AnswerReview(review, true)) }
    if (review.purpose == HomeReview.Purpose.SWITCH &&
        !target.current(state.intentEpoch, state.snapshot, state.settings, state.inventory)
    ) {
        SourceChangeExpired(dismiss)
        return
    }
    when (review.purpose) {
        HomeReview.Purpose.START -> LaunchModeDialog(
            names.profiles[target.profile.id] ?: target.profile.name, names.folders[target.folder?.id],
            target.mode, target.source.boost,
            dismiss, confirm, modifier = Modifier.testTag("folder_start_mode"),
        )
        HomeReview.Purpose.MODE -> ModeChangeDialog(target.mode == RunMode.PROXY, dismiss, confirm)
        HomeReview.Purpose.SWITCH -> InstrumentDialog(
            onDismissRequest = dismiss, modifier = Modifier.testTag("source_change_dialog"),
            title = { Text(stringResource(R.string.switch_title)) },
            scroll = rememberScrollState(), text = {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    val current = state.profiles.firstOrNull { it.id == review.installed?.member }
                    SourceChange(
                        current?.let { names.sourceCaption(it.id, it.name, review.installed?.folder) },
                        names.sourceCaption(target.profile.id, target.profile.name, target.folder?.id),
                        target.mode == RunMode.PROXY, target.source.boost, state.snapshot.mode,
                    )
                }
            },
            confirmButton = {
                SpringCommand(
                    stringResource(R.string.cancel), stringResource(R.string.switch_confirm),
                    true, dismiss, confirm
                )
            },
        )
    }
}

@Composable
private fun ObserveConnectionFeedback(state: ConnectionState) {
    val view = LocalView.current
    LaunchedEffect(state) {
        when (state) {
            ConnectionState.CONNECTED -> haptic(view, success = true)
            ConnectionState.FAILED -> haptic(view, success = false)
            ConnectionState.DISCONNECTED,
            ConnectionState.CONNECTING,
            ConnectionState.RECONNECTING,
            -> Unit
        }
    }
}

@Composable
private fun KeepAwakeWhileConnecting(connecting: Boolean) {
    val view = LocalView.current
    DisposableEffect(connecting) {
        view.keepScreenOn = connecting
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun ExitSessionDialog(mode: RunMode, onStay: () -> Unit, onExit: () -> Unit) {
    val activity = LocalActivity.current
    InstrumentDialog(
        onDismissRequest = onStay,
        title = { Text(stringResource(R.string.confirm_exit_title)) },
        scroll = rememberScrollState(), text = {
            Text(
                stringResource(if (mode == RunMode.PROXY) R.string.confirm_background_proxy else R.string.confirm_exit_body),
                Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            InstrumentAuxKey(
                onClick = {
                    onExit()
                    activity?.moveTaskToBack(true)
                },
            ) { Text(stringResource(R.string.exit_app)) }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = onStay) { Text(stringResource(R.string.stay)) }
        },
    )
}

private fun isConnecting(state: ConnectionState): Boolean =
    state == ConnectionState.CONNECTING || state == ConnectionState.RECONNECTING

private fun haptic(view: View, success: Boolean) {
    val resolved =
        if (Build.VERSION.SDK_INT >= 30) {
            if (success) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
    view.performHapticFeedback(resolved)
}

internal fun failoverBoundary(mode: RunMode, lockdown: AndroidVpnLockdown): TrafficBoundary = when {
    mode == RunMode.PROXY -> TrafficBoundary.PROXY
    lockdown == AndroidVpnLockdown.ENABLED -> TrafficBoundary.ANDROID_ON
    lockdown == AndroidVpnLockdown.DISABLED -> TrafficBoundary.ANDROID_OFF
    else -> TrafficBoundary.ANDROID_UNKNOWN
}

@Composable
private fun FailoverReportCard(
    report: FailoverReport,
    groupName: String?,
    boundary: TrafficBoundary,
    onOtherFolder: () -> Unit,
    onTurnOff: () -> Unit,
) {
    val proxy = boundary == TrafficBoundary.PROXY
    FailoverPanel(report.copy(groupName = groupName), boundary) {
        InstrumentKey(onClick = onOtherFolder, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.failover_other_folder))
        }
        InstrumentKey(onClick = onTurnOff, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (proxy) R.string.failover_turn_off_proxy else R.string.failover_turn_off))
        }
        if (!proxy) {
            Text(
                stringResource(R.string.failover_turn_off_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Mockup 10: a rule condition this platform cannot check is shown, not silently ignored. */
@Composable
private fun SkippedConditionsCard(rules: List<String>) {
    PanelCard(modifier = Modifier.testTag("skipped_conditions")) {
        Text(stringResource(R.string.skipped_conditions_title), style = MaterialTheme.typography.titleSmall)
        rules.take(5).forEach { title ->
            Text(stringResource(R.string.skipped_condition_android, title), style = MaterialTheme.typography.bodySmall)
        }
        if (rules.size > 5) Text("+${rules.size - 5}", style = MaterialTheme.typography.bodySmall)
        Text(
            stringResource(R.string.skipped_conditions_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ProxyModeNote() {
    // In a quiet card, as on Windows: a bare line under the config looked like part of the config line.
    Surface(
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(R.string.home_proxy_mode_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("home_proxy_note"),
        )
    }
}
