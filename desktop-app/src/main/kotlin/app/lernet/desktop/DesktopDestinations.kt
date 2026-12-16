package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.VpnAction
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.SiteCheckNavigation
import app.lernet.ui.controls.SiteCheckSource
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.controls.connectionNetworkInventory

@Composable
internal fun DesktopPage.Destination(dockLibrary: Boolean, dockInspector: Boolean) {
    with(state) {
        // Keep a dirty editor mounted when the adjacent shelf removes its source. Its save will
        // compare against current storage and can never recreate a deleted cassette.
        val opened = remember(editorId) { ui.saved.profiles.firstOrNull { it.id == editorId } }
        val editing = ui.saved.profiles.firstOrNull { it.id == editorId } ?: opened
        if (editing != null) {
            key(editing.id) {
                DesktopProfileEditor(
                    editing,
                    ui.saved,
                    controller,
                    DesktopProfileActions(
                        onClose = {
                            editorId = null
                            editorDirty = false
                        },
                        onOpenCopy = { id ->
                            if (editorId == editing.id && !editorDirty) editorId = id
                        },
                        onDirty = { editorDirty = it },
                    ),
                    embedded = true,
                )
            }
        } else {
            SelectedTab(dockLibrary, dockInspector)
        }
    }
}

@Composable
private fun DesktopPage.SelectedTab(dockLibrary: Boolean, dockInspector: Boolean) {
    with(state) {
        when (tab) {
            Tab.PROFILES -> Home(dockLibrary, dockInspector)
            Tab.NETWORK -> DesktopNetworkWorkspace(controller)
            Tab.ROUTES -> DesktopRoutes(ui.saved, controller, routeOwnerId) { owner, count, dirty ->
                shownRoutes = if (owner == null) {
                    emptyList()
                } else {
                    listOf(
                        InspectorReading("Схема", owner),
                        InspectorReading(if (dirty) "Правил в черновике" else "Правил в схеме", count.toString()),
                    )
                }
            }
            Tab.DIAGNOSTICS -> Journal()
            Tab.TRACE -> DesktopTracePage(
                controller.liveSession.traceHost(
                    ui.saved,
                    runningId.takeIf { ui.vpnStatus(tunnel).action != VpnAction.CONNECT }
                ),
                readings.trace, traceWorkspace, controller::traceServer, controller.tracer::cancel,
                onBack = { tab = beforeTrace },
                onJournal = { tab = Tab.DIAGNOSTICS }
            )
            Tab.SITE -> Site()
            Tab.SETTINGS -> Settings(
                ui.saved,
                controller,
                DesktopSettingActions(
                    navigation.onRequestElevation,
                    onOpenNetwork = navigation.onOpenNetwork,
                    onContext = { settingContext = it },
                ),
                localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                locked = ui.busy || tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RECONNECTING),
            )
        }
    }
}

@Composable
private fun DesktopPage.Home(dockLibrary: Boolean, dockInspector: Boolean) {
    val mainFocus = LocalFocusManager.current
    val trace = readings.trace
    val diagnostics = readings.diagnostics
    with(state) {
        with(panels) {
            ProfileHome(
                controller,
                HomeConnection(
                    ui.saved,
                    tunnel = tunnel,
                    vpn = ui.vpnStatus(tunnel),
                    probes = ui.probes,
                    tunnelLatencyMs = ui.tunnelLatencyMs,
                    trace = trace,
                    runningProfileId = runningId,
                    expertControl = appearance.expertControl,
                ),
                evidence = HomeEvidence(
                    localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                    tried = ui.tried.takeIf { holding },
                    diagnostics = diagnostics,
                    detail = homeDetail(ui, tunnel, holding),
                    connectionError = ui.connectionError,
                    reserveNotBeforeMs = ui.reserveNotBeforeMs,
                    replacement = ui.replacement,
                ),
                navigation = homeCommands(dockInspector),
                library = HomeLibraryActions(
                    onImport = { groupId -> commands.openImport(groupId) },
                    onFirstImport = { raw ->
                        val group =
                            ui.saved.groups.firstOrNull {
                                it.id == ui.saved.selectedFolderId &&
                                    it.subscriptionUrl == null
                            }
                                ?: ui.saved.groups.singleOrNull { it.subscriptionUrl == null }
                        commands.openImport(group?.id, raw)
                    },
                    onFirstFolder = { controller.library.addGroup(it) },
                    onRestore = { chooseTransferFile(controller::showMessage)?.let(controller.archives::importFrom) },
                    onOpenLibrary = { caller ->
                        pickerCaller = caller
                        mainFocus.clearFocus(force = true)
                        choosingCassette = true
                        if (!dockLibrary) libraryOpen = true
                    },
                    dockTarget = dockTarget,
                    onDockBounds = { dockBounds = it },
                    reducedMotion = appearance.reducedMotion,
                ),
                cassetteFocus = cassetteFocus,
            )
        }
    }
}

private fun DesktopPage.homeCommands(dockInspector: Boolean): HomeCommands = with(state) {
    HomeCommands(
        onOpenRules = { owner ->
            routeOwnerId = owner
            tab = Tab.ROUTES
        },
        onOpenTrace = state::openTrace,
        onNetworkReport = { tab = Tab.NETWORK },
        onInspectPath = {
            panels.paneSettings.inspectorHidden = false
            if (!dockInspector) panels.inspectorOpen = true
        },
        onJournal = { openJournal(null) },
        onJournalAt = { openJournal(it) },
        onOpenConfig = { profile ->
            navigate {
                editorId = profile
                tab = Tab.PROFILES
            }
        },
        onCheckSite = { openSite() },
    )
}

@Composable
private fun DesktopPage.Journal() {
    with(state) {
        val diagnostics = readings.diagnostics
        val connectionHistory = readings.connectionHistory
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (journalTape.position == null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    InstrumentAuxKey(state::openTrace, Modifier.testTag("diagnostics_trace")) { Text("Трасса") }
                    InstrumentAuxKey({
                        tab = Tab.NETWORK
                    }, Modifier.testTag("diagnostics_network")) { Text("Сеть устройства") }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                siteNavigationState.SaveableStateProvider("journal") {
                    Diagnostics(
                        tunnel, diagnostics, connectionHistory, controller, onCheckSite = { openSite(it) },
                        deck = journalTape
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopPage.Site() {
    with(state) {
        val diagnostics = readings.diagnostics
        val connectionHistory = readings.connectionHistory
        val sitePreview = preview?.site
        val underlay by rememberUpdatedState(
            if (sitePreview == null) {
                connectionNetworkInventory().current.takeIf {
                    it.transport.isNotBlank()
                }
            } else {
                null
            },
        )
        val recent =
            sitePreview?.recent ?: remember(diagnostics.connections, connectionHistory, tunnel.attemptId) {
                val labels = controller.sites.exitNames()
                (diagnostics.connections + connectionHistory).distinctBy { it.id }.mapNotNull {
                    it.siteObservation()?.let { entry -> labels?.apply(entry) ?: entry }
                }
            }
        val owner = ui.saved.profiles.firstOrNull { it.id == runningId }?.let { profile ->
            profile.groupId?.let { "grp_$it" } ?: profile.id
        }
        SiteCheckWorkspace(
            null,
            recent,
            SiteCheckSource(
                readContext = { sitePreview?.session?.context ?: controller.sites.context(underlay) },
                readSession = { sitePreview?.session ?: controller.sites.probe { underlay } },
                sourceVersion = ui.saved,
            ),
            SiteCheckNavigation(
                onBack = { tab = beforeSite },
                onOpenJournal = { tab = Tab.DIAGNOSTICS },
                onOpenRules = owner?.let { routeOwner ->
                    {
                        routeOwnerId = routeOwner
                        tab = Tab.ROUTES
                    }
                },
            ),
            reserveDrop = panels.siteDrop,
            retainedCheck = siteCheck,
        )
    }
}
