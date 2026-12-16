package app.lernet.ui.home

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.modeSwitchOrigin
import app.lernet.engine.policy.VpnStatus
import app.lernet.log.rememberJournalExport
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.ExpertControlPanel
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.HomeConsoleHeading
import app.lernet.ui.controls.HomeTracePanel
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LaunchModeDialog
import app.lernet.ui.controls.LaunchTarget
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.ProfileDnsPanel
import app.lernet.ui.controls.RunningProxyKey
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SourceChange
import app.lernet.ui.controls.SourceChangeExpired
import app.lernet.ui.controls.SpringCommand
import app.lernet.ui.controls.confirmedSessionStop
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.sourceCaption
import app.lernet.ui.importcfg.FirstConfigFile
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.nav.WorkspaceToolbar
import app.lernet.ui.status.HopPathLine
import app.lernet.ui.theme.LerNetDimens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    state: HomeUiState,
    onIntent: (HomeIntent) -> Unit,
    navigation: HomeNavigation,
    readings: HomeReadings,
    modifier: Modifier = Modifier,
    expertControl: ExpertControl? = null,
    showCrashBanner: Boolean = true,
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
                false, navigation.library.onOpenDrawer, navigation.onOpenDiag.takeIf { state.profiles.isEmpty() },
                navigation.onOpenSettings, {}, navigation.onOpenExpert
            )
        },
    ) { padding ->
        HomeDisplay(state, expertControl).HomeBody(
            onIntent, navigation, readings, showCrashBanner, Modifier.padding(padding),
        )
    }
}

@Composable
private fun HomeDisplay.HomeBody(
    onIntent: (HomeIntent) -> Unit,
    navigation: HomeNavigation,
    readings: HomeReadings,
    showCrashBanner: Boolean,
    modifier: Modifier,
) {
    val session = snapshot.modeSwitchOrigin(state.intentEpoch)
    val stop = confirmedSessionStop(vpn, session, liveMode == RunMode.PROXY) {
        onIntent(if (vpn == VpnStatus.ONLINE) HomeIntent.StopSession(session) else HomeIntent.Disconnect)
    }
    val saveJournal = rememberJournalExport { onIntent(HomeIntent.DismissLastLogs) }
    val crash: (@Composable () -> Unit)? = if (showCrashBanner && state.offerLastLogs) {
        { LastLogsBanner({ saveJournal(true) }, { onIntent(HomeIntent.DismissLastLogs) }) }
    } else {
        null
    }
    if (firstProfile) {
        FirstProfilePanel(
            navigation.library.onFirstImport, { onIntent(HomeIntent.CreateGroup(it)) }, navigation.library.onRestore,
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
    val metrics = rememberCompactMetrics()
    val targetTrace = state.traceForConnection()
    val traceAnchor = remember { BringIntoViewRequester() }
    val link = rememberAttentionLink()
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
            navigation.onCheckSite
        )
        HomePower(navigation, readings, onIntent, stop, link)
        HomePath(navigation)
        HomeAttention(link, navigation, onIntent, stop, saveJournal, crash)
        if (showProxy) {
            val context = LocalContext.current
            state.proxyAccess?.let { access ->
                RunningProxyKey(access) { context.copyUserText(it) }
            }
        }
        targetTrace?.let { trace ->
            HomeTracePanel(navigation.onOpenTrace, traceAnchor) {
                HopPathLine(trace, readings.onRefreshHop, onCancel = readings.onCancelHop)
            }
        }
        SourceDetails()
        if (showLink) LinkCard(state, path, onIntent, readings.sessionTrail)
        JournalRow(navigation.onOpenDiag)
        if (!state.engineAvailable) EngineUnavailable()
        Spacer(Modifier.height(LerNetDimens.itemGap))
    }
}

@Composable
private fun HomeDisplay.SourceDetails() {
    cassette?.let { profile ->
        ProfileDnsPanel(
            profile.dnsJson, profile.selectedOutbound()?.tag ?: "proxy",
            profile.dnsPolicy, state.settings.engineDefaults.directDnsServer
        )
    }
}

@Composable
private fun EngineUnavailable() {
    Text(
        stringResource(R.string.engine_stub_hint),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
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
            LaunchTarget(
                names.profiles[target.profile.id] ?: target.profile.name,
                folder = names.folders[target.folder?.id],
                mode = target.mode,
                boost = target.source.boost,
            ),
            dismiss,
            confirm,
            modifier = Modifier.testTag("folder_start_mode"),
        )
        HomeReview.Purpose.MODE -> ModeChangeDialog(target.mode == RunMode.PROXY, dismiss, confirm)
        HomeReview.Purpose.SWITCH -> InstrumentDialog(
            onDismissRequest = dismiss, layout = DialogLayout(modifier = Modifier.testTag("source_change_dialog")),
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
