package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.SiteCheckSession
import app.lernet.engine.site.SiteObservation
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.WorkspaceSectionKeys
import app.lernet.ui.controls.instrumentDesk

/** Fixed state for screenshot tests: [page] is a page name (PROFILES, ROUTES, DIAGNOSTICS, SETTINGS). */
internal data class DesktopScreenPreview(
    val tunnel: TunnelSnapshot? = null,
    val ui: ((DesktopUiState) -> DesktopUiState)? = null,
    val page: String? = null,
    val runningProfileId: String? = null,
    val site: DesktopSitePreview? = null,
)
internal data class DesktopSitePreview(
    val session: SiteCheckSession,
    val recent: List<SiteObservation>
)

internal class DesktopNavigation(
    val onRequestElevation: () -> Unit,
    val onOpenNetwork: () -> Unit,
    val homeRequest: Int = 0,
    val onHomeShown: (Boolean) -> Unit = {},
    val onReviewExpert: (() -> Unit)? = null,
)

internal class DesktopAppearance(
    val reducedMotion: Boolean = false,
    val showSidebarBrand: Boolean = true,
    val expertControl: ExpertControl? = null,
    val topChrome: @Composable () -> Unit = { DesktopModeTabs(false, {}) },
)

internal class PageReadings(
    val diagnostics: CoreDiagnostics,
    val connectionHistory: List<LiveConnection>,
    val trace: TraceSnapshot,
)

internal class DesktopPage(
    val controller: DesktopController,
    val ui: DesktopUiState,
    val tunnel: TunnelSnapshot,
    val readings: PageReadings,
    val preview: DesktopScreenPreview?,
    val navigation: DesktopNavigation,
    val appearance: DesktopAppearance,
    val state: DesktopPageState,
    val panels: DesktopPanels,
) {
    val holding =
        ui.tried != null && tunnel.status != TunnelStatus.STOPPED && ui.vpnStatus(tunnel) != VpnStatus.RESERVE_WAIT
    val runningId = if (preview == null) controller.liveSession.runningProfileId() else preview.runningProfileId
    val expertControl get() = appearance.expertControl
}

@Composable
internal fun DesktopScreen(
    controller: DesktopController,
    navigation: DesktopNavigation,
    preview: DesktopScreenPreview? = null,
    shelfView: DesktopShelfView = remember { DesktopShelfView() },
    appearance: DesktopAppearance = DesktopAppearance(),
) {
    val liveUi by controller.state.collectAsState()
    val liveTunnel by controller.tunnel.state.collectAsState()
    // Screenshot tests show every state without starting a real core; the app itself never passes a preview.
    val ui = preview?.ui?.invoke(liveUi) ?: liveUi
    val tunnel = preview?.tunnel ?: liveTunnel
    val diagnostics by controller.trafficLog.diagnostics.collectAsState()
    val connectionHistory by controller.trafficLog.history.collectAsState()
    val trace by controller.tracer.state.collectAsState()
    val state = rememberDesktopPageState(controller, preview)
    val panels = rememberDesktopPanels(shelfView)
    val page = DesktopPage(
        controller, ui, tunnel, PageReadings(diagnostics, connectionHistory, trace), preview, navigation, appearance, state, panels,
    )
    page.ObserveNavigation()
    panels.RestoreFocus(state.tab, state.editorId, appearance.expertControl)
    page.Workspace()
    state.LeaveEditorDialog()
    state.commands.Dialogs(controller, ui.saved)
}

@Composable
private fun DesktopPage.ObserveNavigation() {
    with(state) {
        LaunchedEffect(navigation.homeRequest) { if (navigation.homeRequest > 0) navigate { tab = Tab.PROFILES } }
        LaunchedEffect(tab) { navigation.onHomeShown(tab == Tab.PROFILES) }
        val selectedId = ui.saved.selectedProfileId
        LaunchedEffect(tab, selectedId, preview == null) {
            if (preview == null && tab == Tab.PROFILES && selectedId != null) controller.probes.check(listOf(selectedId))
        }
    }
}

@Composable
private fun DesktopPageState.LeaveEditorDialog() {
    leaveEditor?.let { leave ->
        InstrumentDialog(
            { leaveEditor = null }, title = { Text("Выйти из редактора?") },
            scroll = rememberScrollState(),
            text = { Text("Изменения профиля ещё не сохранены.") },
            confirmButton = {
                InstrumentCommand({
                    leaveEditor = null
                    leave()
                }) { Text("Выйти") }
            },
            dismissButton = { InstrumentAuxKey({ leaveEditor = null }) { Text("Продолжить правку") } }
        )
    }
}

@Composable
private fun DesktopPage.Workspace() {
    with(panels) {
        CompositionLocalProvider(LocalDesktopInspector provides inspectorHost.takeIf { ui.saved.profiles.isNotEmpty() }) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val showInspector = ui.saved.profiles.isNotEmpty()
                val panes = DesktopPaneWidths(maxWidth, paneSettings)
                val dockInspector = showInspector && panes.dockInspector
                val dockLibrary = panes.dockLibrary
                val library: @Composable () -> Unit = { Library(panes) }
                Row(Modifier.fillMaxSize().background(background)) {
                    if (dockLibrary) {
                        library()
                        PaneGrip(true, panes)
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().instrumentDesk()) {
                        Header(panes, showInspector, dockLibrary, dockInspector)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            Column(Modifier.fillMaxSize().padding(panes.contentPadding)) {
                                Destination(dockLibrary, dockInspector)
                            }
                            DesktopNotices(!dockLibrary && !libraryOpen, Modifier.align(Alignment.BottomCenter))
                        }
                        SectionKeys()
                    }
                    if (showInspector) Inspector(panes, dockInspector)
                }
                if (!dockLibrary && libraryOpen) {
                    DesktopSideSheet(
                        true, {
                            libraryOpen = false
                            choosingCassette = false
                        }, panes.library,
                        title = if (choosingCassette) null else "Библиотека", content = library
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopPage.Header(panes: DesktopPaneWidths, showInspector: Boolean, dockLibrary: Boolean, dockInspector: Boolean) {
    with(panels) {
        CompositionLocalProvider(
            LocalDesktopHeaderActions provides DesktopHeaderActions(
                library = {
                    choosingCassette = false
                    if (panes.canDockLibrary) paneSettings.libraryHidden = dockLibrary else libraryOpen = true
                },
                inspector = if (showInspector) {
                    (
                        { if (panes.canDockInspector) paneSettings.inspectorHidden = dockInspector else inspectorOpen = true }
                        )
                } else {
                    null
                },
                libraryDocked = dockLibrary, inspectorDocked = dockInspector,
                settings = { state.navigate { state.tab = Tab.SETTINGS } },
            ),
            content = appearance.topChrome
        )
    }
}

@Composable
private fun DesktopPage.Library(panes: DesktopPaneWidths) {
    with(panels) {
        with(state) {
            DesktopWorkspaceSidebar(width = panes.library, showBrand = appearance.showSidebarBrand) {
                ConfigList(
                    DesktopShelfSource(ui.saved, tunnel = tunnel, probes = ui.probes),
                    controller,
                    commands = ShelfCommands(
                        onImport = { groupId -> commands.openImport(groupId) },
                        onGroupRoutes = { groupId ->
                            libraryOpen = false
                            navigate {
                                routeOwnerId = "grp_$groupId"
                                tab = Tab.ROUTES
                            }
                        },
                        onExportGroup = commands::exportGroup,
                        onSelect = { choice ->
                            libraryOpen = false
                            choosingCassette = false
                            navigate {
                                controller.choices.select(choice)
                                tab = Tab.PROFILES
                            }
                        },
                        onProfileRoutes = { id ->
                            libraryOpen = false
                            navigate {
                                routeOwnerId = id
                                tab = Tab.ROUTES
                            }
                        },
                        onEditor = { profile ->
                            libraryOpen = false
                            navigate {
                                editorId = profile.id
                                tab = Tab.PROFILES
                            }
                        },
                    ),
                    interaction = ShelfInteraction(
                        compact = true,
                        expertActive = appearance.expertControl != null,
                        choosing = choosingCassette && appearance.expertControl == null,
                        onEndSelection = {
                            choosingCassette = false
                            libraryOpen = false
                        },
                    ),
                    drop = ShelfDrop(
                        dockBounds = { dockBounds.takeIf { appearance.expertControl == null && tab == Tab.PROFILES && editorId == null } },
                        onDockHover = { dockTarget = it },
                        siteDrop = siteDrop.takeIf { tab == Tab.SITE },
                    ),
                    shelfView = shelfView,
                ) {
                    commands.CreateKey(controller)
                }
            }
        }
    }
}

@Composable
private fun DesktopPage.SectionKeys() {
    with(state) {
        val primary = listOf(Tab.PROFILES, Tab.ROUTES, Tab.DIAGNOSTICS)
        val active = when (tab) {
            Tab.NETWORK, Tab.TRACE -> Tab.DIAGNOSTICS
            Tab.SITE -> beforeSite
            else -> tab
        }
        WorkspaceSectionKeys(
            primary,
            active,
            { it.label },
            { next -> navigate { tab = next } },
            options = TabOptions(
                glyph = {
                    when (it) {
                        Tab.PROFILES -> KeyGlyph.Deck
                        Tab.ROUTES -> KeyGlyph.Branch
                        else -> KeyGlyph.Pulse
                    }
                },
                tag = { "top_${it.name.lowercase()}" },
                reactivateSelected = tab != active,
            ),
        )
    }
}
