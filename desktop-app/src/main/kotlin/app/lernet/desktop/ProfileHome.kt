@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DnsPolicy
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.ConnectionPathStrip
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.ExpertControlPanel
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.HomeConsoleHeading
import app.lernet.ui.controls.HomeTracePanel
import app.lernet.ui.controls.ProfileDnsPanel
import app.lernet.ui.controls.RunningProxyKey
import app.lernet.ui.controls.confirmedSessionStop

internal class HomeConnection(
    val saved: StoredState,
    val tunnel: TunnelSnapshot,
    val vpn: VpnStatus,
    val probes: Map<String, ProbeResult>,
    val tunnelLatencyMs: Long?,
    val trace: TraceSnapshot,
    val runningProfileId: String? = null,
    val expertControl: ExpertControl? = null,
)

internal class HomeEvidence(
    val localProxy: LocalProxyAccess?,
    val tried: FailoverReport?,
    val diagnostics: CoreDiagnostics,
    val detail: String? = null,
    val connectionError: ConnectionError? = null,
    val reserveNotBeforeMs: Long? = null,
    val replacement: DesktopReplacement? = null,
)

internal class HomeCommands(
    val onOpenRules: (String) -> Unit,
    val onOpenTrace: (() -> Unit)? = null,
    val onNetworkReport: (() -> Unit)? = null,
    val onInspectPath: (() -> Unit)? = null,
    val onJournal: (() -> Unit)? = null,
    val onJournalAt: ((Long) -> Unit)? = null,
    val onOpenConfig: ((String) -> Unit)? = null,
    val onCheckSite: (() -> Unit)? = null,
)

internal class HomeLibraryActions(
    val onImport: (String?) -> Unit,
    val onFirstImport: ((String) -> Unit)? = null,
    val onFirstFolder: ((String) -> Unit)? = null,
    val onRestore: (() -> Unit)? = null,
    val onOpenLibrary: ((FocusRequester) -> Unit)? = null,
    val dockTarget: Boolean = false,
    val onDockBounds: (Rect?) -> Unit = {},
    val reducedMotion: Boolean = false,
)

internal class HomeSessionReadings(
    val pathReading: PathReading?,
    val sessionTrail: SessionTrail,
    val dismissReplacement: (DesktopReplacement) -> Unit,
)

@Composable
internal fun homeSessionReadings(
    controller: DesktopController,
    pathReading: PathReading? = controller.pathReading.collectAsState().value,
    sessionTrail: SessionTrail = controller.trafficLog.sessionTrail,
    dismissReplacement: (DesktopReplacement) -> Unit = controller::dismissReplacement,
) = HomeSessionReadings(pathReading, sessionTrail, dismissReplacement)

@Composable
internal fun ProfileHome(
    controller: DesktopController,
    connection: HomeConnection,
    evidence: HomeEvidence,
    navigation: HomeCommands,
    library: HomeLibraryActions,
    cassetteFocus: FocusRequester = remember { FocusRequester() },
    session: HomeSessionReadings = homeSessionReadings(controller),
) {
    val selected = connection.saved.profiles.firstOrNull { it.id == connection.saved.selectedProfileId }
    if (selected == null) {
        FirstProfile(connection.saved, controller, library, connection.expertControl)
        return
    }
    val saved = connection.saved
    val names = remember(saved.profiles, saved.groups) { saved.libraryLabels() }
    val home = DesktopHome(controller, connection, evidence, navigation, library, session, selected, names)
    home.Dashboard(cassetteFocus)
}

@Composable
private fun FirstProfile(
    saved: StoredState,
    controller: DesktopController,
    library: HomeLibraryActions,
    expertControl: ExpertControl?,
) {
    val folder = saved.groups.firstOrNull { it.id == saved.selectedFolderId && it.subscriptionUrl == null }
        ?: saved.groups.singleOrNull { it.subscriptionUrl == null }
    FirstProfilePanel(
        library.onFirstImport ?: { library.onImport(folder?.id) },
        library.onFirstFolder ?: {
            controller.library.addGroup(it)
            Unit
        },
        library.onRestore ?: {
            chooseTransferFile(controller::showMessage)?.let(controller.archives::importFrom)
            Unit
        },
        folderName = folder?.name, leading = { if (expertControl != null) ExpertControlPanel(expertControl) },
        fileSlot = { receive -> FirstDesktopFile(receive) }
    )
}

@Composable
private fun DesktopHome.Dashboard(cassetteFocus: FocusRequester) {
    val traceHost = remember(saved, active, runningProfileId, tunnel.attemptId) {
        controller.liveSession.traceHost(saved, runningProfileId.takeIf { active })
    }
    val stop = stopCommand()
    val link = attentionLink()
    val traceAnchor = remember { BringIntoViewRequester() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 826.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            HomeConsoleHeading("Пульт", traceAnchor.takeIf { traceHost.isNotBlank() }, navigation.onCheckSite)
            Power(link, stop, cassetteFocus)
            if (expertControl == null) PathStrip()
            Attention(link, stop)
            if (expertControl == null && proxyMode && tunnel.status == TunnelStatus.RUNNING && evidence.localProxy != null) {
                RunningProxyKey(evidence.localProxy, LocalUserCopy.current)
            }
            if (traceHost.isNotBlank()) {
                HomeTracePanel(navigation.onOpenTrace, traceAnchor) {
                    HopJourney(connection.trace.forHost(traceHost), traceHost, controller.tracer::cancel) {
                        controller.traceServer(traceHost)
                    }
                }
            }
            ProfileDnsPanel(
                member.dnsJson, member.selectedOutbound?.tag ?: "proxy",
                DnsPolicy.fromStorage(member.dnsPolicy.takeUnless { it == "SYSTEM" } ?: saved.defaultDnsPolicy),
                saved.directDnsServer
            )
            // While LerNET holds the tunnel the report says what was tried; the checks would only repeat it.
            if (expertControl == null && !holding) HomeLinkPanel()
        }
    }
}

@Composable
private fun DesktopHome.stopCommand(): () -> Unit = confirmedSessionStop(vpn, tunnel.attemptId, proxyMode) {
    if (vpn != VpnStatus.ONLINE) {
        controller.disconnect()
    } else if (!controller.disconnectIfCurrent(tunnel.attemptId)) {
        controller.showMessage("Сеанс изменился. Если хотите остановить текущее подключение, снова нажмите кнопку питания.")
    }
}

@Composable
private fun DesktopHome.attentionLink(): ConsoleLink? = when {
    expertControl != null -> null
    failed && !active && !holding -> remember { ConsoleLink.Problem() }
    evidence.tried == null && vpn == VpnStatus.ONLINE && changed != null && evidence.detail.isNullOrBlank() ->
        remember { ConsoleLink.Reserve() }
    else -> null
}

@Composable
private fun DesktopHome.PathStrip() {
    ConnectionPathStrip(
        network = if (vpn == VpnStatus.WAITING_NETWORK) "Нет связи" else "Исходная",
        scheme = group?.name ?: "Конфига",
        exit = vpn.exitLabel(proxyMode),
        openNetwork = navigation.onNetworkReport,
        openScheme = { navigation.onOpenRules(routeOwner(selected)) },
        openExit = navigation.onInspectPath,
    )
}
