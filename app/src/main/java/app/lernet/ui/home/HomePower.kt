package app.lernet.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.config.model.LibraryLabels
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.HomeWords
import app.lernet.ui.controls.BoostLaunch
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.CassetteReading
import app.lernet.ui.controls.ConnectionPathStrip
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.ExpertControlPanel
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.controls.homeBoostSlot
import app.lernet.ui.controls.rememberCassetteInspection
import app.lernet.ui.controls.reserveWaitHint
import app.lernet.ui.controls.sessionMeterSlot
import app.lernet.ui.nav.LocalOpenInspector
import app.lernet.ui.status.silenceTitle

@Composable
internal fun HomeDisplay.rememberAttentionLink(): ConsoleLink? = when {
    expertControl != null -> null
    vpn == VpnStatus.FAILED -> remember { ConsoleLink.Problem() }
    attempts != null -> null
    partial -> remember { ConsoleLink.Delayed() }
    vpn == VpnStatus.ONLINE && snapshot.banner != null -> remember { ConsoleLink.Reserve() }
    else -> null
}

@Composable
internal fun HomeDisplay.HomePower(
    navigation: HomeNavigation,
    readings: HomeReadings,
    onIntent: (HomeIntent) -> Unit,
    stop: () -> Unit,
    link: ConsoleLink?,
) {
    val names = rememberLibraryLabels(state.profiles, state.groups)
    val boost = rememberBoostControl(names, readings.boostRuntime, onIntent)
    val source = rememberSource(names, navigation.library)
    val meter = sessionMeterSlot(readings.sessionTrail, navigation.onOpenDiag, navigation.onJournalAt)
    if (expertControl != null) {
        ExpertControlPanel(expertControl, sourceControl = boost, source = source)
    } else {
        ConnectionHero(
            HeroReading(
                vpn,
                status = vpn.scheduledTitle(readings.pathReading),
                runningSinceEpochMs = snapshot.runningSinceEpochMs.takeIf { snapshot.state == ConnectionState.CONNECTED },
                connectionHint = connectionHint(readings.pathReading),
                link = link,
                delayed = partial,
            ),
            enabled = vpn.action != VpnAction.WAIT && (state.activeProfile != null || vpn.action == VpnAction.DISCONNECT),
            onToggle = { if (vpn.action == VpnAction.DISCONNECT) stop() else onIntent(HomeIntent.ToggleConnect) },
            // Holding and failure each have a dedicated action next to their explanation.
            showAction = attempts == null && vpn != VpnStatus.FAILED && vpn != VpnStatus.STOPPING,
            meter = meter,
            sourceControl = boost,
            source = source,
        )
    }
}

@Composable
private fun HomeDisplay.rememberBoostControl(
    names: LibraryLabels,
    boostRuntime: BoostRuntime?,
    onIntent: (HomeIntent) -> Unit,
): (@Composable (Modifier) -> Unit)? = selectedFolder?.let { folder ->
    val members = remember(names, folder.profileIds) {
        folder.profileIds.mapNotNull { id -> names.profiles[id]?.let { id to it } }
    }
    homeBoostSlot(
        FolderSource(
            names.folders.getValue(folder.id),
            members = members,
            initial = folder.connection,
            autoSwap = folder.autoFailover,
        ),
        folder.id,
        BoostSession(
            folder.id, vpn, expertControl != null,
            BoostLaunch(snapshot.counterGeneration, state.intentEpoch),
            remember(state.profiles) { SavedBoostExits.from(state.profiles) }
        ),
        boostRuntime,
    ) { swap, policy, reconnect ->
        onIntent(HomeIntent.SetFolderConnection(state, folder.id, swap, policy, reconnect))
        true
    }
}

@Composable
private fun HomeDisplay.rememberSource(names: LibraryLabels, library: HomeLibraryNavigation): @Composable () -> Unit {
    val onOpenConfig = library.onOpenConfig
    val onOpenRoutes = library.onOpenRoutes
    val inspection = if (cassette != null && onOpenConfig != null) {
        rememberCassetteInspection(
            selectedFolder?.id, if (expertControl == null) vpn.text else "Обычный режим · не запущен",
            if (owner != null && onOpenRoutes != null) ({ onOpenRoutes(owner) }) else null,
            { onOpenConfig(cassette.id) }, configName = names.profiles[cassette.id] ?: cassette.name, configId = cassette.id,
        )
    } else {
        null
    }
    return {
        val group = selectedFolder ?: state.groups.firstOrNull { cassette?.id in it.profileIds }
        ProfileLine(
            MountedProfile(
                names.folders[selectedFolder?.id] ?: names.profiles[cassette?.id] ?: cassette?.name,
                group = group,
                empty = state.profiles.isEmpty(),
                proxyMode = liveMode == RunMode.PROXY,
                sourceId = selectedFolder?.let { "folder/${it.id}" } ?: "profile/${cassette?.id.orEmpty()}",
                folderSource = selectedFolder != null,
                assignedCountry = cassette?.let { group?.connection?.countries?.get(it.id) },
                outboundJson = cassette?.selectedOutbound()?.singBoxJson,
                folderName = names.folders[group?.id],
            ),
            onChange = library.onChooseSource.takeIf { expertControl == null },
            reading = CassetteReading(
                latencyMs = path.serverMs.takeIf { expertControl == null },
                activeExit = path.session?.activeProfileId?.takeUnless { expertControl != null || snapshot.waitingForNetwork }
                    ?.let(names.profiles::get),
                verified = expertControl == null && path.session?.vpnStatus == VpnStatus.ONLINE,
            ),
            inspection = inspection,
        )
    }
}

@Composable
private fun HomeDisplay.connectionHint(pathReading: PathReading?): String? = when (vpn) {
    VpnStatus.RESERVE_WAIT -> reserveWaitHint(vpn, snapshot.reserveNotBeforeMs) ?: vpn.consoleHint()
    VpnStatus.FAILED -> snapshot.cause?.titleRu()
    VpnStatus.CHECKING, VpnStatus.RETRYING -> vpn.consoleHint(reading = pathReading)
    VpnStatus.WAITING_NETWORK, VpnStatus.ALL_SILENT, VpnStatus.JAMMED ->
        vpn.consoleHint(
            snapshot.nextCheckAtMs?.let { at ->
                RecheckJitter.label((at - System.currentTimeMillis()).coerceAtLeast(0L))
            }
        )
    VpnStatus.ONLINE -> onlineHint()
    else -> null
}

@Composable
private fun HomeDisplay.onlineHint(): String? = when {
    waits != null -> stringResource(R.string.channel_wait_count, waits.delayed, waits.active)
    partial -> silenceTitle(ChannelHealth.PIPE_SILENT, snapshot.pipeSilentCount, snapshot.pipeTunnelCount)
    snapshot.banner != null -> HomeWords.RESERVE_ACTIVE
    liveMode == RunMode.PROXY -> "Прокси отвечает"
    else -> null
}

@Composable
internal fun HomeDisplay.HomePath(navigation: HomeNavigation) {
    val onOpenRoutes = navigation.library.onOpenRoutes
    val onOpenNetwork = navigation.onOpenNetwork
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
}
