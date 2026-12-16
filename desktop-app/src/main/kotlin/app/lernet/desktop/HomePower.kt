package app.lernet.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.CoreFailureWords
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.UserText
import app.lernet.ui.controls.BoostLaunch
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.CassetteControls
import app.lernet.ui.controls.CassetteInspection
import app.lernet.ui.controls.CassetteReading
import app.lernet.ui.controls.CassetteSource
import app.lernet.ui.controls.ConnectionConsole
import app.lernet.ui.controls.ConnectionPowerButton
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.ConsolePower
import app.lernet.ui.controls.ConsoleReading
import app.lernet.ui.controls.ConsoleSource
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.ExpertControlPanel
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.PowerReading
import app.lernet.ui.controls.ProfileSelector
import app.lernet.ui.controls.homeBoostSlot
import app.lernet.ui.controls.orderLabel
import app.lernet.ui.controls.rememberCassetteInspection
import app.lernet.ui.controls.reserveWaitHint
import app.lernet.ui.controls.sessionElapsed
import app.lernet.ui.controls.sessionMeterSlot

@Composable
internal fun DesktopHome.Power(link: ConsoleLink?, stop: () -> Unit, cassetteFocus: FocusRequester) {
    val statusTitle = vpn.scheduledTitle(session.pathReading)
    val statusTone = vpnColor(vpn.tone)
    val boost = boostSlot()
    val inspection = navigation.onOpenConfig?.let { edit ->
        rememberCassetteInspection(
            saved.selectedFolderId,
            if (expertControl == null) vpn.text else "Обычный режим · не запущен", { navigation.onOpenRules(routeOwner(member)) },
            { edit(member.id) }, configName = names.profiles.getValue(member.id), configId = member.id
        )
    }
    val meter = sessionMeterSlot(session.sessionTrail, navigation.onJournal, navigation.onJournalAt)
    val hint = hint(statusTitle)
    val source: @Composable () -> Unit = { HomeProfileLine(cassetteFocus, inspection) }
    if (expertControl != null) {
        ExpertControlPanel(expertControl, sourceControl = boost, source = source)
    } else {
        ConnectionConsole(
            ConsoleReading(
                status = statusTitle,
                hint = hint,
                signal = statusTone,
                elapsed = sessionElapsed(
                    tunnel.runningSinceEpochMs.takeIf { tunnel.status == TunnelStatus.RUNNING }
                ),
                link = link,
            ),
            controls = ConsolePower(
                power = { diameter ->
                    ConnectionPower(vpn, statusTitle, library.reducedMotion, diameter, proxyMode) {
                        when (vpn.action) {
                            VpnAction.CONNECT -> controller.connect()
                            VpnAction.DISCONNECT -> stop()
                            VpnAction.WAIT -> Unit
                        }
                    }
                },
                actionLabel = if (holding || failed) {
                    null
                } else {
                    when (vpn.action) {
                        VpnAction.CONNECT -> "Подключить"
                        VpnAction.DISCONNECT -> "Отключить"
                        VpnAction.WAIT -> null
                    }
                },
                meter = meter,
            ),
            slot = ConsoleSource(source = source, sourceControl = boost),
        )
    }
}

@Composable
private fun DesktopHome.hint(statusTitle: String): String? {
    val hint = reserveWaitHint(vpn, evidence.reserveNotBeforeMs)
        ?: vpn.consoleHint(evidence.tried?.nextRetry.takeUnless { vpn == VpnStatus.RESERVE_WAIT }, session.pathReading)
        ?: evidence.detail?.takeIf { it.isNotBlank() && it != statusTitle && !failed }
        ?: when (vpn) {
            VpnStatus.ONLINE -> when {
                changed != null -> HomeWords.RESERVE_ACTIVE
                proxyMode -> "Прокси отвечает"
                else -> "Туннель активен"
            }
            VpnStatus.OFF -> "Кассета установлена"
            VpnStatus.FAILED -> evidence.connectionError?.message?.let { UserText.clean(it, "") }
                ?.takeIf { it.isNotBlank() } ?: CoreFailureWords.title(tunnel.message)
            else -> null
        }
    return hint
}

@Composable
private fun DesktopHome.boostSlot() =
    group?.takeIf { it.id == saved.selectedFolderId }?.let { folder ->
        val members = remember(names, folder.id) {
            saved.profiles.filter { it.groupId == folder.id }.map { it.id to names.profiles.getValue(it.id) }
        }
        homeBoostSlot(
            FolderSource(
                names.folders.getValue(folder.id),
                members = members,
                initial = folder.connection,
                autoSwap = folder.autoSwap,
            ),
            folder.id,
            BoostSession(
                folder.id, vpn, expertControl != null,
                BoostLaunch(tunnel.attemptId), rememberSavedExits(saved.profiles)
            ),
            controller.boostRuntime,
        ) { swap, policy, reconnect ->
            if (reconnect) {
                controller.choices.applyFolderConnection(folder.id, swap, policy, saved, tunnel)
            } else {
                controller.choices.setFolderConnection(folder.id, swap, policy, saved)
            }
        }
    }

@Composable
private fun DesktopHome.HomeProfileLine(focus: FocusRequester, inspection: CassetteInspection?) {
    val onOpenLibrary = library.onOpenLibrary.takeIf { expertControl == null }
    val onDockBounds = library.onDockBounds
    val dockTarget = library.dockTarget && expertControl == null
    val latencyMs = (endpoint as? EndpointObservation.Answer)?.millis.takeIf { expertControl == null }
    val activeExit = names.profiles.getValue(member.id).takeIf {
        expertControl == null && member.id == runningProfileId && vpn != VpnStatus.WAITING_NETWORK
    }
    val verified = expertControl == null && vpn == VpnStatus.ONLINE && runningProfileId == member.id
    val directory = group?.takeIf { it.id == saved.selectedFolderId }
    DisposableEffect(Unit) { onDispose { onDockBounds(null) } }
    Box {
        ProfileSelector(
            CassetteSource(
                names.folders[directory?.id] ?: names.profiles.getValue(member.id),
                subtitle = directory?.let { orderLabel(it.connection.order) }
                    ?: HomeWords.profileSubtitle(names.folders[group?.id], group?.autoSwap == true, proxyMode),
                sourceId = directory?.let { "folder/${it.id}" } ?: "profile/${member.id}",
                folder = directory != null,
                assignedCountry = group?.connection?.countries?.get(member.id),
                outboundJson = member.selectedOutbound?.singBoxJson,
                paperSubtitle = directory?.let { orderLabel(it.connection.order) }
                    ?: HomeWords.paperSubtitle(names.folders[group?.id], group?.autoSwap == true, proxyMode),
            ),
            CassetteControls(
                "Выбрать кассету",
                onChoose = onOpenLibrary?.let { open -> { open(focus) } },
                inspection = inspection,
                chooseModifier = Modifier.focusRequester(focus),
            ),
            reading = CassetteReading(latencyMs = latencyMs, activeExit = activeExit, verified = verified),
            reducedMotion = library.reducedMotion,
            modifier = Modifier.then(if (inspection == null) Modifier.focusRequester(focus) else Modifier)
                .onGloballyPositioned { onDockBounds(it.boundsInWindow()) },
            dropTarget = dockTarget,
        )
    }
}

@Composable
private fun ConnectionPower(vpn: VpnStatus, title: String, reducedMotion: Boolean, diameter: Dp, proxy: Boolean, onClick: () -> Unit) {
    ConnectionPowerButton(
        PowerReading(
            action = when (vpn.action) {
                VpnAction.DISCONNECT -> if (proxy) "Отключить прокси" else "Отключить VPN"
                VpnAction.CONNECT -> if (proxy) "Подключить прокси" else "Подключить VPN"
                VpnAction.WAIT -> VpnStatus.STOPPING.text
            },
            status = title,
            signal = vpnColor(vpn.tone),
            lit = vpn != VpnStatus.OFF,
            pending = vpn.isAwaitingResult,
        ),
        enabled = vpn.action != VpnAction.WAIT,
        diameter = diameter,
        reducedMotion = reducedMotion,
        onClick = onClick,
    )
}
