package app.lernet.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.DesktopExpertChrome
import app.lernet.desktop.expert.DesktopExpertSplash
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertLibraryActions
import app.lernet.desktop.expert.ExpertPageRequests
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.expert.rememberDesktopExpertSplash
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.LocalConnectionNetworkReader
import kotlinx.coroutines.delay

@Composable
internal fun ApplicationScope.DesktopWindows(session: DesktopWindowSession, autostart: Boolean, instance: DesktopInstance?) {
    with(session) {
        LaunchedEffect(instance) { instance?.activations?.collect { openMainWindow() } }
        val tunnel by controller.tunnel.state.collectAsState()
        val ui by controller.state.collectAsState()
        val expertUi = expert?.state?.collectAsState()?.value
        val needsReview = ui.resumeIssue != null || ui.connectionError != null
        LaunchedEffect(autostart, needsReview) {
            if (autostart && needsReview && !visible) openMainWindow()
        }
        val startOffer by controller.startRequest.collectAsState()
        LaunchedEffect(startOffer) {
            if (startOffer != null) {
                quick = false
                if (!visible || windowState.isMinimized) openMainWindow()
            }
        }
        val reserved by controller.expertOwnership.collectAsState()
        val frame = DesktopAppFrame(this, ui, tunnel, expertUi, reserved, startOffer)
        val icon = remember(frame.chrome.icon) { TrayPainter(frame.chrome.icon) }
        if (startupCheck == null) DesktopTray(frame, icon)
        MainWindow(frame, icon)
        if (networkWindowOpen) DesktopNetworkWorkspace(controller) { networkWindowOpen = false }
    }
}

@Composable
private fun MainWindow(frame: DesktopAppFrame, icon: TrayPainter) {
    with(frame.session) {
        val ui = frame.ui
        Window(
            title = DesktopStore.windowLabel,
            state = windowState,
            icon = icon,
            visible = visible,
            enabled = startupCheck == null,
            focusable = startupCheck == null,
            onCloseRequest = { visible = false },
        ) {
            LaunchedEffect(windowRequest) {
                if (windowRequest > 0) {
                    while (!window.isShowing) delay(16)
                    window.toFront()
                    window.requestFocus()
                }
            }
            LaunchedEffect(window) {
                // The AWT peer may not exist on the first composition. Apply the
                // DWM preference after the window becomes visible and through startup.
                repeat(8) {
                    delay(250)
                    WindowsTitleBar.dark(window)
                }
                if (startupCheck != null) {
                    try {
                        DesktopWindowSize.checkVisible(window)
                        startupCheck()
                    } finally {
                        exitApplication()
                    }
                }
            }
            InstrumentAppearance(ui.saved.interfaceScale, ui.saved.reduceMotion) {
                MaterialTheme(
                    colorScheme = desktopColors, typography = desktopTypography,
                    shapes = InstrumentShapes
                ) {
                    Surface(color = background, contentColor = desktopColors.onBackground) {
                        if (startupCheck == null) {
                            val workspace = !windowState.isMinimized && !quick && !networkWindowOpen
                            DesktopWindowPrompts(
                                controller, ui, visible,
                                foreground = workspace && LocalWindowInfo.current.isWindowFocused,
                                importWorkspace = expert?.workspace?.importerFor(ui.archive?.approval),
                            )
                        }
                        frame.Modes()
                        frame.ExpertStartReview()
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopAppFrame.Modes() {
    with(session) {
        val modeStates = rememberSaveableStateHolder()
        Column(Modifier.fillMaxSize()) {
            val expertControl = tray.control?.let {
                ExpertControl(it, expertUi?.waitingForNetwork == true, expertUi?.appliedRevision) {
                    expertTab = true
                    expertHomeRequested = true
                }
            }
            val workspaceHeader: @Composable () -> Unit = {
                DesktopModeTabs(
                    expert = expertTab && expertUi != null,
                    onSelect = { expertTab = it },
                    status = workspaceStatus(expertUi, tunnel, ui, reserved),
                    reducedMotion = reducedMotion,
                    onStatusClick = {
                        expertTab = expertOwns
                        if (expertOwns) expertHomeRequested = true else homeRequest++
                    },
                    showBrand = true,
                )
            }
            val networkScope = rememberCoroutineScope()
            val connectionNetworks = remember(controller, networkScope) {
                DesktopConnectionNetworks(networkScope, controller.runtimeFiles::forInspection)
            }
            CompositionLocalProvider(
                LocalWorkspacePanes provides remember { WorkspacePaneSettings() },
                LocalWorkspaceImport provides expert?.workspace?.importerFor(null),
                LocalConnectionNetworkReader provides {
                    connectionNetworks.inventory.collectAsState().value
                },
            ) {
                Crossfade(
                    expertTab, Modifier.weight(1f).fillMaxWidth(),
                    animationSpec = tween(if (reducedMotion) 0 else 160), label = "workspace"
                ) { showExpert ->
                    modeStates.SaveableStateProvider(showExpert) {
                        if (showExpert && expert != null && expertUi != null) {
                            ExpertMode(expert, expertUi, workspaceHeader)
                        } else {
                            DesktopScreen(
                                controller,
                                DesktopNavigation(
                                    { elevate() },
                                    onOpenNetwork = { networkWindowOpen = true },
                                    homeRequest = homeRequest,
                                    onReviewExpert = {
                                        expertTab = true
                                        expertHomeRequested = true
                                    },
                                ),
                                shelfView = shelfView,
                                appearance = DesktopAppearance(
                                    reducedMotion = reducedMotion,
                                    showSidebarBrand = false,
                                    expertControl = expertControl,
                                    topChrome = workspaceHeader,
                                ),
                            )
                        }
                    }
                }
                startOffer?.let { offer -> WindowsStartReview(offer, controller) { elevate() } }
            }
        }
    }
}

@Composable
private fun DesktopAppFrame.ExpertMode(
    expert: DesktopExpertController,
    expertUi: ExpertUiState,
    workspaceHeader: @Composable () -> Unit,
) {
    with(session) {
        val splash = rememberDesktopExpertSplash()
        Box(Modifier.fillMaxSize()) {
            val intakeCommands = remember { DesktopLibraryCommands() }
            intakeCommands.Dialogs(controller, ui.saved)
            val export = remember { DesktopWorkspaceExport() }
            export.Dialog { offer, options ->
                if (!offer.matchesWorkspace(controller.state.value.saved, expert.state.value)) {
                    expert.reportError(ArchiveOptions.CHANGED)
                } else {
                    chooseTransferFile(expert::reportError, "LerNET-workspace.json")
                        ?.let { expert.workspace.exportArchive(it, offer, options.subscriptions) }
                }
            }
            DesktopExpert(
                expertUi,
                onIntent = { handleIntent(it, expert, expertUi, export) },
                chrome = DesktopExpertChrome(
                    libraryRail = { inspect ->
                        ExpertConfigShelf(controller, shelfView, expertOwns, inspect)
                    },
                    appSettings = { area ->
                        Box(area) {
                            Settings(
                                ui.saved,
                                controller,
                                DesktopSettingActions(
                                    { elevate() },
                                    onOpenNetwork = { networkWindowOpen = true },
                                ),
                                locked = ui.busy,
                            )
                        }
                    },
                    topChrome = workspaceHeader,
                    showSidebarBrand = false,
                    notices = { hidden -> ExpertFeedback(controller, hidden) },
                ),
                library = ExpertLibraryActions(
                    onCopyProfile = { expert.copyProfile(it) },
                    onRenameFolder = { id, name -> expert.renameFolder(id, name) },
                    onDeleteFolder = { expert.deleteFolder(it) },
                    onRefreshSubscription = { expert.refreshSubscription(it) },
                    onAddProfile = { intakeCommands.openImport(null) },
                ),
                onTemplateChange = { expert.workspace.changeTemplate(expertUi, it) },
                requests = ExpertPageRequests(
                    overviewRequested = expertHomeRequested,
                    onOverviewShown = { expertHomeRequested = false },
                    exitsRequested = expertExitsRequested,
                    onExitsShown = { expertExitsRequested = false },
                ),
            )
            if (splash.visible) DesktopExpertSplash()
        }
    }
}

private fun DesktopAppFrame.handleIntent(
    intent: ExpertIntent,
    expert: DesktopExpertController,
    expertUi: ExpertUiState,
    export: DesktopWorkspaceExport,
) {
    with(session) {
        when (intent) {
            ExpertIntent.OpenNetworkObservation -> networkWindowOpen = true
            ExpertIntent.Import -> {
                val approval = expert.workspace.archiveOffer(ui.saved, expertUi)
                chooseTransferFile(expert::reportError)?.let { file ->
                    controller.archives.open(file, expert = true, approval = approval)
                }
            }
            ExpertIntent.Export ->
                export.review(expert.workspace.archiveOffer(ui.saved, expertUi))
            ExpertIntent.Start ->
                expertStartRequest =
                    expert.startRequest(expertUi, ui.saved, tunnel)
            else -> expert.dispatch(intent, expertUi)
        }
    }
}

@Composable
private fun DesktopAppFrame.ExpertStartReview() {
    with(session) {
        var expertStartPreflight by remember(expertStartRequest) { mutableStateOf<ExpertPreflightResult?>(null) }
        LaunchedEffect(expertStartRequest) {
            if (expertStartRequest != null) expertStartPreflight = WindowsExpertPreflight().read()
        }
        expertStartRequest?.let { request ->
            WindowsExpertStartDialog(
                request, expertStartPreflight, WindowsElevation.isElevated,
                current = expertUi != null &&
                    request.matches(expertUi) &&
                    ui.saved == request.source.saved &&
                    request.source.attempt == tunnel.attemptId &&
                    request.source.status == tunnel.status,
                dismiss = {
                    request.cancel()
                    expertStartRequest = null
                },
            ) { keep ->
                expertStartRequest = null
                if (expert == null) {
                    request.cancel()
                } else if (WindowsElevation.isElevated) {
                    expert.start(request, keep)
                } else if (expert.acceptElevation(request)) {
                    elevate(expert::reportError)
                }
            }
        }
    }
}
