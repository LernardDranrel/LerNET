@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.lernet.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.LibraryFilter
import app.lernet.config.model.LibraryItem
import app.lernet.config.model.LibraryLabels
import app.lernet.config.model.ProfileFacts
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.redact.SecretRedactor
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.DesktopExpertSplash
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.expert.SubscriptionGlobe
import app.lernet.desktop.expert.rememberDesktopExpertSplash
import app.lernet.desktop.observation.ClientObservationContext
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.RunMode
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.net.HopNetworkDetails
import app.lernet.engine.policy.BudgetNotice
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.policy.edgeLink
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.RequestEndpoint
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteCheckSession
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute as JournalRoute
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.engine.text.ConfigListWords
import app.lernet.engine.text.CoreFailureWords
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.JournalCopy
import app.lernet.engine.text.JournalWords
import app.lernet.engine.text.SettingsWords
import app.lernet.engine.text.ShelfCheck
import app.lernet.engine.text.ShelfReadings
import app.lernet.engine.text.StatusWords
import app.lernet.engine.text.TrafficUnits
import app.lernet.engine.text.UserText
import app.lernet.ui.controls.AppearanceControls
import app.lernet.ui.controls.ApplicationStrip
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.BoostLaunch
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.CassetteBench
import app.lernet.ui.controls.CassetteInspection
import app.lernet.ui.controls.ClearRequestHistory
import app.lernet.ui.controls.CompactLabel
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.ConnectionConsole
import app.lernet.ui.controls.ConnectionPathStrip
import app.lernet.ui.controls.ConnectionPowerButton
import app.lernet.ui.controls.ConnectionTapePanel
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.EmptyLibraryFolder
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.EngineDefaultsPanel
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.ExpertControlPanel
import app.lernet.ui.controls.FailoverNotice
import app.lernet.ui.controls.FailoverPanel
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.FolderBench
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderDisclosure
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FullProbeDialog
import app.lernet.ui.controls.HealthEndpointEditor
import app.lernet.ui.controls.HomeConsoleHeading
import app.lernet.ui.controls.HomeTracePanel
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.JournalCopyOptions
import app.lernet.ui.controls.JournalFocus
import app.lernet.ui.controls.JournalReadingStamp
import app.lernet.ui.controls.JournalRelation
import app.lernet.ui.controls.JournalRelationBar
import app.lernet.ui.controls.JournalRequestLabel
import app.lernet.ui.controls.JournalSelection
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LibraryChecks
import app.lernet.ui.controls.LibraryFilterKey
import app.lernet.ui.controls.LibraryFolderReadings
import app.lernet.ui.controls.LibraryLanding
import app.lernet.ui.controls.LibraryMatches
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LibraryProfileDetails
import app.lernet.ui.controls.LibraryReveal
import app.lernet.ui.controls.LibraryUndoStrip
import app.lernet.ui.controls.LibraryZone
import app.lernet.ui.controls.LibraryZoneKind
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LinkCheckHeader
import app.lernet.ui.controls.LinkReading
import app.lernet.ui.controls.LinkTrafficReadings
import app.lernet.ui.controls.LinkWithoutNetwork
import app.lernet.ui.controls.LocalConnectionNetworkReader
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.MoveProfileDialog
import app.lernet.ui.controls.NameplateDialog
import app.lernet.ui.controls.PauseAnnouncements
import app.lernet.ui.controls.ProfileDnsPanel
import app.lernet.ui.controls.ProfileSelector
import app.lernet.ui.controls.ProxyCredentialsEditor
import app.lernet.ui.controls.RecoveryNumber
import app.lernet.ui.controls.RelatedRequestsKey
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.RemoveProfileDialog
import app.lernet.ui.controls.RevealExpandedFolder
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.controls.RunningProxyKey
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SettingEffects
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsDirectory
import app.lernet.ui.controls.SettingsPlatform
import app.lernet.ui.controls.SiteCheckKey
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.controls.SiteReserveDrop
import app.lernet.ui.controls.SpringCommand
import app.lernet.ui.controls.SubscriptionDetails
import app.lernet.ui.controls.SubscriptionNoticeKey
import app.lernet.ui.controls.TapeKey
import app.lernet.ui.controls.TechnicalJournal
import app.lernet.ui.controls.TraceReferenceControls
import app.lernet.ui.controls.TraceRequestBar
import app.lernet.ui.controls.TraceTime
import app.lernet.ui.controls.TraceWorkspace
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.WorkspaceSectionKeys
import app.lernet.ui.controls.cassetteShelf
import app.lernet.ui.controls.confirmedSessionStop
import app.lernet.ui.controls.connectionNetworkInventory
import app.lernet.ui.controls.homeBoostSlot
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.libraryLanding
import app.lernet.ui.controls.orderLabel
import app.lernet.ui.controls.pathReadings
import app.lernet.ui.controls.rememberCassetteInspection
import app.lernet.ui.controls.rememberLibraryResults
import app.lernet.ui.controls.rememberSettingsTrail
import app.lernet.ui.controls.rememberTraceReferences
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.controls.reserveWaitHint
import app.lernet.ui.controls.sessionElapsed
import app.lernet.ui.controls.sessionMeterSlot
import app.lernet.ui.routes.RouteMapHop
import java.nio.file.Path
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val RETRY_TIMING_HINT =
    "Первое подключение входит в счёт. После серии LerNET проверяет связь реже. " +
        "При подтверждённом сбое рабочий резерв может включиться раньше."
private const val RESUME_VALIDATION_HINT =
    "LerNET сверит кассету, режим и правила с последним запущенным подключением. " +
        "Если они изменились, потребуется ручной запуск."

private val background = LightGuide.background
private val panel = LightGuide.panel
private val blue = LightGuide.accent
private val muted = LightGuide.muted
private val green = LightGuide.success

/** The one extra palette colour: amber during recovery (same value as LerNetHold on Android). */
internal val hold = LightGuide.hold
internal val APP_VERSION: String = AppVersionResource::class.java.getResourceAsStream("/lernet-version.txt")
    ?.bufferedReader()?.use { it.readText().trim() }?.takeIf { it.isNotBlank() } ?: "dev"
private object AppVersionResource
internal val desktopColors = LightGuide.scheme
internal val desktopTypography = Typography(
    headlineMedium = TextStyle(fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    // Audit A2: nothing on Windows is smaller than 12 sp.
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

fun main(args: Array<String>) {
    val startupCheck = args.firstOrNull { it.startsWith("--verify-startup=") }?.substringAfter('=')
    if (startupCheck != null) {
        verifyDesktopStartup(Path.of(startupCheck)) { store, ready ->
            desktopApplication(ready, null, store = store)
        }
        return
    }
    // Started by «Запускать при входе в систему»: open in the tray and bring back a VPN that was left on.
    val autostart = WindowsAutostart.ARGUMENT in args
    val instance = try {
        DesktopInstance.open(
            WindowsWindowActivation.directory(), APP_VERSION, autostart,
            args.firstOrNull { it.startsWith("--after-process=") }?.substringAfter('=')?.toLongOrNull(),
            WindowsWindowActivation::allowForeground
        )
    } catch (failure: Exception) {
        System.err.println("LerNET $APP_VERSION: ${failure.message}")
        if (!autostart) {
            JOptionPane.showMessageDialog(
                null,
                "Не удалось открыть окно LerNET $APP_VERSION.\n${failure.localizedMessage}", "LerNET", JOptionPane.ERROR_MESSAGE
            )
        }
        return
    } ?: return
    instance.use { launchDesktop(it, autostart) }
}

private fun launchDesktop(instance: DesktopInstance, autostart: Boolean) {
    val store = DesktopStore()
    val access = store.inspect()
    if (access !is LibraryAccess.Open) {
        // Never resume a previous VPN, refresh subscriptions, request UAC or change sign-in from unreadable settings.
        desktopApplication(null, null, false, instance, store, access)
        return
    }
    var startupFallbackMessage: String? = null
    if (System.getProperty("os.name").startsWith("Windows")) {
        val saved = access.saved
        if (autostart && !saved.autostart) return
        val request = if (autostart) {
            DesktopSessionMarks(store.workDirectory()).signIn(saved, automatic = true)
        } else {
            SignInResume.NONE
        }
        if (request.needsElevation(saved, WindowsElevation.isElevated, autostart)) {
            val elevation = WindowsElevation.relaunchAsAdministrator(if (autostart) WindowsAutostart.ARGUMENT else null)
            if (elevation.isSuccess) return
            startupFallbackMessage = "Не удалось запустить VPN от имени администратора. Доступен локальный прокси: " +
                (
                    elevation.exceptionOrNull()?.let { UserText.of(it, "запрос прав отменён") }
                        ?: "запрос прав отменён"
                    )
        }
    }
    desktopApplication(null, startupFallbackMessage, autostart, instance, store, access)
}

private fun desktopApplication(
    startupCheck: (() -> Unit)?,
    startupFallbackMessage: String?,
    autostart: Boolean = false,
    instance: DesktopInstance? = null,
    store: DesktopStore = DesktopStore(),
    initial: LibraryAccess = store.inspect()
) = application(exitProcessOnExit = startupCheck == null) {
    var access by remember { mutableStateOf(initial) }
    val opened = access as? LibraryAccess.Open
    if (opened == null) {
        if (startupCheck == null) {
            DesktopRecoveryWindow(store, access, instance, { access = it }, ::exitApplication)
        } else {
            LaunchedEffect(Unit) {
                exitApplication()
            }
        }
        return@application
    }
    val controller = remember {
        val session = if (startupCheck == null) {
            DesktopController(store, initialLibrary = opened)
        } else {
            DesktopController(
                store, initialLibrary = opened,
                simpleGuard = SimpleTunnelGuard(
                    { error("Offline startup check") }, { null }, { null }
                ),
                readDiagnostics = { CoreDiagnostics() }, measureTunnel = { _, _, _ -> error("Offline startup check") },
                coreExecutable = { error("Offline startup check") }, networkSignature = { "" },
                physicalConnected = { false },
                importer = ImportCoordinator { _, _ -> error("Offline startup check") }
            )
        }
        session.also {
            startupFallbackMessage?.let(it::showMessage)
            if (startupCheck == null) {
                it.syncAutostart()
            }
        }
    }
    val expert = remember {
        if (startupCheck == null) {
            DesktopExpertController(controller).also { expert ->
                val resume = controller.sessionMarks.signIn(
                    controller.state.value.saved, autostart, permissionReady = startupFallbackMessage == null,
                )
                when (resume) {
                    SignInResume.EXPERT -> expert.resumeAtSignIn()
                    SignInResume.VPN -> controller.resumeAtSignIn()
                    SignInResume.REVIEW_EXPERT -> controller.reportResume(ResumeIssue.SCHEME)
                    SignInResume.REVIEW_VPN -> controller.reportResume(ResumeIssue.UNVERIFIED)
                    SignInResume.NONE -> Unit
                }
                controller.startSubscriptionSchedule(restoringAtLaunch = resume != SignInResume.NONE)
            }
        } else {
            null
        }
    }
    val closeController = remember(controller, expert) {
        DesktopSessionClose(controller::stopSubscriptionRequests, { expert?.close() }, controller::close)
    }
    DisposableEffect(controller, expert) {
        val hook = Thread({ closeController() }, "LerNET-shutdown")
        Runtime.getRuntime().addShutdownHook(hook)
        val listener = if (startupCheck == null) {
            WindowsUpdateShutdown.listen {
                SwingUtilities.invokeLater {
                    closeController()
                    exitApplication()
                }
            }
        } else {
            null
        }
        onDispose {
            listener?.close()
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
            closeController()
        }
    }
    var visible by remember {
        mutableStateOf(!autostart || startupFallbackMessage != null || controller.state.value.resumeWarning != null)
    }
    var networkWindowOpen by remember { mutableStateOf(false) }
    val windowState = DesktopWindowSize.MAIN.rememberState()
    var windowRequest by remember { mutableIntStateOf(0) }
    val openMainWindow = {
        visible = true
        windowState.isMinimized = false
        windowRequest++
        Unit
    }
    LaunchedEffect(instance) { instance?.activations?.collect { openMainWindow() } }
    val tunnel by controller.tunnel.state.collectAsState()
    val ui by controller.state.collectAsState()
    val expertUi = expert?.state?.collectAsState()?.value
    val needsReview = ui.resumeIssue != null || ui.connectionError != null
    LaunchedEffect(autostart, needsReview) {
        if (autostart && needsReview && !visible) openMainWindow()
    }
    val modeStates = rememberSaveableStateHolder()
    val shelfView = remember { DesktopShelfView() }
    var expertTab by rememberSaveable { mutableStateOf(false) }
    var homeRequest by remember { mutableIntStateOf(0) }
    var expertHomeRequested by remember { mutableStateOf(false) }
    var expertExitsRequested by remember { mutableStateOf(false) }
    var quick by remember { mutableStateOf(false) }
    val startOffer by controller.startRequest.collectAsState()
    LaunchedEffect(startOffer) {
        if (startOffer != null) {
            quick = false
            if (!visible || windowState.isMinimized) openMainWindow()
        }
    }
    // G1 as on the phone: the strip is for the other pages; the basic home says the state under its button.
    var expertStartRequest by remember { mutableStateOf<WindowsExpertRequest?>(null) }
    var expertStartPreflight by remember(expertStartRequest) { mutableStateOf<ExpertPreflightResult?>(null) }
    LaunchedEffect(expertStartRequest) {
        if (expertStartRequest != null) expertStartPreflight = WindowsExpertPreflight().read()
    }
    val reserved by controller.expertOwnership.collectAsState()
    val tray = TrayCommand(expertUi, reserved, ui, tunnel)
    val chrome = trayChrome(
        tray.phase,
        expertUi?.tunnelHealth,
        ui.vpnStatus(tunnel),
        waitingForNetwork = expertUi?.waitingForNetwork == true,
    )
    val icon = remember(chrome.icon) { TrayPainter(chrome.icon) }
    val expertOwns = tray.control != null
    val showExits = {
        quick = false
        openMainWindow()
        expertTab = true
        expertExitsRequested = true
    }
    val link = when (tray.phase) {
        null, ExpertPhase.STOPPED -> ui.vpnStatus(tunnel).edgeLink
        ExpertPhase.STOPPING -> EdgeLink.INACTIVE
        ExpertPhase.STARTING -> EdgeLink.CHECKING
        ExpertPhase.FAILED -> EdgeLink.LOST
        else -> requireNotNull(expertUi).let { it.tunnelHealth.edgeLink(it.networkReason != null) }
    }
    if (startupCheck == null) {
        DesktopQuickAccess(
            ui, controller, chrome.tooltip, expertOwns, link, quick,
            { quick = true }, { quick = false }, showExits
        )
    }
    if (startupCheck == null) {
        Tray(
            icon = icon,
            tooltip = chrome.tooltip.replaceFirst("LerNET", DesktopStore.windowLabel),
            onAction = openMainWindow,
            menu = {
                Item("Открыть", onClick = openMainWindow)
                Item(if (expertOwns) chrome.tooltip else "Статус и конфиги", onClick = { quick = true })
                if (expertOwns) Item("Выходы схемы", onClick = showExits)
                Item("Анализ сети", onClick = { networkWindowOpen = true })
                val action = tray.action
                Item(
                    when (action) {
                        VpnAction.CONNECT -> requireNotNull(tray.start).label
                        VpnAction.DISCONNECT -> "Отключить"
                        VpnAction.WAIT -> VpnStatus.STOPPING.text
                    },
                    enabled = action != VpnAction.WAIT, onClick = {
                        val latest = TrayCommand(
                            expert?.state?.value, controller.expertOwnership.value,
                            controller.state.value, controller.tunnel.state.value
                        )
                        if (!tray.current(latest)) {
                            controller.showMessage("Сеанс изменился. Откройте меню ещё раз.")
                        } else {
                            when (action) {
                                VpnAction.DISCONNECT -> if (expertOwns) expert?.dispatch(ExpertIntent.Stop) else controller.disconnect()
                                VpnAction.CONNECT -> when (tray.start) {
                                    TrayStart.CONNECT -> controller.connect()
                                    TrayStart.REVIEW_SCHEME -> {
                                        openMainWindow()
                                        expertTab = true
                                        expertHomeRequested = true
                                    }
                                    TrayStart.FIRST_PROFILE -> {
                                        openMainWindow()
                                        expertTab = false
                                        homeRequest++
                                    }
                                    null -> Unit
                                }
                                VpnAction.WAIT -> Unit
                            }
                        }
                    }
                )
                Separator()
                Item("Выход", onClick = {
                    closeController()
                    exitApplication()
                })
            },
        )
    }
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
                            importWorkspace = expert?.importerFor(ui.archive?.approval),
                        )
                    }
                    Column(Modifier.fillMaxSize()) {
                        val reducedMotion = ui.saved.reduceMotion || expertUi?.reducedMotion == true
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
                            DesktopConnectionNetworks(networkScope, controller::connectionInfoExecutable)
                        }
                        CompositionLocalProvider(
                            LocalWorkspacePanes provides remember { WorkspacePaneSettings() },
                            LocalWorkspaceImport provides expert?.importerFor(null),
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
                                                        ?.let { expert.exportArchive(it, offer, options.subscriptions) }
                                                }
                                            }
                                            DesktopExpert(
                                                expertUi, onTemplateChange = { expert.changeTemplate(expertUi, it) },
                                                onAddProfile = { intakeCommands.openImport(null) },
                                                libraryRail = { inspect -> ExpertConfigShelf(controller, shelfView, expertOwns, inspect) },
                                                notices = { hidden -> ExpertFeedback(controller, hidden) },
                                                topChrome = workspaceHeader,
                                                showSidebarBrand = false,
                                                overviewRequested = expertHomeRequested,
                                                onOverviewShown = { expertHomeRequested = false },
                                                exitsRequested = expertExitsRequested, onExitsShown = { expertExitsRequested = false },
                                                onIntent = { intent ->
                                                    when (intent) {
                                                        ExpertIntent.OpenNetworkObservation -> networkWindowOpen = true
                                                        ExpertIntent.Import -> {
                                                            val approval = expert.archiveOffer(ui.saved, expertUi)
                                                            chooseTransferFile(expert::reportError)?.let { file ->
                                                                controller.openArchive(file, expert = true, approval = approval)
                                                            }
                                                        }
                                                        ExpertIntent.Export -> export.review(expert.archiveOffer(ui.saved, expertUi))
                                                        ExpertIntent.Start ->
                                                            expertStartRequest =
                                                                expert.startRequest(expertUi, ui.saved, tunnel)
                                                        else -> expert.dispatch(intent, expertUi)
                                                    }
                                                }, appSettings = { area ->
                                                    // As the phone's ⋮ → «Настройки приложения»: the common settings without leaving Expert
                                                    // (the slot existed but was never filled, so Windows Expert had no way to them).
                                                    Box(area) {
                                                        Settings(ui.saved, controller, onRequestElevation = {
                                                            WindowsElevation.relaunchAsAdministrator()
                                                                .onSuccess {
                                                                    closeController()
                                                                    exitApplication()
                                                                }
                                                                .onFailure {
                                                                    controller.showMessage(
                                                                        UserText.of(it, "Не удалось запросить права администратора")
                                                                    )
                                                                }
                                                        }, onOpenNetwork = { networkWindowOpen = true }, locked = ui.busy)
                                                    }
                                                }, onCopyProfile = { expert.copyProfile(it) },
                                                onRenameFolder = { id, name -> expert.renameFolder(id, name) },
                                                onDeleteFolder = { expert.deleteFolder(it) },
                                                onRefreshSubscription = { expert.refreshSubscription(it) }
                                            )
                                            if (splash.visible) DesktopExpertSplash()
                                        }
                                    } else {
                                        DesktopScreen(
                                            controller, homeRequest = homeRequest, shelfView = shelfView,
                                            topChrome = workspaceHeader, expertControl = expertControl,
                                            onReviewExpert = {
                                                expertTab = true
                                                expertHomeRequested = true
                                            },
                                            reducedMotion = reducedMotion, showSidebarBrand = false,
                                            onOpenNetwork = { networkWindowOpen = true }, onRequestElevation = {
                                                WindowsElevation.relaunchAsAdministrator()
                                                    .onSuccess {
                                                        closeController()
                                                        exitApplication()
                                                    }
                                                    .onFailure {
                                                        controller.showMessage(
                                                            UserText.of(it, "Не удалось запросить права администратора")
                                                        )
                                                    }
                                            }
                                        )
                                    }
                                }
                            }
                            startOffer?.let { offer ->
                                WindowsStartReview(offer, controller) {
                                    WindowsElevation.relaunchAsAdministrator()
                                        .onSuccess {
                                            closeController()
                                            exitApplication()
                                        }
                                        .onFailure {
                                            controller.showMessage(
                                                UserText.of(it, "Не удалось запросить права администратора")
                                            )
                                        }
                                }
                            }
                        }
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
                                WindowsElevation.relaunchAsAdministrator()
                                    .onSuccess {
                                        closeController()
                                        exitApplication()
                                    }
                                    .onFailure {
                                        expert.reportError(
                                            UserText.of(
                                                it,
                                                "Не удалось запросить права администратора"
                                            )
                                        )
                                    }
                            }
                        }
                    }
                }
            }
        }
    }
    if (networkWindowOpen) DesktopNetworkWorkspace(controller) { networkWindowOpen = false }
}

/** One owner for the tray command, including the time spent shutting the expert tunnel down. */
internal fun trayAction(phase: ExpertPhase?, vpn: VpnAction): VpnAction = when (phase) {
    null, ExpertPhase.STOPPED -> vpn
    ExpertPhase.STOPPING -> VpnAction.WAIT
    ExpertPhase.STARTING, ExpertPhase.RUNNING, ExpertPhase.APPLYING, ExpertPhase.FAILED -> VpnAction.DISCONNECT
}

/** One status line for the window strip; the words match the phone's status strip. */
internal fun workspaceStatus(
    expertUi: ExpertUiState?,
    tunnel: TunnelSnapshot,
    ui: DesktopUiState,
    reserved: Boolean = false,
): WorkspaceStatus {
    val words = StatusWords
    val pult = expertUi?.controlStatus(reserved) ?: PultStatus.OFF
    when (pult) {
        PultStatus.OFF -> Unit
        PultStatus.WORKING -> {
            val active = expertUi?.connections.orEmpty().count { it.active == true }
            return WorkspaceStatus("Своя схема работает · ${connectionCount(active)}", StatusTone.OK)
        }
        PultStatus.CHECKING -> return WorkspaceStatus(
            if (expertUi?.waitingForNetwork == true) words.EXPERT_WAIT else words.EXPERT_CHECK,
            StatusTone.HOLD
        )
        PultStatus.HOLDING -> return WorkspaceStatus(words.EXPERT_FAULT, StatusTone.PROBLEM)
        PultStatus.STARTING -> return WorkspaceStatus("Своя схема включается…", StatusTone.PROGRESS)
        PultStatus.APPLYING -> return WorkspaceStatus(words.EXPERT_APPLY, StatusTone.PROGRESS)
        PultStatus.STOPPING -> return WorkspaceStatus("Своя схема выключается…", StatusTone.PROGRESS)
        PultStatus.PROBLEM -> return WorkspaceStatus("Своя схема: сбой", StatusTone.PROBLEM)
    }
    val profile = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }?.name
    val vpn = ui.vpnStatus(tunnel)
    val text = if (vpn == VpnStatus.ONLINE) StatusWords.connected(profile, false) else vpn.text
    return WorkspaceStatus(
        text,
        when (vpn.tone) {
            VpnTone.OFF -> StatusTone.NEUTRAL
            VpnTone.PROGRESS -> StatusTone.PROGRESS
            VpnTone.WARNING -> StatusTone.HOLD
            VpnTone.GOOD -> StatusTone.OK
            VpnTone.BAD -> StatusTone.PROBLEM
        }
    )
}

internal fun connectionCount(n: Int): String {
    val word = when {
        n % 100 in 11..14 -> "соединений"
        n % 10 == 1 -> "соединение"
        n % 10 in 2..4 -> "соединения"
        else -> "соединений"
    }
    return "$n $word"
}

@Composable
private fun DesktopNetworkWorkspace(controller: DesktopController, onClose: (() -> Unit)? = null) {
    val state by controller.state.collectAsState()
    DesktopNetworkWindow(
        scale = state.saved.interfaceScale, reducedMotion = state.saved.reduceMotion,
        readDiagnosticLog = { controller.tunnel.state.value.logs },
        onClose = onClose,
        readClientContext = {
            val saved = controller.state.value.saved
            val profile = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
            val outbound = profile?.outbounds?.firstOrNull { it.id == profile.selectedOutboundId }
            val endpoint = runCatching {
                outbound?.singBoxJson?.let {
                    Json.parseToJsonElement(it).jsonObject["server"]?.jsonPrimitive?.content
                }
            }.getOrNull().orEmpty()
            ClientObservationContext(
                profile?.name.orEmpty(),
                endpoint,
                outbound?.type.orEmpty(),
                profile?.modeOverride ?: saved.mode,
                controller.tunnel.state.value.status.name,
                controller.tunnel.state.value.message,
                APP_VERSION
            )
        },
    )
}

private enum class Tab(val label: String) {
    PROFILES("Пульт"),
    ROUTES("Схема"),
    DIAGNOSTICS("Диагностика"),
    NETWORK("Сеть"),
    TRACE("Трасса"),
    SITE("Проверка сайта"),
    SETTINGS("Настройки")
}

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
private class ExportSelection(val groupId: String?)

internal class DesktopShelfView {
    var search by mutableStateOf("")
    var filter by mutableStateOf(LibraryFilter.ALL)
    var collapsed by mutableStateOf(emptySet<String>())
    var openEmpty by mutableStateOf(emptySet<String>())
    var firstIndex = 0
    var firstOffset = 0
}

private class DesktopLibraryCommands {
    private var importOpen by mutableStateOf(false)
    private var importDraft by mutableStateOf("")
    private var importGroupId by mutableStateOf<String?>(null)
    private var newGroupOpen by mutableStateOf(false)
    private var exportRequest by mutableStateOf<ExportSelection?>(null)

    fun openImport(groupId: String?, raw: String = "") {
        importGroupId = groupId
        importDraft = raw
        importOpen = true
    }

    fun exportGroup(group: StoredGroup) {
        exportRequest = ExportSelection(group.id)
    }

    @Composable
    fun CreateKey(controller: DesktopController) {
        val ui by controller.state.collectAsState()
        var createMenu by remember { mutableStateOf(false) }
        Box {
            GroupActionButton("Добавить конфиг или папку", onClick = { createMenu = true }) { color ->
                KeyIcon(KeyGlyph.Add, tint = color)
            }
            InstrumentMenu(createMenu, onDismissRequest = { createMenu = false }) {
                InstrumentMenuItem(text = { Text("Импортировать конфиг") }, onClick = {
                    openImport(null)
                    createMenu = false
                })
                InstrumentMenuItem(text = { Text("Импорт архива LerNET") }, enabled = !ui.busy && ui.archive == null, onClick = {
                    createMenu = false
                    chooseTransferFile(controller::showMessage)?.let(controller::importFrom)
                })
                InstrumentMenuItem(text = { Text("Создать папку") }, onClick = {
                    newGroupOpen = true
                    createMenu = false
                })
                InstrumentMenuItem(text = { Text("Экспортировать всё") }, enabled = !ui.archiveBusy && ui.archive == null, onClick = {
                    createMenu = false
                    exportRequest = ExportSelection(null)
                })
            }
        }
    }

    @Composable
    fun Dialogs(controller: DesktopController, saved: StoredState) {
        if (importOpen) {
            val workspace = LocalWorkspaceImport.current
            ImportDialog(
                saved, onDismiss = {
                    importOpen = false
                    importDraft = ""
                },
                initial = importDraft, initialFolder = importGroupId, download = controller::downloadImport,
                save = controller::saveImport,
                restore = { offer, links -> controller.saveArchive(offer, links, false, workspace) }
            )
        }
        if (newGroupOpen) {
            NameDialog("Новая папка", "", { newGroupOpen = false }) {
                controller.addGroup(it)
                newGroupOpen = false
            }
        }
        exportRequest?.let { request ->
            val offer = remember(request) {
                if (request.groupId == null) {
                    controller.archiveOffer?.invoke(saved) ?: DesktopArchiveOffer(saved)
                } else {
                    DesktopArchiveOffer(saved, request.groupId)
                }
            }
            val contents = offer.contents
            if (contents == null) {
                LaunchedEffect(offer) {
                    exportRequest = null
                    controller.showMessage(ArchiveOptions.CHANGED)
                }
            } else {
                ArchiveExportDialog(contents, { exportRequest = null }) { options ->
                    exportRequest = null
                    val name = contents.fileName(options)
                    chooseTransferFile(controller::showMessage, name)?.let { controller.exportTo(it, offer, options) }
                }
            }
        }
    }
}

@Composable
internal fun ExpertConfigShelf(
    controller: DesktopController,
    shelfView: DesktopShelfView,
    expertActive: Boolean = false,
    inspect: (String, Boolean) -> Unit,
) {
    val ui by controller.state.collectAsState()
    val tunnel by controller.tunnel.state.collectAsState()
    val commands = remember { DesktopLibraryCommands() }
    ConfigList(
        ui.saved, tunnel, ui.probes, controller, compact = true, shelfView = shelfView,
        inspect = inspect, expertActive = expertActive, onImport = { commands.openImport(it) }, onExportGroup = commands::exportGroup,
        onGroupRoutes = { inspect(it, true) }, onProfileRoutes = { inspect(it, false) }, onSelect = { inspect(it.profile.id, false) }
    ) {
        commands.CreateKey(controller)
    }
    commands.Dialogs(controller, ui.saved)
}

@Composable
internal fun DesktopScreen(
    controller: DesktopController,
    onRequestElevation: () -> Unit,
    onOpenNetwork: () -> Unit,
    preview: DesktopScreenPreview? = null,
    homeRequest: Int = 0,
    shelfView: DesktopShelfView = remember { DesktopShelfView() },
    onHomeShown: (Boolean) -> Unit = {},
    reducedMotion: Boolean = false,
    showSidebarBrand: Boolean = true,
    expertControl: ExpertControl? = null,
    onReviewExpert: (() -> Unit)? = null,
    topChrome: @Composable () -> Unit = { DesktopModeTabs(false, {}) }
) {
    val liveUi by controller.state.collectAsState()
    val liveTunnel by controller.tunnel.state.collectAsState()
    // Screenshot tests show every state without starting a real core; the app itself never passes a preview.
    val ui = preview?.ui?.invoke(liveUi) ?: liveUi
    val tunnel = preview?.tunnel ?: liveTunnel
    val diagnostics by controller.diagnostics.collectAsState()
    val connectionHistory by controller.connectionHistory.collectAsState()
    val trace by controller.tracer.state.collectAsState()
    // v2: launch and every mode change open the basic home, not the last page.
    var tab by remember { mutableStateOf(preview?.page?.let { p -> Tab.entries.firstOrNull { it.name == p } } ?: Tab.PROFILES) }
    var settingContext by remember { mutableStateOf<SettingPanel?>(null) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorDirty by remember { mutableStateOf(false) }
    var leaveEditor by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun navigate(action: () -> Unit) {
        val proceed = {
            editorId = null
            editorDirty = false
            action()
        }
        if (editorId != null && editorDirty) leaveEditor = proceed else proceed()
    }
    // A click on the status strip opens the home, as on the phone (it used to be counted and never read).
    LaunchedEffect(homeRequest) { if (homeRequest > 0) navigate { tab = Tab.PROFILES } }
    LaunchedEffect(tab) { onHomeShown(tab == Tab.PROFILES) }
    val selectedId = ui.saved.selectedProfileId
    LaunchedEffect(tab, selectedId, preview == null) {
        if (preview == null && tab == Tab.PROFILES && selectedId != null) controller.probe(listOf(selectedId))
    }
    val commands = remember { DesktopLibraryCommands() }
    var routeOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var shownRoutes by remember { mutableStateOf<List<InspectorReading>>(emptyList()) }
    var beforeTrace by remember { mutableStateOf(Tab.DIAGNOSTICS) }
    val traceWorkspace = remember { TraceWorkspace() }
    var beforeSite by remember { mutableStateOf(Tab.PROFILES) }
    val siteScope = rememberCoroutineScope()
    var siteCheck by remember { mutableStateOf<SiteCheck?>(null) }
    val siteNavigationState = rememberSaveableStateHolder()
    val journalTape = remember { JournalTape() }
    fun openSite(observation: SiteObservation? = null) = navigate {
        if (tab != Tab.SITE) beforeSite = tab
        siteCheck?.stop()
        siteCheck = SiteCheck(siteScope, observation?.let { controller.siteExitNames()?.apply(it) ?: it })
        tab = Tab.SITE
    }
    fun openTrace() = navigate {
        if (tab != Tab.TRACE) beforeTrace = tab
        tab = Tab.TRACE
    }
    var libraryOpen by rememberSaveable { mutableStateOf(false) }
    var choosingCassette by remember { mutableStateOf(false) }
    if (tab != Tab.PROFILES || editorId != null || choosingCassette) PauseAnnouncements()
    val mainFocus = LocalFocusManager.current
    val cassetteFocus = remember { FocusRequester() }
    var pickerCaller by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(choosingCassette, tab, editorId, expertControl != null) {
        if (expertControl != null || tab != Tab.PROFILES || editorId != null) {
            choosingCassette = false
            pickerCaller = null
        } else if (!choosingCassette) {
            pickerCaller?.let { caller ->
                pickerCaller = null
                withFrameNanos {}
                if (!runCatching { caller.requestFocus(FocusDirection.Enter) }.getOrDefault(false)) {
                    cassetteFocus
                        .requestFocus()
                }
            }
        }
    }
    var inspectorOpen by rememberSaveable { mutableStateOf(false) }
    var dockBounds by remember { mutableStateOf<Rect?>(null) }
    var dockTarget by remember { mutableStateOf(false) }
    val siteDrop = remember { SiteReserveDrop() }
    val paneSettings = LocalWorkspacePanes.current ?: remember { WorkspacePaneSettings() }
    val inspectorHost = remember(paneSettings) {
        DesktopInspectorHost {
            paneSettings.inspectorHidden = false
            inspectorOpen = true
        }
    }
    CompositionLocalProvider(LocalDesktopInspector provides inspectorHost.takeIf { ui.saved.profiles.isNotEmpty() }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val showInspector = ui.saved.profiles.isNotEmpty()
            val panes = DesktopPaneWidths(maxWidth, paneSettings)
            val dockInspector = showInspector && panes.dockInspector
            val dockLibrary = panes.dockLibrary
            val library: @Composable () -> Unit = {
                DesktopWorkspaceSidebar(width = panes.library, showBrand = showSidebarBrand) {
                    ConfigList(
                        ui.saved, tunnel, ui.probes, controller, compact = true, shelfView = shelfView,
                        expertActive = expertControl != null, choosing = choosingCassette && expertControl == null,
                        onEndSelection = {
                            choosingCassette = false
                            libraryOpen = false
                        },
                        onEditor = { profile ->
                            libraryOpen = false
                            navigate {
                                editorId = profile.id
                                tab = Tab.PROFILES
                            }
                        },
                        dockBounds = { dockBounds.takeIf { expertControl == null && tab == Tab.PROFILES && editorId == null } },
                        onDockHover = { dockTarget = it },
                        siteDrop = siteDrop.takeIf { tab == Tab.SITE },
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
                                controller.select(choice)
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
                    ) {
                        commands.CreateKey(controller)
                    }
                }
            }
            Row(Modifier.fillMaxSize().background(background)) {
                if (dockLibrary) {
                    library()
                    PaneGrip(true, panes)
                }
                Column(Modifier.weight(1f).fillMaxHeight().instrumentDesk()) {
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
                            settings = { navigate { tab = Tab.SETTINGS } },
                        ),
                        content = topChrome
                    )
                    val holding =
                        ui.tried != null && tunnel.status != TunnelStatus.STOPPED && ui.vpnStatus(tunnel) != VpnStatus.RESERVE_WAIT
                    val runningId = if (preview == null) controller.runningProfileId() else preview.runningProfileId
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Column(Modifier.fillMaxSize().padding(panes.contentPadding)) {
                            // Keep a dirty editor mounted when the adjacent shelf removes its source. Its save will
                            // compare against current storage and can never recreate a deleted cassette.
                            val opened = remember(editorId) { ui.saved.profiles.firstOrNull { it.id == editorId } }
                            val editing = ui.saved.profiles.firstOrNull { it.id == editorId } ?: opened
                            if (editing != null) {
                                key(editing.id) {
                                    DesktopProfileEditor(
                                        editing, ui.saved, controller, {
                                            editorId = null
                                            editorDirty = false
                                        },
                                        embedded = true, onOpenCopy = { id ->
                                            if (editorId == editing.id && !editorDirty) editorId = id
                                        }, onDirty = { editorDirty = it }
                                    )
                                }
                            } else {
                                when (tab) {
                                    Tab.PROFILES -> ProfileHome(
                                        ui.saved, tunnel, ui.vpnStatus(tunnel), ui.probes, ui.tunnelLatencyMs, trace, controller,
                                        runningProfileId = runningId, expertControl = expertControl,
                                        reserveNotBeforeMs = ui.reserveNotBeforeMs, replacement = ui.replacement,
                                        dockTarget = dockTarget, onDockBounds = { dockBounds = it },
                                        cassetteFocus = cassetteFocus,
                                        onOpenLibrary = { caller ->
                                            pickerCaller = caller
                                            mainFocus.clearFocus(force = true)
                                            choosingCassette = true
                                            if (!dockLibrary) libraryOpen = true
                                        },
                                        onFirstImport = { raw ->
                                            val group =
                                                ui.saved.groups.firstOrNull {
                                                    it.id == ui.saved.selectedFolderId &&
                                                        it.subscriptionUrl == null
                                                }
                                                    ?: ui.saved.groups.singleOrNull { it.subscriptionUrl == null }
                                            commands.openImport(group?.id, raw)
                                        },
                                        onFirstFolder = { controller.addGroup(it) },
                                        onRestore = { chooseTransferFile(controller::showMessage)?.let(controller::importFrom) },
                                        detail = homeDetail(ui, tunnel, holding),
                                        onImport = { groupId -> commands.openImport(groupId) },
                                        localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                                        tried = ui.tried.takeIf { holding }, diagnostics = diagnostics,
                                        onJournal = {
                                            navigate {
                                                journalTape.focus(null)
                                                tab = Tab.DIAGNOSTICS
                                            }
                                        },
                                        onJournalAt = { at ->
                                            navigate {
                                                journalTape.focus(at)
                                                tab = Tab.DIAGNOSTICS
                                            }
                                        },
                                        onOpenRules = { owner ->
                                            routeOwnerId = owner
                                            tab = Tab.ROUTES
                                        },
                                        onOpenConfig = { profile ->
                                            navigate {
                                                editorId = profile
                                                tab = Tab.PROFILES
                                            }
                                        },
                                        connectionError = ui.connectionError, reducedMotion = reducedMotion, onOpenTrace = ::openTrace,
                                        onNetworkReport = { tab = Tab.NETWORK },
                                        onInspectPath = {
                                            paneSettings.inspectorHidden = false
                                            if (!dockInspector) inspectorOpen = true
                                        },
                                        onCheckSite = { openSite() }
                                    )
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
                                    Tab.DIAGNOSTICS -> {
                                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                            if (journalTape.position == null) {
                                                Row(
                                                    Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                                ) {
                                                    InstrumentAuxKey(::openTrace, Modifier.testTag("diagnostics_trace")) { Text("Трасса") }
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
                                    Tab.TRACE -> DesktopTracePage(
                                        controller.traceHost(
                                            ui.saved,
                                            runningId.takeIf { ui.vpnStatus(tunnel).action != VpnAction.CONNECT }
                                        ),
                                        trace, traceWorkspace, controller::traceServer, controller.tracer::cancel,
                                        onBack = { tab = beforeTrace },
                                        onJournal = { tab = Tab.DIAGNOSTICS }
                                    )
                                    Tab.SITE -> {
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
                                                val labels = controller.siteExitNames()
                                                (diagnostics.connections + connectionHistory).distinctBy { it.id }.mapNotNull {
                                                    it.siteObservation()?.let { entry -> labels?.apply(entry) ?: entry }
                                                }
                                            }
                                        val owner = ui.saved.profiles.firstOrNull { it.id == runningId }?.let { profile ->
                                            profile.groupId?.let { "grp_$it" } ?: profile.id
                                        }
                                        SiteCheckWorkspace(
                                            null, recent,
                                            readContext = { sitePreview?.session?.context ?: controller.siteContext(underlay) },
                                            retainedCheck = siteCheck,
                                            readSession = { sitePreview?.session ?: controller.siteProbeSession { underlay } },
                                            onBack = { tab = beforeSite }, sourceVersion = ui.saved,
                                            reserveDrop = siteDrop,
                                            onOpenJournal = { tab = Tab.DIAGNOSTICS },
                                            onOpenRules = owner?.let { routeOwner ->
                                                {
                                                    routeOwnerId = routeOwner
                                                    tab = Tab.ROUTES
                                                }
                                            }
                                        )
                                    }
                                    Tab.SETTINGS -> Settings(
                                        ui.saved, controller, onRequestElevation, onOpenNetwork = onOpenNetwork,
                                        onContext = { settingContext = it },
                                        localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                                        locked = ui.busy || tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RECONNECTING)
                                    )
                                }
                            }
                        }
                        DesktopNotices(
                            ui, tunnel, holding, tab, controller, !dockLibrary && !libraryOpen,
                            Modifier.align(Alignment.BottomCenter), onReviewExpert
                        )
                    }
                    val primary = listOf(Tab.PROFILES, Tab.ROUTES, Tab.DIAGNOSTICS)
                    val active = when (tab) {
                        Tab.NETWORK, Tab.TRACE -> Tab.DIAGNOSTICS
                        Tab.SITE -> beforeSite
                        else -> tab
                    }
                    WorkspaceSectionKeys(
                        primary, active, { it.label }, { next -> navigate { tab = next } },
                        glyph = {
                            when (it) {
                                Tab.PROFILES -> KeyGlyph.Deck
                                Tab.ROUTES -> KeyGlyph.Branch
                                else -> KeyGlyph.Pulse
                            }
                        },
                        tag = { "top_${it.name.lowercase()}" }, reactivateSelected = tab != active
                    )
                }
                if (showInspector) {
                    val vpn = ui.vpnStatus(tunnel)
                    val readings = expertControl?.readings() ?: buildList {
                        val runningMember = if (preview == null) controller.runningProfileId() else preview.runningProfileId
                        val chosen = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }
                        val mode = controller.runningMode() ?: controller.effectiveMode(chosen)
                        addAll(
                            pathReadings(
                                ui.waitingForNetwork, null, ui.reachability, ui.tunnelLatencyMs,
                                lastEndpoint = ui.inspectorEndpoint(runningMember), proxyMode = mode == RunMode.PROXY
                            )
                        )
                        ui.connectionError?.let { add(InspectorReading("Причина", it.message, LightGuide.problem)) }
                    }
                    val contextTitle = when (tab) {
                        Tab.PROFILES -> if (expertControl == null) "Проверка пути" else "Эксперт"
                        Tab.ROUTES -> "Область правил"
                        Tab.DIAGNOSTICS -> "Текущий сеанс"
                        Tab.NETWORK -> "Источник наблюдений"
                        Tab.TRACE -> "Проверка пути"
                        Tab.SITE -> "Текущий сеанс"
                        Tab.SETTINGS -> settingContext?.title ?: "Настройки клиента"
                    }
                    val details = when (tab) {
                        Tab.ROUTES -> shownRoutes
                        Tab.SETTINGS -> if (settingContext == null) {
                            ui.saved.settingEffects(
                                ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING }
                            ).readings(null)
                        } else {
                            buildList {
                                val chosen = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }
                                val full = controller.effectiveMode(chosen) == RunMode.FULL_VPN
                                add(InspectorReading("Сеанс", expertControl?.title ?: vpn.text))
                                add(InspectorReading("Выбрана кассета", chosen?.name ?: "Нет выбранной кассеты"))
                                if (chosen != null) {
                                    add(InspectorReading("При следующем запуске кассеты", if (full) "Полный VPN" else "Прокси"))
                                    if (!full && (chosen.modeOverride ?: ui.saved.mode) == RunMode.FULL_VPN.name) {
                                        add(InspectorReading("Для полного VPN", "Нужны права администратора", LightGuide.warning))
                                    } else {
                                        add(
                                            InspectorReading(
                                                "Источник режима",
                                                if (chosen.modeOverride == null) "Общие настройки" else "Свойства кассеты"
                                            )
                                        )
                                    }
                                }
                                when (settingContext) {
                                    SettingPanel.DEFAULTS, SettingPanel.RECOVERY ->
                                        add(
                                            InspectorReading(
                                                "Собственный DNS",
                                                if (chosen?.dnsJson.isNullOrBlank()) "Не задан" else "Есть в кассете"
                                            )
                                        )
                                    SettingPanel.PROXY -> if (tunnel.status == TunnelStatus.RUNNING) {
                                        ui.localProxy?.let { add(InspectorReading("Действующий вход", it.address)) }
                                    }
                                    SettingPanel.INTEGRATION -> {
                                        add(InspectorReading("Запуск при входе", ui.startup?.label ?: "Не проверен"))
                                        add(InspectorReading("Сигнал у края", if (ui.saved.edgeAlert) "Включён" else "Выключен"))
                                    }
                                    SettingPanel.LOGGING -> add(
                                        InspectorReading("Предел журнала", ui.saved.journalMaxMb.toString() + " МБ")
                                    )
                                    SettingPanel.UPDATES -> add(InspectorReading("Сборка", APP_VERSION))
                                    SettingPanel.APPEARANCE -> add(InspectorReading("Масштаб", ui.saved.interfaceScale.toString() + " %"))
                                    else -> Unit
                                }
                            }
                        }
                        Tab.NETWORK -> listOf(
                            InspectorReading("Система", "Windows"),
                            InspectorReading("Сеанс", expertControl?.title ?: vpn.text)
                        )
                        else -> readings
                    }
                    val profile = ui.saved.profiles.firstOrNull { it.id == editorId }
                    val profileReadings = profile?.let {
                        listOf(
                            InspectorReading("Конфиг", it.name),
                            InspectorReading("Источник", it.selectedOutbound?.type?.uppercase() ?: "—"),
                            InspectorReading("Изменения", if (editorDirty) "Черновик" else "Сохранено")
                        )
                    }
                    if (dockInspector) PaneGrip(false, panes)
                    DesktopInspector(
                        if (profile == null) contextTitle else "Свойства профиля", profileReadings ?: details, null,
                        inspectorOpen && !panes.canDockInspector, { inspectorOpen = false }, dockInspector, panes.inspector,
                        if (tab == Tab.PROFILES && profile == null) ({ navigate { tab = Tab.DIAGNOSTICS } }) else null,
                        if (expertControl == null && profile == null && tab != Tab.TRACE) ::openTrace else null
                    )
                }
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
    commands.Dialogs(controller, ui.saved)
}

/** File and settings commands use the same controller in both modes. Keep VPN status on its own panel. */
@Composable
internal fun ExpertFeedback(controller: DesktopController, shelfHidden: Boolean) {
    val ui by controller.state.collectAsState()
    val pending by controller.libraryUndo.collectAsState()
    val action = ui.action
    if (action == null && !(shelfHidden && pending != null)) return
    Surface(
        Modifier.padding(8.dp).widthIn(max = 590.dp), color = LightGuide.panel,
        shape = RoundedCornerShape(8.dp), shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (action != null) {
                InfoBar(action.text, null, muted, Modifier.testTag("expert_action_feedback")) {
                    InstrumentAuxKey(
                        { controller.dismissMessage(action.text, action) },
                        Modifier.testTag("expert_action_close"),
                    ) { Text("Закрыть") }
                }
            }
            if (shelfHidden) UndoOnShelf(controller)
        }
    }
}

@Composable
private fun DesktopNotices(
    ui: DesktopUiState,
    tunnel: TunnelSnapshot,
    holding: Boolean,
    tab: Tab,
    controller: DesktopController,
    shelfHidden: Boolean,
    modifier: Modifier,
    onReviewExpert: (() -> Unit)?
) {
    val status = if (holding) {
        HomeWords.HOLDING
    } else {
        (if (tunnel.status == TunnelStatus.RUNNING) ui.healthMessage else tunnel.message).ifBlank { "Готово к подключению" }
    }
    val progress = ui.changingConnection || tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RECONNECTING)
    val message = ui.message.takeIf {
        it.isNotBlank() &&
            it != status &&
            it !in plainStates &&
            (ui.action != null || (!(tab == Tab.PROFILES && progress) && ui.connectionError == null))
    }
    val pending by controller.libraryUndo.collectAsState()
    val warning = listOfNotNull(ui.guardProblem, ui.resumeWarning, ui.networkWarning.takeIf(String::isNotBlank))
        .distinct().joinToString("\n")
    var warningClosed by remember(warning) { mutableStateOf(false) }
    val notice = listOfNotNull(warning.takeUnless { warningClosed || it.isBlank() }, message).distinct().joinToString("\n")
    if (notice.isBlank() && !(shelfHidden && pending != null)) return
    Surface(
        modifier.padding(12.dp).widthIn(max = 590.dp), color = LightGuide.panel,
        shape = RoundedCornerShape(8.dp), shadowElevation = 6.dp
    ) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val review = onReviewExpert.takeIf { !warningClosed && ui.resumeIssue?.expert == true }
            val dismiss: () -> Unit = {
                warningClosed = true
                if (message != null) controller.dismissMessage(message, ui.action)
            }
            if (notice.isNotBlank()) {
                InfoBar(
                    notice, null,
                    if (!warningClosed && ui.guardProblem != null) {
                        desktopColors.error
                    } else if (!warningClosed &&
                        (ui.networkWarning.isNotBlank() || ui.resumeWarning != null)
                    ) {
                        LightGuide.problem
                    } else {
                        muted
                    }
                ) {
                    if (review == null) InstrumentAuxKey(dismiss) { Text("Закрыть") }
                }
            }
            if (review != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InstrumentAuxKey(dismiss, Modifier.weight(1f)) { Text("Закрыть") }
                    InstrumentCommand(review, Modifier.weight(1.4f).testTag("review_expert_sign_in")) {
                        Text("Открыть схему")
                    }
                }
            }
            if (shelfHidden) UndoOnShelf(controller)
        }
    }
}

@Composable
private fun UndoOnShelf(controller: DesktopController) {
    val pending by controller.libraryUndo.collectAsState()
    pending?.let { item ->
        LaunchedEffect(item) {
            delay(12_000)
            controller.dismissUndo(item)
        }
        LibraryUndoStrip(
            item.message, { controller.undo(item) },
            { controller.dismissUndo(item) }, Modifier.testTag("deleted_bar")
        )
    }
}

@Composable
internal fun ConfigList(
    saved: StoredState,
    tunnel: TunnelSnapshot,
    probes: Map<String, ProbeResult>,
    controller: DesktopController,
    compact: Boolean = false,
    onImport: (String?) -> Unit,
    onGroupRoutes: (String) -> Unit,
    onExportGroup: (StoredGroup) -> Unit,
    onSelect: (WindowsSelection) -> Unit,
    onProfileRoutes: (String) -> Unit = {},
    dockBounds: () -> Rect? = { null },
    onDockHover: (Boolean) -> Unit = {},
    onEditor: ((StoredProfile) -> Unit)? = null,
    siteDrop: SiteReserveDrop? = null,
    choosing: Boolean = false,
    onEndSelection: () -> Unit = {},
    shelfView: DesktopShelfView = remember { DesktopShelfView() },
    expertActive: Boolean = false,
    inspect: ((String, Boolean) -> Unit)? = null,
    addAction: @Composable () -> Unit
) {
    var settingsGroup by remember { mutableStateOf<String?>(null) }
    var folderPage by remember { mutableStateOf(FolderPage.CONNECTION) }
    fun openFolderSettings(groupId: String, page: FolderPage = FolderPage.CONNECTION) {
        folderPage = page
        settingsGroup = groupId
    }
    val management = inspect != null || expertActive
    val picker = if (management) null else confirmedProfileSelection(saved, tunnel, controller, onSelect)
    val activate: (String, Boolean) -> Unit = when {
        inspect != null -> inspect
        expertActive -> { id, folder ->
            if (folder) {
                openFolderSettings(id)
            } else {
                saved.profiles.firstOrNull { it.id == id }?.let { onEditor?.invoke(it) }
            }
        }
        else -> checkNotNull(picker)
    }
    val selectProfile = { id: String -> activate(id, false) }
    val selectFolder = { id: String -> activate(id, true) }
    if (choosing && !management) {
        DesktopCassetteChooser(saved, probes, shelfView, onEndSelection, selectProfile, selectFolder)
        return
    }
    val search = shelfView.search
    val filter = shelfView.filter
    val searchFocus = remember { FocusRequester() }
    var searchActive by remember { mutableStateOf(false) }
    val names = remember(saved.profiles, saved.groups) { saved.libraryLabels() }
    val catalogue = remember(saved.profiles, saved.groups) {
        val folders = saved.groups.associateBy { it.id }
        saved.profiles.map { profile ->
            val owner = folders[profile.groupId]
            LibraryItem(
                profile.id, profile.name, names.owner(profile.id), owner?.connection?.countries?.get(profile.id),
                SubscriptionFolders.owned(profile.subscriptionUrl), profile.selectedOutbound, names.profiles[profile.id]
            )
        }
    }
    val failed = remember(probes) {
        probes.filterValues {
            val check = it.shelfCheck()
            check == ShelfCheck.PATH_DOWN || check == ShelfCheck.SERVER_DOWN
        }.keys
    }
    val found = rememberLibraryResults(catalogue, search, filter, failed, searchActive, names.folders)
    fun resetSearch() {
        shelfView.search = ""
        shelfView.filter = LibraryFilter.ALL
    }
    val grouped = remember(saved.profiles) { saved.profiles.groupBy { it.groupId } }
    saved.groups.firstOrNull { it.id == settingsGroup }?.let { group ->
        FolderConnectionDialog(
            names.folders.getValue(group.id),
            grouped[group.id].orEmpty().map { it.id to names.profiles.getValue(it.id) },
            group.connection, group.autoSwap, folderId = group.id, boostRuntime = controller.boostRuntime,
            readings = { controller.folderReadings() }, liveProfileId = controller.runningProfileId(),
            chooseFolder = picker?.let { available ->
                { swap, policy ->
                    if (available.chooseBoost(group.id, swap, policy)) settingsGroup = null
                }
            },
            applyNow = { swap, policy ->
                if (controller.applyFolderConnection(group.id, swap, policy, saved, tunnel)) settingsGroup = null
            },
            boostSession = BoostSession(
                saved.selectedFolderId, controller.state.value.vpnStatus(tunnel),
                expert = expertActive, launch = BoostLaunch(tunnel.attemptId),
                savedExits = rememberSavedExits(saved.profiles)
            ),
            initialPage = folderPage, close = { settingsGroup = null }
        ) { swap, policy ->
            if (controller.setFolderConnection(group.id, swap, policy, saved)) settingsGroup = null
        }
    }
    var editProfile by remember { mutableStateOf<StoredProfile?>(null) }
    var comparing by remember { mutableStateOf<String?>(null) }
    var subscriptionInfo by remember { mutableStateOf<String?>(null) }
    val subscriptionNotices = if (!choosing && saved.groups.any { SubscriptionFolders.owned(it.subscriptionUrl) }) {
        controller.subscriptionNotices.collectAsState(null).value
    } else {
        null
    }
    saved.groups.firstOrNull { it.id == subscriptionInfo }?.let { folder ->
        folder.subscriptionUrl?.let { url ->
            SubscriptionDetails(
                names.folders.getValue(folder.id),
                url, saved.profiles.count { it.groupId == folder.id },
                controller::subscriptionEntry, controller::refreshSubscription, controller::scheduleSubscription,
                controller::waitForSubscriptionConnection, subscriptionNotices
            ) { subscriptionInfo = null }
        }
    }
    val compare: ((String) -> Unit)? = if (saved.profiles.size > 1) ({ comparing = it }) else null
    comparing?.let { origin ->
        val slots = remember(saved.profiles, saved.groups) {
            saved.profiles.map { profile ->
                val outbound = profile.selectedOutbound
                ComparisonSlot(
                    profile.id, names.profiles.getValue(profile.id),
                    names.owner(profile.id) ?: "Без папки",
                    outbound?.type?.uppercase().orEmpty()
                ) {
                    ProfileFacts.of(
                        outbound, profile.outbounds.size, profile.modeOverride,
                        profile.dnsPolicy, !profile.dnsJson.isNullOrBlank(), !profile.extensionsJson.isNullOrBlank(),
                        SubscriptionFolders.owned(profile.subscriptionUrl)
                    )
                }
            }
        }
        CompareProfiles(origin, slots) { comparing = null }
    }
    val openEditor: (StoredProfile) -> Unit = onEditor ?: { editProfile = it }
    val duplication = rememberProfileCopy()
    fun duplicate(expected: StoredProfile) {
        duplication.start {
            withContext(Dispatchers.IO) { controller.duplicateReviewedProfile(expected) }
        }
    }
    var renameGroup by remember { mutableStateOf<StoredGroup?>(null) }
    var deleteGroup by remember { mutableStateOf<FolderRemoval?>(null) }
    var groupMenu by remember { mutableStateOf<String?>(null) }
    saved.groups.firstOrNull { it.id == groupMenu }?.let { group ->
        val position = saved.groups.indexOfFirst { it.id == group.id }
        val url = group.subscriptionUrl?.takeIf { SubscriptionFolders.owned(it) }
        val members = grouped[group.id].orEmpty()
        val readings = remember(members, probes) { ShelfReadings.of(members) { probes[it.id].shelfCheck() } }
        FolderBench(
            names.folders.getValue(group.id), readings, group.autoSwap, group.id, members.map { it.id }, group.connection,
            BoostSession(saved.selectedFolderId, controller.state.value.vpnStatus(tunnel), expert = expertActive), controller.boostRuntime,
            close = { groupMenu = null }, probe = { controller.probe(members.map { it.id }) },
            settings = { openFolderSettings(group.id) }, boost = { openFolderSettings(group.id, FolderPage.BOOST) },
            swap = { controller.setGroupSwap(group.id, it) }, rules = { onGroupRoutes(group.id) },
            add = if (url == null) ({ onImport(group.id) }) else null,
            subscription = url?.let { { subscriptionInfo = group.id } },
            refresh = url?.let { source -> { controller.refreshSubscription(source) } },
            export = { onExportGroup(group) },
            rename = { renameGroup = group }, remove = { deleteGroup = DesktopLibrary.removal(saved, group) },
            earlier = saved.groups.getOrNull(position - 1)?.let { previous ->
                {
                    controller.reorderGroup(group.id, previous.id, false)
                    Unit
                }
            },
            later = saved.groups.getOrNull(position + 1)?.let { next ->
                {
                    controller.reorderGroup(group.id, next.id, true)
                    Unit
                }
            }
        )
    }
    val expanded = remember(saved.groups, grouped, shelfView.collapsed, shelfView.openEmpty) {
        saved.groups.mapNotNullTo(mutableSetOf()) { group ->
            val closed = if (grouped[group.id].isNullOrEmpty()) group.id !in shelfView.openEmpty else group.id in shelfView.collapsed
            group.id.takeUnless { closed }
        }
    }
    fun openFolder(id: String) {
        shelfView.collapsed = shelfView.collapsed - id
    }
    val profileBounds = remember { mutableStateMapOf<String, Rect>() }
    val groupBounds = remember { mutableStateMapOf<String, Rect>() }
    var rootBounds by remember { mutableStateOf<Rect?>(null) }
    var listBounds by remember { mutableStateOf<Rect?>(null) }
    val libraryPosition = rememberLazyListState(shelfView.firstIndex, shelfView.firstOffset)
    val listState = if (found.filtered) {
        key(search, filter) { rememberLazyListState() }
    } else {
        libraryPosition
    }
    var reveal by remember(listState) { mutableStateOf<LibraryReveal?>(null) }
    RevealExpandedFolder(listState, reveal) { reveal = null }
    fun toggleFolder(id: String) {
        val opening = id !in expanded
        val members = grouped[id].orEmpty()
        if (members.isEmpty()) {
            shelfView.openEmpty = if (opening) shelfView.openEmpty + id else shelfView.openEmpty - id
        } else {
            shelfView.collapsed = if (opening) shelfView.collapsed - id else shelfView.collapsed + id
        }
        reveal = if (opening) {
            val preview = members.take(2).lastOrNull()?.id ?: "empty-folder-$id"
            LibraryReveal("group-$id", preview)
        } else {
            null
        }
    }
    LaunchedEffect(libraryPosition) {
        snapshotFlow { libraryPosition.firstVisibleItemIndex to libraryPosition.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                shelfView.firstIndex = index
                shelfView.firstOffset = offset
            }
    }
    var grip by remember { mutableStateOf<LibraryGrip?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    val draggingId = grip?.takeUnless { it.folder }?.id
    val draggingGroupId = grip?.takeIf { it.folder }?.id
    val dragDelta = pointer - origin
    val density = LocalDensity.current
    fun windowPoint(local: Offset) = local + (listBounds?.topLeft ?: Offset.Zero)
    val profilesById = remember(saved.profiles) { saved.profiles.associateBy { it.id } }
    val groupsById = remember(saved.groups) { saved.groups.associateBy { it.id } }
    fun landing(point: Offset, id: String): LibraryLanding? {
        if (listBounds?.contains(point) != true) return null
        val zones = buildList {
            for ((key, rect) in profileBounds) {
                val profile = profilesById[key] ?: continue
                add(LibraryZone(key, LibraryZoneKind.PROFILE, rect, profile.groupId, key))
            }
            for ((key, rect) in groupBounds) add(LibraryZone(key, LibraryZoneKind.FOLDER, rect, groupId = key))
            rootBounds?.let { add(LibraryZone("root", LibraryZoneKind.UNGROUPED, it)) }
        }
        val destination = libraryLanding(point, zones, id) ?: return null
        if (SubscriptionFolders.owned(profilesById[id]?.subscriptionUrl) ||
            SubscriptionFolders.owned(groupsById[destination.zone.groupId]?.subscriptionUrl) ||
            SubscriptionFolders.owned(profilesById[destination.zone.profileId]?.subscriptionUrl)
        ) {
            return null
        }
        return destination
    }
    val target = draggingId?.let { landing(pointer, it) }
    val hoveredGroup = target?.zone?.takeIf { it.kind == LibraryZoneKind.FOLDER }?.groupId
    val hoveredRoot = target?.zone?.kind == LibraryZoneKind.UNGROUPED
    val overDock = grip != null && dockBounds()?.contains(pointer) == true
    val overProbeSlot = draggingId?.let { siteDrop?.accepts(it) == true } == true && siteDrop?.bounds?.contains(pointer) == true
    val activeSiteDrop by rememberUpdatedState(siteDrop)
    LaunchedEffect(overDock) { onDockHover(overDock) }
    LaunchedEffect(siteDrop, overProbeSlot) { siteDrop?.highlighted = overProbeSlot }
    fun folderNeighbour(point: Offset, id: String) = groupBounds.entries.firstOrNull {
        listBounds?.contains(point) == true && it.key != id && it.value.contains(point)
    }
    val hoveredGroupOrder = draggingGroupId?.let { folderNeighbour(pointer, it) }
    val hint = when {
        overProbeSlot -> "Резерв для замера"
        overDock -> "В слот VPN"
        hoveredGroup != null -> "В папку «${groupsById[hoveredGroup]?.name}»"
        hoveredRoot -> "Без папки"
        target?.zone?.profileId != null -> {
            val side = if (target.after) "После" else "Перед"
            "$side «${profilesById[target.zone.profileId]?.name}»"
        }
        hoveredGroupOrder != null -> if (pointer.y > hoveredGroupOrder.value.center.y) "После папки" else "Перед папкой"
        else -> null
    }
    LaunchedEffect(grip) {
        while (grip != null) {
            val view = listBounds
            if (view != null && view.contains(pointer)) {
                val edge = with(density) { 38.dp.toPx() }
                val speed = when {
                    pointer.y < view.top + edge -> -(view.top + edge - pointer.y) / edge
                    pointer.y > view.bottom - edge -> (pointer.y - view.bottom + edge) / edge
                    else -> 0f
                }
                if (speed != 0f) listState.scrollBy(speed * with(density) { 11.dp.toPx() })
            }
            delay(16)
        }
    }
    fun drop(local: Offset) {
        val source = grip ?: return
        val point = windowPoint(local)
        val probeSlot = activeSiteDrop
        if (probeSlot?.bounds?.contains(point) == true && !source.folder) {
            probeSlot.drop(source.id)
        } else if (dockBounds()?.contains(point) == true) {
            if (!source.folder) {
                selectProfile(source.id)
            } else if (!grouped[source.id].isNullOrEmpty()) {
                selectFolder(source.id)
            }
        } else if (source.folder) {
            folderNeighbour(point, source.id)?.let { controller.reorderGroup(source.id, it.key, point.y > it.value.center.y) }
        } else {
            landing(point, source.id)?.let { place ->
                controller.dropProfile(source.id, place.zone.profileId, place.zone.groupId, place.after)
                place.zone.groupId?.let { openFolder(it) }
            }
        }
        grip = null
    }
    Column(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            when {
                it.type != KeyEventType.KeyDown -> false
                grip != null && it.key == Key.Escape -> {
                    grip = null
                    true
                }
                it.isCtrlPressed && it.key == Key.F && (saved.profiles.isNotEmpty() || saved.groups.isNotEmpty()) -> {
                    searchFocus.requestFocus()
                    true
                }
                it.key == Key.Escape && found.filtered -> {
                    resetSearch()
                    true
                }
                else -> false
            }
        }
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 31.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                hint ?: (ConfigListWords.TITLE + " · " + saved.profiles.size),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (saved.profiles.isNotEmpty()) {
                val checking = found.ids.any { probes[it]?.checking == true }
                GroupActionButton(
                    if (found.filtered) "Проверить найденные конфиги" else "Проверить все конфиги",
                    onClick = { controller.probe(found.ids.toList()) },
                    modifier = Modifier.testTag("library_probe"),
                    enabled = found.ids.isNotEmpty() && !found.preparing && !checking,
                ) { PingGlyph(if (checking) LightGuide.muted else LightGuide.success) }
            }
            addAction()
        }
        if (saved.profiles.isNotEmpty() || saved.groups.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                InstrumentSearch(
                    search, { shelfView.search = it }, "Имя, страна, сервер",
                    Modifier.weight(1f),
                    inputModifier = Modifier.focusRequester(searchFocus).onFocusChanged {
                        searchActive = it.hasFocus
                    }.testTag("library_search")
                )
                LibraryFilterKey(filter, { shelfView.filter = it })
            }
            LibraryMatches(found, filter) { shelfView.filter = LibraryFilter.ALL }
        }
        if (!found.preparing) {
            val counts = remember(found.ids, probes) { ShelfReadings.of(found.ids) { probes[it].shelfCheck() } }
            val target = remember(saved.groups, names, found.ids, saved.selectedFolderId) {
                val enabled = saved.groups.filter { it.connection.boost.enabled }.mapTo(mutableSetOf()) { it.id }
                names.boostTarget(found.ids, saved.selectedFolderId, enabled)
            }
            LibraryChecks(
                counts, filter, names.folders[target], showFailed = { shelfView.filter = LibraryFilter.FAILED },
                openBoost = { if (target != null) openFolderSettings(target, FolderPage.REPORT) }
            )
        }
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = LightGuide.outlineMuted)
        Spacer(Modifier.height(6.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // Reserve the action keys before laying out a nested profile name.
            val condensed = compact && maxWidth < 124.dp + 96.dp * density.fontScale
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().cassetteShelf(listState).onGloballyPositioned { listBounds = it.boundsInWindow() }
                    .libraryPointer(
                        sourceAt = { local ->
                            val point = windowPoint(local)
                            val profile = profileBounds.entries.firstOrNull {
                                it.value.contains(point) &&
                                    point.x < it.value.right - with(density) { 40.dp.toPx() }
                            }
                            val group = groupBounds.entries.firstOrNull {
                                it.value.contains(point) &&
                                    point.x < it.value.right - with(density) { (if (condensed) 40.dp else 72.dp).toPx() }
                            }
                            when {
                                profile != null -> LibraryGrip(profile.key, false)
                                group != null -> LibraryGrip(group.key, true)
                                else -> null
                            }
                        }, begin = { source, local ->
                            origin = windowPoint(local)
                            pointer = origin
                            grip = source
                        },
                        move = { pointer = windowPoint(it) }, finish = { drop(it) }, cancel = { grip = null }
                    ),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                if (saved.profiles.isEmpty() && saved.groups.isEmpty()) {
                    item {
                        EmptySignalPanel(
                            "Библиотека пуста",
                            "Добавь ссылку или выбери файл. Кассету можно будет перенести в папку и поставить в гнездо.",
                            Modifier.testTag("library_empty"), "Импорт", { onImport(null) }, media = true
                        )
                    }
                } else if (found.filtered && !found.preparing && found.ids.isEmpty() && found.folders.isEmpty()) {
                    item {
                        EmptySignalPanel(
                            "Нет совпадений",
                            "Проверьте фильтр или укажите имя, страну, сервер, порт или протокол.",
                            Modifier.testTag("library_empty_filter"), "Сбросить поиск", ::resetSearch, media = true
                        )
                    }
                }
                saved.groups.forEach { group ->
                    val visible = grouped[group.id].orEmpty().filter { it.id in found.ids }
                    if (visible.isEmpty() && group.id !in found.folders) return@forEach
                    item("group-" + group.id) {
                        DisposableEffect(group.id) { onDispose { groupBounds.remove(group.id) } }
                        val groupFocus = remember(group.id) { FocusRequester() }
                        LibraryRow(
                            modifier = Modifier.fillMaxWidth().testTag("library_folder_" + group.id)
                                .onGloballyPositioned { groupBounds[group.id] = it.boundsInWindow() }
                                .insertionEdge(hoveredGroupOrder?.takeIf { it.key == group.id }?.let { pointer.y > it.value.center.y })
                                .graphicsLayer {
                                    translationY = if (draggingGroupId == group.id) dragDelta.y else 0f
                                    shadowElevation = if (draggingGroupId == group.id) 20f else 0f
                                }
                                .focusRequester(groupFocus).focusable()
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                                        deleteGroup = DesktopLibrary.removal(saved, group)
                                        true
                                    } else {
                                        false
                                    }
                                }
                                .clickable {
                                    groupFocus.requestFocus()
                                    when {
                                        management -> selectFolder(group.id)
                                        !grouped[group.id].isNullOrEmpty() -> selectFolder(group.id)
                                        group.subscriptionUrl != null -> openFolderSettings(group.id)
                                        else -> onImport(group.id)
                                    }
                                },
                            selected = !management && saved.selectedFolderId == group.id,
                            lifted = draggingGroupId == group.id,
                            target = hoveredGroup == group.id,
                        ) {
                            val members = grouped[group.id].orEmpty()
                            val readings = remember(members, probes) { ShelfReadings.of(members) { probes[it.id].shelfCheck() } }
                            ShelfFolderHeader(
                                group, names.folders.getValue(group.id),
                                readings, condensed, group.id in expanded, found.filtered,
                                toggle = { toggleFolder(group.id) }, testFolder = { controller.probe(members.map { it.id }) },
                                showMenu = { groupMenu = group.id }
                            )
                        }
                        subscriptionNotices?.get(group.subscriptionUrl)?.let { notice ->
                            SubscriptionNoticeKey(group.id, notice) { subscriptionInfo = group.id }
                        }
                    }
                    if (grouped[group.id].isNullOrEmpty() && found.showEmptyFolder(group.id, group.id in expanded)) {
                        item("empty-folder-" + group.id) {
                            val subscribed = SubscriptionFolders.owned(group.subscriptionUrl)
                            EmptyLibraryFolder(
                                group.id, subscribed,
                                if (choosing) {
                                    null
                                } else {
                                    (
                                        {
                                            if (subscribed) subscriptionInfo = group.id else onImport(group.id)
                                        }
                                        )
                                }
                            )
                        }
                    }
                    items(if (group.id in expanded || found.filtered) visible else emptyList(), key = { it.id }) { profile ->
                        DisposableEffect(profile.id) { onDispose { profileBounds.remove(profile.id) } }
                        ProfileRow(
                            profile,
                            !management &&
                                saved.selectedFolderId == null &&
                                profile.id == saved.selectedProfileId,
                            true, probes[profile.id],
                            canMoveEarlier = grouped[group.id]?.firstOrNull()?.id != profile.id,
                            canMoveLater = grouped[group.id]?.lastOrNull()?.id != profile.id,
                            onProbe = { controller.probe(listOf(profile.id)) },
                            onMove = { controller.moveProfile(profile.id, it) }, compare = compare,
                            onDuplicate = { duplicate(profile) }, onRename = { controller.rename(profile.id, it) },
                            groups = saved.groups.filter { !SubscriptionFolders.owned(it.subscriptionUrl) },
                            onSetGroup = { destination ->
                                if (controller.setGroup(profile.id, destination) && destination != null) openFolder(destination)
                            },
                            allowMount = !management, dragging = draggingId == profile.id,
                            insertionAfter = target?.takeIf {
                                it.zone.profileId == profile.id
                            }?.after,
                            indent = true, dragOffset = dragDelta,
                            onBounds = { profileBounds[profile.id] = it },

                            library = saved, names = names, onDelete = { controller.delete(it) }, compact = compact,
                            condensed = condensed, assignedCountry = group.connection.countries[profile.id],
                            onEdit = { openEditor(profile) }, onRules = { onGroupRoutes(group.id) }
                        ) {
                            selectProfile(profile.id)
                        }
                    }
                }
                items(grouped[null].orEmpty().filter { it.id in found.ids }, key = { it.id }) { profile ->
                    DisposableEffect(profile.id) { onDispose { profileBounds.remove(profile.id) } }
                    ProfileRow(
                        profile,
                        !management &&
                            saved.selectedFolderId == null &&
                            profile.id == saved.selectedProfileId,
                        true, probes[profile.id],
                        canMoveEarlier = grouped[null]?.firstOrNull()?.id != profile.id,
                        canMoveLater = grouped[null]?.lastOrNull()?.id != profile.id,
                        onProbe = { controller.probe(listOf(profile.id)) },
                        onMove = { controller.moveProfile(profile.id, it) }, compare = compare,
                        onDuplicate = { duplicate(profile) }, onRename = { controller.rename(profile.id, it) },
                        groups = saved.groups.filter { !SubscriptionFolders.owned(it.subscriptionUrl) }, onSetGroup = { destination ->
                            if (controller.setGroup(profile.id, destination) && destination != null) openFolder(destination)
                        },
                        allowMount = !management, dragging = draggingId == profile.id,
                        insertionAfter = target?.takeIf {
                            it.zone.profileId == profile.id
                        }?.after,
                        indent = false, dragOffset = dragDelta,
                        onBounds = { profileBounds[profile.id] = it },

                        library = saved, names = names, onDelete = { controller.delete(it) }, compact = compact, condensed = condensed,
                        onEdit = { openEditor(profile) }, onRules = { onProfileRoutes(profile.id) }
                    ) {
                        selectProfile(profile.id)
                    }
                }
                if (draggingId != null) {
                    item("drop-root") {
                        DisposableEffect(Unit) { onDispose { rootBounds = null } }
                        Surface(
                            color = if (hoveredRoot) LightGuide.selection else panel, shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (hoveredRoot) blue else desktopColors.outline),
                            modifier = Modifier.fillMaxWidth().onGloballyPositioned { rootBounds = it.boundsInWindow() }
                        ) {
                            Text("На верхний уровень", color = if (hoveredRoot) blue else muted, modifier = Modifier.padding(14.dp))
                        }
                    }
                }
            }
        }
        if (duplication.visible) {
            duplication.Status(name = { id -> saved.profiles.singleOrNull { it.id == id }?.name }) { id ->
                val profile = controller.state.value.saved.profiles.singleOrNull { it.id == id && it.subscriptionUrl.isNullOrBlank() }
                if (profile != null) openEditor(profile) else controller.showMessage("Копия больше недоступна")
            }
        } else {
            UndoOnShelf(controller)
        }
    }

    renameGroup?.let { group ->
        NameDialog("Название папки", group.name, { renameGroup = null }) {
            controller.renameGroup(group.id, it)
            renameGroup = null
        }
    }
    deleteGroup?.let { target ->
        RemoveLibraryFolder(target, { deleteGroup = null }) {
            controller.deleteGroup(target)
            deleteGroup = null
        }
    }
    editProfile?.let { profile -> DesktopProfileEditor(profile, saved, controller) { editProfile = null } }
}

@Composable
private fun rememberSavedExits(profiles: List<StoredProfile>) = remember(profiles) {
    SavedBoostExits.from(profiles, StoredProfile::id, StoredProfile::selectedOutbound)
}

@Composable
internal fun ProfileHome(
    saved: StoredState,
    tunnel: TunnelSnapshot,
    vpn: VpnStatus,
    probes: Map<String, ProbeResult>,
    tunnelLatencyMs: Long?,
    trace: TraceSnapshot,
    controller: DesktopController,
    onImport: (String?) -> Unit,
    localProxy: LocalProxyAccess?,
    tried: FailoverReport?,
    diagnostics: CoreDiagnostics,
    onOpenRules: (String) -> Unit,
    detail: String? = null,
    connectionError: ConnectionError? = null,
    reducedMotion: Boolean = false,
    runningProfileId: String? = null,
    dockTarget: Boolean = false,
    onDockBounds: (Rect?) -> Unit = {},
    onFirstImport: ((String) -> Unit)? = null,
    onFirstFolder: ((String) -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    onOpenLibrary: ((FocusRequester) -> Unit)? = null,
    cassetteFocus: FocusRequester = remember { FocusRequester() },
    onOpenTrace: (() -> Unit)? = null,
    onNetworkReport: (() -> Unit)? = null,
    onInspectPath: (() -> Unit)? = null,
    onJournal: (() -> Unit)? = null,
    onJournalAt: ((Long) -> Unit)? = null,
    onOpenConfig: ((String) -> Unit)? = null,
    onCheckSite: (() -> Unit)? = null,
    pathReading: PathReading? = controller.pathReading.collectAsState().value,
    sessionTrail: SessionTrail = controller.sessionTrail,
    expertControl: ExpertControl? = null,
    reserveNotBeforeMs: Long? = null,
    replacement: DesktopReplacement? = null,
    dismissReplacement: (DesktopReplacement) -> Unit = controller::dismissReplacement,
) {
    val selected = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
    if (selected == null) {
        val folder = saved.groups.firstOrNull { it.id == saved.selectedFolderId && it.subscriptionUrl == null }
            ?: saved.groups.singleOrNull { it.subscriptionUrl == null }
        FirstProfilePanel(
            onFirstImport ?: { onImport(folder?.id) },
            onFirstFolder ?: {
                controller.addGroup(it)
                Unit
            },
            onRestore ?: {
                chooseTransferFile(controller::showMessage)?.let(controller::importFrom)
                Unit
            },
            folderName = folder?.name, leading = { if (expertControl != null) ExpertControlPanel(expertControl) },
            fileSlot = { receive -> FirstDesktopFile(receive) }
        )
        return
    }
    val active = expertControl == null && vpn.action != VpnAction.CONNECT
    val traceHost = remember(saved, active, runningProfileId, tunnel.attemptId) {
        controller.traceHost(saved, runningProfileId.takeIf { active })
    }
    val mode = controller.runningMode() ?: controller.effectiveMode(selected)
    val proxyMode = mode == RunMode.PROXY
    val changeMode = if (active && mode != controller.effectiveMode(selected)) controller.offerModeApply() else null
    val stop = confirmedSessionStop(vpn, tunnel.attemptId, proxyMode) {
        if (vpn != VpnStatus.ONLINE) {
            controller.disconnect()
        } else if (!controller.disconnectIfCurrent(tunnel.attemptId)) {
            controller.showMessage("Сеанс изменился. Если хотите остановить текущее подключение, снова нажмите кнопку питания.")
        }
    }
    val holding = tried != null
    val names = remember(saved.profiles, saved.groups) { saved.libraryLabels() }
    val group = saved.groups.firstOrNull { it.id == selected.groupId }
    val member = if (expertControl == null &&
        tunnel.status == TunnelStatus.RUNNING &&
        group != null &&
        group.id == saved.selectedFolderId
    ) {
        saved.profiles.firstOrNull { it.id == runningProfileId && it.groupId == group.id } ?: selected
    } else {
        selected
    }
    val currentProbe = probes[member.id]?.takeUnless {
        vpn == VpnStatus.WAITING_NETWORK ||
            it.liveAttempt != null &&
            it.liveAttempt != tunnel.attemptId
    }
    val endpoint = currentProbe?.endpointObservation()
    val failed = vpn == VpnStatus.FAILED
    val statusTitle = vpn.scheduledTitle(pathReading)
    val statusTone = vpnColor(vpn.tone)
    val changed = replacement?.takeIf {
        expertControl == null && tunnel.status == TunnelStatus.RUNNING && it.profileId == runningProfileId
    }
    val link = when {
        expertControl != null -> null
        failed && !active && !holding -> remember { ConsoleLink.Problem() }
        tried == null && vpn == VpnStatus.ONLINE && changed != null && detail.isNullOrBlank() ->
            remember { ConsoleLink.Reserve() }
        else -> null
    }
    // Audit H7: one attention zone, the most important note first and «Ещё N» for the rest.
    val attention = buildList<@Composable () -> Unit> {
        // Same order as the phone: the error card first, then the hold report with its buttons inside.
        if (link is ConsoleLink.Problem) {
            add { HomeFailedCard(connectionError, tunnel.message, controller, onOpenRules, onOpenLibrary) }
        }
        tried?.takeIf { expertControl == null }?.let { report ->
            add {
                val guard by controller.guardState.collectAsState()
                FailoverReportCard(report, trafficBoundary(mode, guard)) {
                    HoldActions(proxyMode, onOpenLibrary, stop)
                }
            }
        }
        changed?.let { notice ->
            add {
                FailoverNotice(notice.fromName, notice.toName, notice.groupName, vpn == VpnStatus.ONLINE) {
                    dismissReplacement(notice)
                }
            }
        }
        if (hasSkippedConditions(saved, selected)) add { HomeSkippedConditions(saved, selected) }
        if (changeMode != null) {
            add { PendingModeChange(controller, mode, changeMode) }
        } else if (expertControl == null && proxyMode) {
            add {
                if ((selected.modeOverride ?: saved.mode) == RunMode.FULL_VPN.name && !WindowsElevation.isElevated) {
                    HomeNote(
                        "Для VPN нужны права администратора. Сейчас доступен только прокси. Запросить права можно в настройках подключения."
                    )
                } else {
                    HomeNote(HomeWords.PROXY_NOTE)
                }
            }
        }
    }
    var attentionOpen by remember { mutableStateOf(false) }
    val traceAnchor = remember { BringIntoViewRequester() }
    val boost = group?.takeIf { it.id == saved.selectedFolderId }?.let { folder ->
        val members = remember(names, folder.id) {
            saved.profiles.filter { it.groupId == folder.id }.map { it.id to names.profiles.getValue(it.id) }
        }
        homeBoostSlot(
            names.folders.getValue(folder.id), folder.id, members, folder.connection, folder.autoSwap,
            BoostSession(
                folder.id, vpn, expertControl != null,
                BoostLaunch(tunnel.attemptId), rememberSavedExits(saved.profiles)
            ),
            controller.boostRuntime
        ) { swap, policy, reconnect ->
            if (reconnect) {
                controller.applyFolderConnection(folder.id, swap, policy, saved, tunnel)
            } else {
                controller.setFolderConnection(folder.id, swap, policy, saved)
            }
        }
    }
    val inspection = onOpenConfig?.let { edit ->
        rememberCassetteInspection(
            saved.selectedFolderId,
            if (expertControl == null) vpn.text else "Обычный режим · не запущен", { onOpenRules(routeOwner(member)) },
            { edit(member.id) }, configName = names.profiles.getValue(member.id), configId = member.id
        )
    }
    val meter = sessionMeterSlot(sessionTrail, onJournal, onJournalAt)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 826.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            HomeConsoleHeading("Пульт", traceAnchor.takeIf { traceHost.isNotBlank() }, onCheckSite)
            val hint = reserveWaitHint(vpn, reserveNotBeforeMs)
                ?: vpn.consoleHint(tried?.nextRetry.takeUnless { vpn == VpnStatus.RESERVE_WAIT }, pathReading)
                ?: detail?.takeIf { it.isNotBlank() && it != statusTitle && !failed }
                ?: when (vpn) {
                    VpnStatus.ONLINE -> when {
                        changed != null -> HomeWords.RESERVE_ACTIVE
                        proxyMode -> "Прокси отвечает"
                        else -> "Туннель активен"
                    }
                    VpnStatus.OFF -> "Кассета установлена"
                    VpnStatus.FAILED -> connectionError?.message?.let { UserText.clean(it, "") }
                        ?.takeIf { it.isNotBlank() } ?: CoreFailureWords.title(tunnel.message)
                    else -> null
                }
            val source: @Composable () -> Unit = {
                HomeProfileLine(
                    saved, names, member, group, proxyMode, cassetteFocus, onOpenLibrary.takeIf { expertControl == null },
                    dockTarget = dockTarget && expertControl == null, onDockBounds = onDockBounds,
                    inspection = inspection,
                    latencyMs = (endpoint as? EndpointObservation.Answer)?.millis.takeIf { expertControl == null },
                    activeExit = names.profiles.getValue(member.id).takeIf {
                        expertControl == null && member.id == runningProfileId && vpn != VpnStatus.WAITING_NETWORK
                    },
                    verified = expertControl == null && vpn == VpnStatus.ONLINE && runningProfileId == member.id,
                    reducedMotion = reducedMotion
                )
            }
            if (expertControl != null) {
                ExpertControlPanel(expertControl, sourceControl = boost, source = source)
            } else {
                ConnectionConsole(
                    statusTitle, hint, statusTone,
                    link = link,
                    sourceControl = boost,
                    meter = meter,
                    actionLabel = if (holding || failed) {
                        null
                    } else {
                        when (vpn.action) {
                            VpnAction.CONNECT -> "Подключить"
                            VpnAction.DISCONNECT -> "Отключить"
                            VpnAction.WAIT -> null
                        }
                    },
                    elapsed = sessionElapsed(
                        tunnel.runningSinceEpochMs.takeIf { tunnel.status == TunnelStatus.RUNNING }
                    ),
                    power = { diameter ->
                        ConnectionPower(vpn, statusTitle, reducedMotion, diameter, proxyMode) {
                            when (vpn.action) {
                                VpnAction.CONNECT -> controller.connect()
                                VpnAction.DISCONNECT -> stop()
                                VpnAction.WAIT -> Unit
                            }
                        }
                    }, source = source
                )
            }
            if (expertControl == null) {
                ConnectionPathStrip(
                    network = if (vpn == VpnStatus.WAITING_NETWORK) "Нет связи" else "Исходная",
                    scheme = group?.name ?: "Конфига",
                    exit = vpn.exitLabel(proxyMode),
                    openNetwork = onNetworkReport,
                    openScheme = { onOpenRules(routeOwner(selected)) },
                    openExit = onInspectPath,
                )
            }
            if (attention.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().testTag("home_attention"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (link != null) Box(link.target) { attention.first()() } else attention.first()()
                    if (attention.size > 1) {
                        if (attentionOpen) attention.drop(1).forEach { it() }
                        InstrumentAuxKey(onClick = { attentionOpen = !attentionOpen }, modifier = Modifier.testTag("home_attention_more")) {
                            Text(if (attentionOpen) HomeWords.ATTENTION_LESS else HomeWords.attentionMore(attention.size - 1))
                        }
                    }
                }
            }
            if (expertControl == null && proxyMode && tunnel.status == TunnelStatus.RUNNING && localProxy != null) {
                RunningProxyKey(localProxy, LocalUserCopy.current)
            }
            if (traceHost.isNotBlank()) {
                HomeTracePanel(onOpenTrace, traceAnchor) {
                    HopJourney(trace.forHost(traceHost), traceHost, controller.tracer::cancel) { controller.traceServer(traceHost) }
                }
            }
            ProfileDnsPanel(
                member.dnsJson, member.selectedOutbound?.tag ?: "proxy",
                DnsPolicy.fromStorage(member.dnsPolicy.takeUnless { it == "SYSTEM" } ?: saved.defaultDnsPolicy),
                saved.directDnsServer
            )
            // While LerNET holds the tunnel the report says what was tried; the checks would only repeat it.
            if (expertControl == null && !holding) {
                HomeLinkPanel(
                    saved, member, tunnel, vpn, currentProbe, tunnelLatencyMs, diagnostics,
                    controller, proxyMode, sessionTrail
                )
            }
        }
    }
}

@Composable
private fun HomeProfileLine(
    saved: StoredState,
    names: LibraryLabels,
    selected: StoredProfile,
    group: StoredGroup?,
    proxyMode: Boolean,
    focus: FocusRequester,
    onOpenLibrary: ((FocusRequester) -> Unit)?,
    latencyMs: Long?,
    activeExit: String?,
    verified: Boolean,
    reducedMotion: Boolean,
    dockTarget: Boolean,
    onDockBounds: (Rect?) -> Unit,
    inspection: CassetteInspection?
) {
    val directory = group?.takeIf { it.id == saved.selectedFolderId }
    DisposableEffect(Unit) { onDispose { onDockBounds(null) } }
    Box {
        ProfileSelector(
            name = names.folders[directory?.id] ?: names.profiles.getValue(selected.id),
            subtitle = directory?.let { orderLabel(it.connection.order) }
                ?: HomeWords.profileSubtitle(names.folders[group?.id], group?.autoSwap == true, proxyMode),
            paperSubtitle = directory?.let { orderLabel(it.connection.order) }
                ?: HomeWords.paperSubtitle(names.folders[group?.id], group?.autoSwap == true, proxyMode),
            modifier = Modifier.then(if (inspection == null) Modifier.focusRequester(focus) else Modifier)
                .onGloballyPositioned { onDockBounds(it.boundsInWindow()) },
            dropTarget = dockTarget,
            changeLabel = "Выбрать кассету",
            onChoose = onOpenLibrary?.let { open -> { open(focus) } },
            sourceId = directory?.let { "folder/${it.id}" } ?: "profile/${selected.id}", folder = directory != null,
            assignedCountry = group?.connection?.countries?.get(selected.id), outboundJson = selected.selectedOutbound?.singBoxJson,
            activeExit = activeExit, latencyMs = latencyMs, verified = verified, reducedMotion = reducedMotion,
            inspection = inspection, chooseModifier = Modifier.focusRequester(focus),
        )
    }
}

@Composable
internal fun PendingModeChange(controller: DesktopController, mode: RunMode, request: WindowsModeApply?) {
    if (request == null) return
    var confirm by remember(request.generation, request.saved) { mutableStateOf<WindowsModeApply?>(null) }
    confirm?.let { offer ->
        ModeChangeDialog(offer.mode == RunMode.PROXY, { confirm = null }) {
            if (confirm === offer) {
                confirm = null
                controller.applyMode(offer)
            }
        }
    }
    Panel(Modifier.testTag("home_mode_pending")) {
        Text(
            if (mode == RunMode.PROXY) {
                "Сейчас работает прокси. При следующем подключении включится VPN."
            } else {
                "Сейчас работает VPN. При следующем подключении включится прокси."
            }
        )
        InstrumentAuxKey({ confirm = request }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_apply_mode")) {
            Text("Применить сейчас")
        }
    }
}

/** The phone's error card: what failed, «Подробнее» with the technical line, «Повторить», «Другой конфиг», the journal. */
@Composable
private fun HomeFailedCard(
    error: ConnectionError?,
    technical: String,
    controller: DesktopController,
    onOpenRules: (String) -> Unit,
    onOpenLibrary: ((FocusRequester) -> Unit)?
) {
    val safeTechnical = remember(technical) { SecretRedactor.redact(technical) }
    val title = (error?.message ?: safeTechnical.takeIf { it.isNotBlank() && it !in plainStates })
        ?.let { UserText.clean(it, CoreFailureWords.title(it)) }?.takeIf { it.isNotBlank() } ?: HomeWords.FAILED
    val detail = safeTechnical.takeIf { it.isNotBlank() && it != title && it !in plainStates }
    val copy = LocalUserCopy.current
    var expanded by remember(error, technical) { mutableStateOf(false) }
    val onCard = ButtonDefaults.textButtonColors(contentColor = desktopColors.onErrorContainer)
    Surface(
        color = desktopColors.errorContainer, contentColor = desktopColors.onErrorContainer, shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("connection_error_card")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (detail != null) {
                InstrumentAuxKey(
                    colors = onCard,
                    onClick = { expanded = !expanded }
                ) { Text(if (expanded) HomeWords.HIDE_DETAILS else HomeWords.DETAILS) }
                if (expanded) {
                    Text(detail, fontSize = 12.sp)
                    InstrumentAuxKey(colors = onCard, onClick = {
                        controller.showMessage(if (copy(detail)) "Подробности скопированы" else "Буфер обмена недоступен")
                    }) { Text("Скопировать") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InstrumentCommand(
                    onClick = {
                        controller.dismissConnectionError()
                        controller.connect()
                    }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = desktopColors.error, contentColor = desktopColors.onError)
                ) {
                    Text(HomeWords.RETRY)
                }
                if (onOpenLibrary != null) {
                    val focus = remember { FocusRequester() }
                    InstrumentKey(
                        onClick = { onOpenLibrary(focus) },
                        modifier = Modifier.weight(1f).focusRequester(focus)
                    ) { Text(HomeWords.OTHER_CONFIG) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.routeOwnerId?.let { owner ->
                    InstrumentAuxKey(
                        colors = onCard,
                        onClick = {
                            controller.dismissConnectionError()
                            onOpenRules(owner)
                        }
                    ) { Text("Открыть правила") }
                }
                InstrumentAuxKey(colors = onCard, onClick = {
                    chooseJournalTarget(controller)
                }) { Text("Сохранить журнал") }
            }
        }
    }
}

/** A plain note in the attention zone (the phone's ProxyModeNote). */
@Composable
private fun HomeNote(text: String) {
    Surface(color = panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(text, color = muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(14.dp))
    }
}

/** "Связь" shows the measured path of the member currently mounted in the slot. */
@Composable
private fun HomeLinkPanel(
    saved: StoredState,
    selected: StoredProfile,
    tunnel: TunnelSnapshot,
    vpn: VpnStatus,
    probe: ProbeResult?,
    tunnelLatencyMs: Long?,
    diagnostics: CoreDiagnostics,
    controller: DesktopController,
    proxyMode: Boolean,
    sessionTrail: SessionTrail
) {
    val running = tunnel.status == TunnelStatus.RUNNING
    val idle = vpn == VpnStatus.OFF || vpn == VpnStatus.FAILED
    val checking = probe?.checking == true || probe?.budgetWaitMs != null
    val offline = vpn == VpnStatus.WAITING_NETWORK
    var review by remember(saved, idle, checking, tunnel.attemptId) { mutableStateOf<WindowsSelection?>(null) }
    // The same rows, words and rules as the phone's LinkCard (shared HomeWords); no tooltip with protocol names.
    Panel(Modifier.fillMaxWidth().testTag("home_link_card"), compact = true) {
        if (offline) {
            LinkWithoutNetwork(HomeWords.LINK_TITLE)
            return@Panel
        }
        LinkCheckHeader(
            HomeWords.LINK_TITLE,
            if (checking) HomeWords.CHECKING_BUTTON else LinkCheck.GENTLE_LABEL,
            !checking && (running || idle), !checking && idle, running, { controller.probe(listOf(selected.id)) }, {
                review = controller.selection(saved, selected.id, false, tunnel)
            }
        )
        review?.let { offer ->
            key(offer) {
                FullProbeDialog(offer.profile.name, { if (review === offer) review = null }) {
                    if (review === offer) {
                        review = null
                        controller.probeFull(offer)
                    }
                }
            }
        }
        probe?.budgetWaitMs?.let { wait ->
            Text(BudgetNotice.full(wait, expert = false), color = muted, fontSize = 12.sp)
        }
        val liveProbe = probe?.takeIf { running && !checking && !it.diagnostic && it.liveAttempt == tunnel.attemptId }
        val latency = tunnelLatencyMs ?: liveProbe?.tunnelLatencyMs
        val reading = HomeWords.tunnelReading(vpn, latency)
        LinkReading(
            if (proxyMode) HomeWords.INTERNET_PROXY else HomeWords.INTERNET, reading.text,
            good = reading.tone == VpnTone.GOOD, bad = reading.tone == VpnTone.BAD
        )
        HorizontalDivider(color = desktopColors.outlineVariant)
        val direct = probe?.endpointObservation()
        LinkReading(
            HomeWords.SERVER,
            when (direct) {
                EndpointObservation.Checking -> HomeWords.CHECKING
                is EndpointObservation.Answer -> HomeWords.answers(direct.millis)
                is EndpointObservation.NoAnswer -> HomeWords.NO_ANSWER
                null -> HomeWords.UNCHECKED
            },
            good = direct is EndpointObservation.Answer, bad = direct is EndpointObservation.NoAnswer
        )
        if (idle && probe?.diagnostic == true && probe.pathMeasured && !checking) {
            val result = HomeWords.lastDiagnostic(probe.tunnelLatencyMs)
            HorizontalDivider(color = desktopColors.outlineVariant)
            LinkReading(HomeWords.DIAGNOSTIC_PATH, result.text, result.tone == VpnTone.GOOD, result.tone == VpnTone.BAD)
        }
        if (probe?.interrupted == true) {
            Text(probe.message, color = muted, fontSize = 12.sp)
        }
        HomeWords.distinctCheck(reading, liveProbe?.pathMeasured == true, liveProbe?.tunnelLatencyMs)?.let { result ->
            HorizontalDivider(color = desktopColors.outlineVariant)
            LinkReading(
                if (proxyMode) HomeWords.LAST_PROXY_CHECK else HomeWords.LAST_TUNNEL_CHECK,
                result.text, result.tone == VpnTone.GOOD, result.tone == VpnTone.BAD
            )
        }
        if (running) {
            HorizontalDivider(color = desktopColors.outlineVariant)
            LinkTrafficReadings(
                sessionTrail, selected.id, tunnel.attemptId,
                unavailable = HomeWords.NO_COUNTERS.takeIf { diagnostics.error.isNotBlank() }
            )
        }
    }
}

internal fun hopsCount(n: Int): String {
    val word = when {
        n % 100 in 11..14 -> "узлов"
        n % 10 == 1 -> "узел"
        n % 10 in 2..4 -> "узла"
        else -> "узлов"
    }
    return "$n $word"
}

/** Words that only name the state; the home already shows the state under the button. */
private val plainStates = setOf("Отключено", "Подключено", "Подключаемся…", "Готово к подключению")

/** One extra line under the state on the home, only when it says something the state itself does not. */
private fun homeDetail(ui: DesktopUiState, tunnel: TunnelSnapshot, holding: Boolean): String? = when {
    holding -> null
    // As on the phone: «Подключаемся…» is enough; «Готовим/Запускаем VPN» only restated it.
    tunnel.status == TunnelStatus.STARTING -> null
    ui.changingConnection || tunnel.status == TunnelStatus.RECONNECTING ->
        ui.message.takeIf { ui.action == null && it.isNotBlank() && it !in plainStates } ?: tunnel.message.takeIf { it !in plainStates }
    tunnel.status == TunnelStatus.RUNNING && ui.reachability != TunnelReachability.VERIFIED -> ui.healthMessage
    tunnel.status == TunnelStatus.FAILED -> tunnel.message
    else -> null
}?.let { UserText.clean(it, "") }?.takeIf { it.isNotBlank() }

internal fun configCount(n: Int): String = ConfigListWords.configCount(n)

private fun routeOwner(profile: StoredProfile): String = profile.groupId?.let { "grp_$it" } ?: profile.id

/** Mockup 10: while LerNET holds the tunnel the person can pick a config from another folder or switch VPN off. */
@Composable
private fun HoldActions(proxy: Boolean, onOpenLibrary: ((FocusRequester) -> Unit)?, stop: () -> Unit) {
    if (onOpenLibrary != null) {
        val focus = remember { FocusRequester() }
        InstrumentKey(onClick = { onOpenLibrary(focus) }, modifier = Modifier.fillMaxWidth().focusRequester(focus)) {
            Text(HomeWords.OTHER_FOLDER)
        }
    }
    InstrumentKey(onClick = stop, modifier = Modifier.fillMaxWidth()) {
        Text(if (proxy) HomeWords.TURN_OFF_PROXY else HomeWords.TURN_OFF)
    }
    if (!proxy) Text(HomeWords.TURN_OFF_NOTE, color = muted, fontSize = 12.sp, lineHeight = 16.sp)
}

private fun hasSkippedConditions(saved: StoredState, selected: StoredProfile): Boolean {
    val owner = routeOwner(selected)
    val rules = saved.rules.filter { it.profileId == owner }
    return DesktopRouteTree.platformInactiveIds(rules).isNotEmpty()
}

/** Mockup 10: a branch that depends on Android apps cannot match here; say so instead of silently skipping it. */
@Composable
private fun HomeSkippedConditions(saved: StoredState, selected: StoredProfile) {
    val owner = routeOwner(selected)
    val rules = saved.rules.filter { it.profileId == owner }
    val inactive = remember(rules) { DesktopRouteTree.platformInactiveIds(rules) }
    val top = rules.filter { it.id in inactive && it.parentId !in inactive }
    if (top.isEmpty()) return
    Panel(Modifier.testTag("skipped_conditions")) {
        Text("Пропущенные условия", fontWeight = FontWeight.SemiBold)
        top.take(5).forEach { rule ->
            Text(
                "«${rule.title.ifBlank { "Без названия" }}»: условие для Android-приложений в Windows не работает",
                fontSize = 12.sp, lineHeight = 16.sp
            )
        }
        if (top.size > 5) Text("и ещё ${top.size - 5}", color = muted, fontSize = 12.sp)
        Text(
            "Такие ветки пропускаются на этом компьютере вместе с вложенными правилами; на Android они работают.",
            color = muted, fontSize = 12.sp, lineHeight = 16.sp
        )
    }
}

@Composable
private fun SegmentedChoice(
    choices: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean = true,
    onSelect: (String) -> Unit
) {
    val keys = choices.map { it.first }
    if (selected in keys) {
        InstrumentTabs(
            keys, selected, { id -> choices.first { it.first == id }.second },
            onSelect, enabled = { enabled }, minKeyHeight = 42.dp
        )
    }
}

@Composable
private fun ConnectionPower(vpn: VpnStatus, title: String, reducedMotion: Boolean, diameter: Dp, proxy: Boolean, onClick: () -> Unit) {
    ConnectionPowerButton(
        action = when (vpn.action) {
            VpnAction.DISCONNECT -> if (proxy) "Отключить прокси" else "Отключить VPN"
            VpnAction.CONNECT -> if (proxy) "Подключить прокси" else "Подключить VPN"
            VpnAction.WAIT -> VpnStatus.STOPPING.text
        },
        status = title,
        signal = vpnColor(vpn.tone),
        lit = vpn != VpnStatus.OFF,
        pending = vpn.isAwaitingResult,
        enabled = vpn.action != VpnAction.WAIT,
        diameter = diameter,
        reducedMotion = reducedMotion,
        onClick = onClick,
    )
}

private fun Modifier.insertionEdge(after: Boolean?): Modifier = if (after == null) {
    this
} else {
    drawWithContent {
        drawContent()
        val y = if (after) size.height - 2.dp.toPx() else 2.dp.toPx()
        drawLine(LightGuide.accent, Offset(3.dp.toPx(), y), Offset(size.width - 3.dp.toPx(), y), 2.dp.toPx())
        drawCircle(LightGuide.accent, 3.dp.toPx(), Offset(4.dp.toPx(), y))
    }
}

@Composable
private fun ShelfFolderHeader(
    group: StoredGroup,
    displayName: String,
    readings: ShelfReadings,
    condensed: Boolean,
    expanded: Boolean,
    searching: Boolean,
    toggle: () -> Unit,
    testFolder: () -> Unit,
    showMenu: () -> Unit,
) {
    val glyph: @Composable () -> Unit = {
        if (SubscriptionFolders.owned(group.subscriptionUrl)) SubscriptionGlobe() else FolderGlyph()
        Spacer(Modifier.width(6.dp))
    }
    val probe: @Composable () -> Unit = {
        if (readings.total > 0) {
            GroupActionButton(
                "Проверить серверы папки",
                onClick = testFolder, enabled = readings.pending == 0
            ) { PingGlyph(it) }
        }
    }
    val menu: @Composable () -> Unit = {
        GroupActionButton(
            "Действия с папкой", onClick = showMenu,
            modifier = Modifier.testTag("library_folder_actions_" + group.id)
        ) {
            KeyIcon(KeyGlyph.MoreVertical, tint = it)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 1.dp, end = 5.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FolderDisclosure(
            expanded || searching, toggle,
            "library_expand_" + group.id, enabled = !searching
        )
        if (!condensed) glyph()
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (condensed) glyph()
                Text(displayName, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            }
            LibraryFolderReadings(readings, group.autoSwap)
        }
        if (condensed) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                menu()
                probe()
            }
        } else {
            probe()
            Spacer(Modifier.width(2.dp))
            menu()
        }
    }
}

@Composable
private fun GroupActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable (Color) -> Unit
) {
    TooltipArea(tooltip = { HoverHint(label) }) {
        InstrumentIconKey(
            onClick,
            modifier.size(32.dp).semantics { contentDescription = label },
            enabled = enabled
        ) { icon(LightGuide.ink) }
    }
}

@Composable
internal fun HoverHint(text: String) {
    Surface(color = LightGuide.elevated, shape = RoundedCornerShape(6.dp), shadowElevation = 4.dp) {
        Text(text, color = desktopColors.onSurface, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
    }
}

@Composable
private fun PingGlyph(color: Color) {
    // Audit A3: a pulse line means «check», unlike ⇅ which reads as «sort».
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.7.dp.toPx()
        val y = size.height * .55f
        val points = listOf(
            Offset(size.width * .06f, y), Offset(size.width * .30f, y), Offset(size.width * .40f, size.height * .25f),
            Offset(size.width * .52f, size.height * .85f), Offset(size.width * .62f, size.height * .40f),
            Offset(size.width * .70f, y), Offset(size.width * .94f, y),
        )
        points.zipWithNext().forEach { (a, b) -> drawLine(color, a, b, stroke, cap = StrokeCap.Round) }
    }
}

@Composable
internal fun FolderGlyph() = LibraryMediaGlyph(folder = true)

@Composable
internal fun ProfileGlyph() = LibraryMediaGlyph(folder = false)

@Composable
private fun ProfileRow(
    profile: StoredProfile,
    selected: Boolean,
    enabled: Boolean,
    probe: ProbeResult?,
    onProbe: () -> Unit,
    compare: ((String) -> Unit)?,
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    onMove: (Int) -> Unit,
    onDuplicate: () -> Unit,
    onRename: (String) -> Unit,
    groups: List<StoredGroup>,
    onSetGroup: (String?) -> Unit,
    allowMount: Boolean,
    dragging: Boolean,
    insertionAfter: Boolean?,
    indent: Boolean,
    dragOffset: Offset,
    onBounds: (Rect) -> Unit,
    library: StoredState,
    names: LibraryLabels,
    onDelete: (DesktopProfileRemoval) -> Unit,
    compact: Boolean = false,
    condensed: Boolean = false,
    assignedCountry: String? = null,
    onEdit: () -> Unit = {},
    onRules: () -> Unit = {},
    onClick: () -> Unit
) {
    val displayName = names.profiles.getValue(profile.id)
    var menu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf(false) }
    var pendingDelete by remember(profile) { mutableStateOf<DesktopProfileRemoval?>(null) }
    fun requestDelete() {
        pendingDelete = DesktopProfileRemoval(profile, library)
    }
    pendingDelete?.let { target ->
        if (target.matches(library)) {
            RemoveProfileDialog(
                displayName, target.ruleCount, profile.groupId != null, { pendingDelete = null },
                {
                    pendingDelete = null
                    onDelete(target)
                },
            )
        } else {
            SideEffect { pendingDelete = null }
        }
    }
    val focus = remember { FocusRequester() }
    val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
    val rowModifier = Modifier.fillMaxWidth().padding(
        start = when {
            !indent -> 0.dp
            condensed -> 14.dp
            else -> 28.dp
        }
    ).testTag(
        "library_profile_" + profile.id
    )
        .onGloballyPositioned { onBounds(it.boundsInWindow()) }
    LibraryRow(
        modifier = rowModifier.insertionEdge(insertionAfter)
            .graphicsLayer {
                translationY = if (dragging) dragOffset.y else 0f
                shadowElevation = if (dragging) 20f else 0f
            }
            .focusRequester(focus).focusable()
            .onPreviewKeyEvent { event ->
                if (owned) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                    requestDelete()
                    true
                } else {
                    false
                }
            }
            .clickable(enabled = enabled && !dragging) {
                focus.requestFocus()
                onClick()
            },
        selected = selected, lifted = dragging,
    ) {
        Column(
            Modifier.padding(
                start = if (condensed) 7.dp else 12.dp,
                end = 8.dp,
                top = if (compact) 6.dp else 10.dp,
                bottom = if (compact) 6.dp else 10.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!condensed) {
                    ProfileGlyph()
                    Spacer(Modifier.width(9.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        displayName, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    )
                    LibraryProfileDetails(profile.name, assignedCountry, profile.selectedOutbound?.singBoxJson, showCassette = condensed) {
                        if (!compact) return@LibraryProfileDetails
                        // One short line under the name, word for word as the phone's drawer (shared ConfigCheckWords).
                        if (probe == null) {
                            profile.selectedOutbound?.type?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    it.uppercase(), style = MaterialTheme.typography.labelSmall,
                                    color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        configCheckLine(probe)?.let { line ->
                            CompactLabel(
                                line.text, line.compactText,
                                color = when (line.tone) {
                                    ConfigCheckWords.Tone.OK -> green
                                    ConfigCheckWords.Tone.BAD -> desktopColors.error
                                    ConfigCheckWords.Tone.NEUTRAL -> muted
                                },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = if (probe?.budgetWaitMs != null) 2 else 1,
                            )
                        }
                    }
                }
                Box {
                    InstrumentIconKey(
                        onClick = { menu = true },
                        modifier = Modifier.size(32.dp).testTag(
                            "library_manage_" +
                                profile.id
                        ).semantics { contentDescription = "Действия с конфигом " + displayName }
                    ) {
                        KeyIcon(KeyGlyph.MoreVertical)
                    }
                    if (menu) {
                        CassetteBench(
                            profile.name, profile.selectedOutbound?.type?.uppercase() ?: "Конфиг",
                            names.owner(profile.id) ?: if (owned) "Подписка" else "Без папки",
                            configCheckLine(probe)?.text ?: "Нет измерения", probe?.checking == true,
                            displayName = displayName,
                            close = { menu = false }, probe = onProbe, copy = {
                                menu = false
                                onDuplicate()
                            },
                            compare = compare?.let { open ->
                                {
                                    menu = false
                                    open(profile.id)
                                }
                            },
                            edit = if (owned) {
                                null
                            } else {
                                (
                                    {
                                        menu = false
                                        onEdit()
                                    }
                                    )
                            },
                            subscription = if (owned) {
                                (
                                    {
                                        menu = false
                                        onEdit()
                                    }
                                    )
                            } else {
                                null
                            },
                            rules = if (owned) {
                                null
                            } else {
                                (
                                    {
                                        menu = false
                                        onRules()
                                    }
                                    )
                            },
                            rename = onRename.takeUnless { owned },
                            move = if (owned) {
                                null
                            } else {
                                (
                                    {
                                        menu = false
                                        folderMenu = true
                                    }
                                    )
                            },
                            remove = if (owned) {
                                null
                            } else {
                                (
                                    {
                                        menu = false
                                        requestDelete()
                                    }
                                    )
                            },
                            select = if (allowMount && !selected) {
                                (
                                    {
                                        menu = false
                                        onClick()
                                    }
                                    )
                            } else {
                                null
                            },
                            earlier = if (owned || !canMoveEarlier) {
                                null
                            } else {
                                (
                                    {
                                        menu = false
                                        onMove(-1)
                                    }
                                    )
                            },
                            later = if (owned || !canMoveLater) {
                                null
                            } else {
                                (
                                    {
                                        menu = false
                                        onMove(1)
                                    }
                                    )
                            },
                            measurementDetail = probe?.let { result ->
                                val line = configCheckLine(result)
                                if (line?.tone != ConfigCheckWords.Tone.BAD) {
                                    null
                                } else {
                                    (if (result.tunnelFailed) result.tunnelMessage else result.message)
                                        .lineSequence().firstOrNull()?.trim()?.takeIf {
                                            it.isNotEmpty() && !it.equals(line.text, ignoreCase = true)
                                        }
                                }
                            }
                        )
                    }
                    if (folderMenu) {
                        MoveProfileDialog(
                            displayName, profile.groupId,
                            groups.map { it.id to names.folders.getValue(it.id) }, { folderMenu = false }, { destination ->
                                folderMenu = false
                                onSetGroup(destination)
                            }
                        )
                    }
                }
            }
            if (!compact) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val server = probe?.takeUnless { it.latencyIsEndToEnd || it.directCheckUnavailable }
                    ProbeMiniMetric(
                        "До сервера",
                        when {
                            server?.checking == true -> "Проверяем…"
                            server?.latencyMs != null -> "Отвечает"
                            server?.noResponse == true -> "Нет ответа"
                            else -> "Не проверено"
                        },
                        server?.latencyMs?.let { "$it мс" } ?: "—", server?.latencyMs != null, Modifier.weight(1f)
                    )
                    ProbeMiniMetric(
                        "Через выход",
                        when {
                            probe?.tunnelLatencyMs != null -> "Работает"
                            probe?.checking == true && probe.latencyIsEndToEnd -> "Проверяем…"
                            // «Проверим при переключении» is not a failure: LinkCheck measures another config's full path on switching.
                            probe?.tunnelFailed == true -> "Не работает"
                            else -> "Не проверено"
                        },
                        probe?.tunnelLatencyMs?.let { "$it мс" } ?: "—",
                        probe?.tunnelLatencyMs != null, Modifier.weight(1f)
                    )
                    TooltipArea(tooltip = { HoverHint("Проверить связь") }) {
                        InstrumentAuxKey(
                            onClick = onProbe, enabled = probe?.checking != true,
                            modifier = Modifier.size(28.dp).semantics { contentDescription = "Проверить связь" },
                            contentPadding = PaddingValues(0.dp)
                        ) { PingGlyph(blue) }
                    }
                }
            }
            val wait = probe?.budgetWaitMs
            if (!compact && wait != null) {
                Text(BudgetNotice.short(wait), color = muted, fontSize = 12.sp)
            }
        }
    }
}

internal fun DesktopUiState.inspectorEndpoint(runningMember: String?): EndpointObservation? {
    if (waitingForNetwork) return null
    val member = runningMember ?: saved.selectedProfileId ?: return null
    return probes[member]?.endpointObservation()
}

private fun ProbeResult.endpointObservation(): EndpointObservation? {
    if (latencyIsEndToEnd || directCheckUnavailable || diagnostic) return null
    return when {
        checking || budgetWaitMs != null -> EndpointObservation.Checking
        latencyMs != null -> EndpointObservation.Answer(latencyMs)
        noResponse -> EndpointObservation.NoAnswer(message.lineSequence().first().trim().ifBlank { "Сервер не отвечает" })
        else -> null
    }
}

internal fun configCheckLine(probe: ProbeResult?): ConfigCheckWords.Line? = probe?.let {
    if (it.shelfCheck() == ShelfCheck.UNMEASURED) {
        return@let ConfigCheckWords.Line(
            it.tunnelMessage.takeIf { reason -> it.latencyIsEndToEnd && reason.isNotBlank() } ?: it.message.ifBlank { "Без замера" },
            ConfigCheckWords.Tone.NEUTRAL, "Без замера"
        )
    }
    ConfigCheckWords.line(
        checking = it.checking, budgetWaitMs = it.budgetWaitMs, serverOk = it.latencyMs != null, serverMs = it.latencyMs,
        serverChecked = it.noResponse, tunnelMs = it.tunnelLatencyMs, tunnelFailed = it.tunnelFailed,
    )
}

@Composable
private fun ProbeMiniMetric(
    label: String,
    status: String,
    value: String,
    healthy: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = muted, fontSize = 12.sp, maxLines = 1)
        Text(
            status,
            color = if (healthy) {
                green
            } else if (status == "Нет ответа" || status == "Не работает") {
                desktopColors.error
            } else {
                muted
            },
            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            value, color = if (healthy) green else muted,
            fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}
private fun relatedFields(row: LiveConnection) = JournalRelation.fields(
    row.siteObservation()?.address?.host, row.rule, row.observedExit, process = row.process,
)

/** Audit J7: the same filters as on the phone. */
internal enum class JournalKind(val label: String) {
    ALL(JournalWords.ALL),
    VPN(JournalWords.VPN),
    DIRECT(JournalWords.DIRECT),
    SILENT(JournalWords.SILENT)
}

internal fun journalMatches(row: LiveConnection, appLabel: String, query: String, kind: JournalKind): Boolean {
    val route = journalRoute(row)
    val byKind = when (kind) {
        JournalKind.ALL -> true
        JournalKind.VPN -> route == JournalRoute.VPN
        JournalKind.DIRECT -> route == JournalRoute.DIRECT
        JournalKind.SILENT -> journalSilent(row)
    }
    val q = query.trim()
    if (!byKind || q.isEmpty()) return byKind
    fun String?.containsQuery() = this?.contains(q, ignoreCase = true) == true
    return appLabel.containsQuery() ||
        row.host.containsQuery() ||
        row.destination.containsQuery() ||
        JournalWords.kernel(row.rule).containsQuery() ||
        row.process.containsQuery() ||
        row.network.containsQuery() ||
        row.observedExit.containsQuery() ||
        row.chains.any { JournalWords.kernel(it).containsQuery() }
}

/**
 * Audit J5–J8, J6, G4 (mockup 5): «Журнал запросов» on Windows — one list with search and the phone's filters,
 * details in a side panel. Status, speed and the path are on the main screen and in the strip, not repeated here.
 */
@Composable
internal fun Diagnostics(
    tunnel: TunnelSnapshot,
    diagnostics: CoreDiagnostics,
    history: List<LiveConnection>,
    controller: DesktopController,
    initialSelectedId: String? = null,
    onCheckSite: ((SiteObservation) -> Unit)? = null,
    deck: JournalTape = remember { JournalTape() },
) {
    val copy = LocalUserCopy.current
    var display by rememberSaveable { mutableStateOf("requests") }
    var query by rememberSaveable { mutableStateOf("") }
    var copyOptions by remember { mutableStateOf(false) }
    var logQuery by rememberSaveable { mutableStateOf("") }
    val lines = remember(tunnel.logs, logQuery) { JournalCopy.matching(tunnel.logs, logQuery) }
    val scope = rememberCoroutineScope()
    var copyJob by remember { mutableStateOf<Job?>(null) }
    fun copySnapshot(log: List<String>?, requests: List<LiveConnection>? = null) {
        copyJob?.cancel()
        copyJob = scope.launch {
            val text = withContext(Dispatchers.Default) {
                controller.journalForClipboard(log, requests)
            }
            val message = when {
                text.isBlank() -> "В журнале пока нет записей"
                !copy(text) -> "Буфер обмена недоступен. Повторите попытку."
                log == null -> "Список запросов скопирован"
                requests == null -> "Строки технического журнала скопированы"
                else -> "Сводный отчёт скопирован"
            }
            controller.showMessage(message)
        }
    }
    var kind by rememberSaveable { mutableStateOf(JournalKind.ALL) }
    val selection = remember(initialSelectedId) {
        JournalSelection<LiveConnection>(initialSelectedId)
    }
    fun closeDetails() = selection.close()
    val summary = rememberTrafficSummary<LiveConnection> {
        selection.open(it.id, it, frozen = true)
    }
    val journalModeFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var clear by remember { mutableStateOf(false) }
    val moment = deck.moment
    var related by remember { mutableStateOf<JournalRelation?>(null) }
    LaunchedEffect(related) { if (related != null) listState.scrollToItem(0) }
    LaunchedEffect(deck.pendingJump) {
        if (deck.pendingJump) {
            clear = false
            copyOptions = false
            related = null
            query = ""
            kind = JournalKind.ALL
            display = "requests"
            closeDetails()
            listState.scrollToItem(0)
            deck.jumped()
        }
    }
    val position = deck.position
    if (position != null) {
        ConnectionTapePanel(position, deck::close, onCheckSite)
        return
    }
    val rows = remember(history, diagnostics.connections) {
        (diagnostics.connections + history).distinctBy { it.id }.sortedByDescending {
            it.lastSeenAt.takeIf { t -> t > 0 } ?: Long.MAX_VALUE
        }
    }
    // Pack content under the nav buttons: fill the page, list takes the rest (no fillMaxSize gap at the top).
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val modes: @Composable () -> Unit = {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        if (display == "log") JournalWords.TECHNICAL else "Запросы", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold
                    )
                    InstrumentAuxKey(
                        {
                            closeDetails()
                            display = if (display == "log") "requests" else "log"
                        },
                        Modifier.focusRequester(journalModeFocus).testTag(if (display == "log") "journal_requests" else "journal_log")
                    ) {
                        Text(if (display == "log") "К запросам" else JournalWords.TECHNICAL)
                    }
                }
            }
            val actions = listOf(
                InstrumentAction(if (logQuery.isBlank()) "Скопировать журнал" else "Копировать · " + lines.size, {
                    copySnapshot(lines)
                }, lines.isNotEmpty(), "technical_copy"),
                InstrumentAction(if (logQuery.isBlank()) "Сохранить журнал" else "Сохранить весь журнал", {
                    chooseJournalTarget(controller)
                }, true, "technical_save"),
            )
            if (display == "log" && maxWidth >= 740.dp * scale) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.weight(1f)) { modes() }
                    Box(Modifier.width(340.dp * scale)) { InstrumentActions(actions) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    modes()
                    if (display == "log") InstrumentActions(actions)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (diagnostics.error.isNotBlank() && tunnel.status == TunnelStatus.RUNNING) {
            Text(diagnostics.error, color = desktopColors.error, fontSize = 12.sp)
        }
        if (display == "log") {
            TechnicalJournal(lines, logQuery, { logQuery = it }, Modifier.weight(1f))
            return@Column
        }
        if (rows.isNotEmpty() || query.isNotEmpty() || kind != JournalKind.ALL) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    InstrumentSearch(
                        query,
                        { query = it },
                        JournalWords.SEARCH,
                        Modifier.weight(1f),
                        inputModifier = Modifier.testTag("journal_search")
                    )
                    if (rows.isNotEmpty()) {
                        InstrumentIconKey({ copyOptions = true }, Modifier.testTag("journal_copy")) {
                            KeyIcon(KeyGlyph.Copy, description = "Что скопировать")
                        }
                    }
                    if (rows.any { !it.active }) InstrumentAuxKey({ clear = true }, Modifier.testTag("journal_clear")) { Text("Очистить") }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    JournalKind.entries.forEach { option ->
                        InstrumentChoice(
                            kind == option, onClick = { kind = option }, label = { Text(option.label) },
                            modifier = Modifier.testTag("journal_filter_${option.name.lowercase()}")
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val sources = remember(rows) { rows.map { it.process }.distinct() }
        val identities by produceState<Map<String, ProcessIdentity>>(emptyMap(), sources) {
            value = withContext(Dispatchers.IO) {
                sources.associateWith(WindowsProcessIdentity::resolve)
            }
        }
        val labels = remember(rows, identities) {
            rows.associate { it.id to (identities[it.process] ?: WindowsProcessIdentity.cached(it.process)) }
        }
        val visible = remember(rows, moment, labels, query, kind, related) {
            rows.filter {
                moment?.includes(it.startedAt) != false &&
                    related?.matches(relatedFields(it)) != false &&
                    journalMatches(it, labels[it.id]?.label.orEmpty(), query, kind)
            }
        }
        if (copyOptions) {
            val selectedRows = remember { visible }
            val total = remember { rows.size }
            JournalCopyOptions(
                selectedRows.size, total, recorded = false,
                dismiss = { copyOptions = false }, selection = {
                    copyOptions = false
                    copySnapshot(null, selectedRows)
                }, combined = {
                    copyOptions = false
                    copySnapshot(tunnel.logs, rows)
                }
            )
        }
        if (clear) {
            ClearRequestHistory(
                rows, visible, { !it.active },
                dismiss = { clear = false }
            ) { requests, _ ->
                copyJob?.cancel()
                controller.clearRequestHistory(requests)
                closeDetails()
                clear = false
            }
        }
        fun showRelated(filter: JournalRelation) {
            query = ""
            kind = JournalKind.ALL
            deck.focus(null)
            closeDetails()
            related = filter
        }
        val tape = remember(visible) {
            val names = controller.siteExitNames()
            ConnectionTape.capture(
                visible.mapNotNull { row ->
                    row.siteObservation()?.let { names?.apply(it) ?: it }
                }
            )
        }
        if (tape != null) {
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TapeKey(tape, {
                    closeDetails()
                    deck.open(tape)
                }, Modifier.weight(1f))
                TrafficSummaryKey(summary, visible, { row ->
                    row.siteObservation()?.let { TrafficEntry.from(it, labels[row.id]?.label.orEmpty()) }
                }, partial = history.size >= 500)
            }
            Spacer(Modifier.height(6.dp))
        }
        val inspector = LocalDesktopInspector.current
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val reading = selection.reading(rows.firstOrNull { it.id == selection.id }) { last, next ->
                last.startedAt == next.startedAt &&
                    last.started == next.started &&
                    last.destination == next.destination &&
                    last.host.equals(next.host, ignoreCase = true) &&
                    last.process == next.process
            }
            val selected = reading?.row
            val site = selected?.siteObservation()
            val openSite = if (site != null && onCheckSite != null) ({ onCheckSite(site) }) else null
            if (reading != null && inspector != null) {
                BindDesktopInspector(::closeDetails, journalModeFocus) { area, dismissal ->
                    JournalDetails(reading.row, reading.frozen, area, dismissal.selection, openSite, rows, ::showRelated)
                }
            } else if (reading != null && maxWidth < 680.dp) {
                JournalDetails(reading.row, reading.frozen, Modifier.fillMaxWidth(), ::closeDetails, openSite, rows, ::showRelated)
                return@BoxWithConstraints
            }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight().testTag("journal_list"),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    related?.let { active ->
                        item(key = "related") {
                            JournalRelationBar(active, visible.size) { related = null }
                        }
                    }
                    if (moment != null) {
                        item(key = "journal_moment") {
                            JournalFocus(moment) { deck.focus(null) }
                        }
                    }
                    if (visible.isEmpty()) {
                        item {
                            Text(
                                when {
                                    related != null -> JournalWords.NOTHING_FOUND
                                    moment != null ->
                                        "В выборке нет записей с началом рядом с этим моментом. " +
                                            "В журнале сохраняется до 500 соединений."
                                    rows.isEmpty() && tunnel.status != TunnelStatus.RUNNING -> JournalWords.NEED_VPN
                                    rows.isEmpty() -> JournalWords.EMPTY
                                    else -> JournalWords.NOTHING_FOUND
                                },
                                color = muted, modifier = Modifier.padding(12.dp)
                            )
                            if (query.isNotEmpty() || kind != JournalKind.ALL || moment != null || related != null) {
                                InstrumentAuxKey({
                                    query = ""
                                    related = null
                                    kind = JournalKind.ALL
                                    deck.focus(null)
                                }, Modifier.testTag("journal_restore_all")) { Text("Показать все") }
                            } else if (rows.isEmpty()) {
                                val demo = remember { ConnectionTape.demonstration() }
                                TapeKey(demo, { deck.open(demo) })
                            }
                        }
                    }
                    items(visible, key = { it.id }) { row ->
                        val process = labels[row.id] ?: WindowsProcessIdentity.cached(row.process)
                        val chosen = selected == row
                        Surface(
                            color = if (chosen) desktopColors.secondaryContainer else panel, shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().inspectorOrigin().clickable {
                                if (chosen) closeDetails() else selection.open(row.id, row)
                                if (!chosen) inspector?.open?.invoke()
                            }
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                process.icon?.let { icon ->
                                    Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(28.dp))
                                    Spacer(Modifier.width(10.dp))
                                }
                                val route = journalRoute(row)
                                val tail = when {
                                    row.observationEnded && row.download == 0L -> JournalWords.STATE_UNOBSERVED
                                    journalSilent(row) -> JournalWords.NO_REPLY
                                    else -> row.rule.takeIf { it.isNotBlank() }?.let(JournalWords::ruleLabeled)
                                }
                                JournalRequestLabel(
                                    process.label.ifBlank { JournalWords.SYSTEM }, row.host.ifBlank { row.destination }, tail,
                                    row.observedExit.takeIf { route == JournalRoute.VPN }, Modifier.weight(1f),
                                ) { JournalBadge(route) }
                            }
                        }
                    }
                }
                if (inspector == null && reading != null) {
                    JournalDetails(
                        reading.row,
                        reading.frozen,
                        Modifier.width(320.dp),
                        ::closeDetails,
                        openSite,
                        rows,
                        ::showRelated
                    )
                }
            }
        }
    }
}

@Composable
private fun JournalBadge(route: JournalRoute) {
    val (label, tone) = when (route) {
        // The phone's colours: VPN blue, direct amber (green means «works» elsewhere), block red.
        JournalRoute.VPN -> JournalWords.BADGE_VPN to blue
        JournalRoute.DIRECT -> JournalWords.BADGE_DIRECT to desktopColors.tertiary
        JournalRoute.BLOCK -> JournalWords.BADGE_BLOCK to desktopColors.error
        JournalRoute.UNKNOWN -> JournalWords.BADGE_UNKNOWN to muted
    }
    Text(
        label, color = tone, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(tone.copy(alpha = .14f)).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** Audit J8: details in a side panel, the same words as the phone's bottom sheet. */
@Composable
private fun JournalDetails(
    row: LiveConnection,
    frozen: Boolean,
    modifier: Modifier,
    onClose: (() -> Unit)?,
    onCheckSite: (() -> Unit)?,
    rows: List<LiveConnection>,
    showRelated: (JournalRelation) -> Unit
) = key(row.id, row.startedAt) {
    val process by key(row.process) {
        produceState(WindowsProcessIdentity.cached(row.process), row.process) {
            value = withContext(Dispatchers.IO) {
                WindowsProcessIdentity.resolve(row.process)
            }
        }
    }
    Panel(modifier.fillMaxHeight().testTag("journal_details")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                process.label.ifBlank { JournalWords.SYSTEM }, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (onClose != null) InstrumentAuxKey(onClick = onClose) { Text("Закрыть") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            JournalReadingStamp(row.startedAt, frozen)
            JournalDetail(JournalWords.WHERE, row.destination)
            if (row.host.isNotBlank() &&
                !row.host.equals(
                    RequestEndpoint.fromCore(row.destination).host, true
                )
            ) {
                JournalDetail(JournalWords.SITE, row.host)
            }
            if (onCheckSite != null) SiteCheckKey(onCheckSite, Modifier.fillMaxWidth())
            RelatedRequestsKey(row, rows, ::relatedFields) { filter ->
                onClose?.invoke()
                showRelated(filter)
            }
            JournalDetail(
                JournalWords.HOW,
                when (journalRoute(row)) {
                    JournalRoute.VPN -> JournalWords.viaExit(row.observedExit)
                    JournalRoute.DIRECT -> JournalWords.VIA_DIRECT
                    JournalRoute.BLOCK -> JournalWords.BADGE_BLOCK
                    JournalRoute.UNKNOWN -> JournalWords.UNKNOWN_ROUTE
                }
            )
            JournalDetail(JournalWords.RULE, row.rule.takeIf { it.isNotBlank() }?.let(JournalWords::kernel) ?: JournalWords.RULE_UNKNOWN)
            JournalDetail(
                JournalWords.STATE,
                when {
                    row.observationEnded -> JournalWords.STATE_UNOBSERVED
                    row.active -> JournalWords.STATE_OPEN
                    journalSilent(row) -> JournalWords.STATE_SILENT
                    else -> JournalWords.STATE_DONE
                }
            )
            JournalDetail(JournalWords.BYTES, "↑ ${bytesText(row.upload)} · ↓ ${bytesText(row.download)}")
            if (row.network.isNotBlank()) JournalDetail(JournalWords.KIND, row.network.uppercase())
            if (row.chains.isNotEmpty()) JournalDetail(JournalWords.CHAIN, row.chains.joinToString(" → ", transform = JournalWords::kernel))
            process.parent?.let { JournalDetail("Запущено из", it) }
            if (row.process.isNotBlank()) JournalDetail("Путь", row.process)
            Text(JournalWords.ENCRYPTED, color = muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun JournalDetail(label: String, value: String) {
    Column {
        Text(label, color = muted, fontSize = 12.sp)
        SelectionContainer { Text(value, fontSize = 14.sp) }
    }
}

@Composable
internal fun HopJourney(trace: TraceSnapshot, server: String, onCancel: (() -> Unit)? = null, onTrace: () -> Unit) {
    var expanded by rememberSaveable(server) { mutableStateOf(false) }
    val reached = trace.outcome == TraceOutcome.REACHED
    val reduced = LocalInstrumentMotionReduced.current
    val addresses = if (trace.running || trace.outcome == TraceOutcome.NETWORK_CHANGED) {
        emptyList()
    } else {
        trace.hops.mapNotNull { it.ip }
    }
    val references = rememberTraceReferences(server, trace.finishedAt, addresses)
    val networks = trace.hops.mapNotNull { hop ->
        val recorded = HopNetworkDetails(hop.asn, hop.holder, hop.prefix, hop.ptr, hop.registeredTo)
        references.reading(hop.ip, recorded)?.let { hop.number to it }
    }.toMap()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TraceRequestBar(
            host = server,
            title = HomeWords.PATH,
            notice = HomeWords.TRACE_NOTICE,
            action = if (trace.running) HomeWords.CHECKING_BUTTON else HomeWords.TRACE_CHECK,
            running = trace.running,
            start = onTrace,
            cancel = onCancel,
            enabled = server.isNotBlank(),
        )
        TraceMap(trace, server, networks)
        TraceTime(trace.finishedAt)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (trace.running && !reduced) {
                CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp)
            } else {
                Box(Modifier.size(6.dp).background(if (reached) green else desktopColors.outline, CircleShape))
            }
            Text(
                trace.message.ifBlank { "Покажет узлы на пути от устройства к серверу." }, color = muted, fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
        }
        if (trace.hops.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                InstrumentAuxKey(onClick = { expanded = !expanded }, modifier = Modifier.testTag("trace_details")) {
                    Text(if (expanded) "Свернуть узлы" else "Все узлы")
                }
            }
            TraceReferenceControls(references)
            if (expanded) {
                TraceDetails(
                    trace.hops.map { hop ->
                        val data = networks[hop.number]
                        if (data?.source == null) {
                            hop
                        } else {
                            hop.copy(
                                asn = data.asn, holder = data.displayHolder,
                                ptr = data.ptr ?: hop.ptr, prefix = data.prefix ?: hop.prefix,
                                registeredTo = data.registeredTo ?: hop.registeredTo
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun TraceMap(trace: TraceSnapshot, target: String, data: Map<Int, HopNetworkDetails>) {
    val stops = remember(trace.hops) { trace.hops.map { RouteMapHop(it.number, it.ip, it.country, it.rttMs) } }
    RouteWorldMap(stops, target = target, probing = trace.running, details = data)
}

@Composable
private fun TraceDetails(hops: List<TraceHop>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        hops.forEach { hop ->
            val facts = listOfNotNull(
                hop.ip,
                hop.ptr?.takeIf { it != hop.ip },
                hop.country?.uppercase(),
                hop.asn?.let { "AS$it" },
                hop.holder,
                hop.registeredTo?.takeIf { it != hop.holder },
                hop.prefix,
                hop.rttMs?.let { "$it мс" },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                hop.country?.let { CountryFlagIcon(it) }
                Text(
                    "${hop.number}. " + facts.joinToString(" · ").ifBlank { "Нет ответа на ICMP" },
                    color = if (hop.ip == null) muted else desktopColors.onSurface, fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun CountryFlagIcon(code: String) {
    val path = remember(code) {
        val normalized = code.lowercase()
        if (normalized.length == 2 &&
            normalized.all(Char::isLetter) &&
            TrayMark::class.java.getResource("/flags/4x3/$normalized.png") != null
        ) {
            "flags/4x3/$normalized.png"
        } else {
            null
        }
    }
    if (path != null) {
        Image(
            painter = desktopBitmap(path), contentDescription = "Флаг ${code.uppercase()}",
            modifier = Modifier.size(width = 23.dp, height = 17.dp).clip(RoundedCornerShape(2.dp)), contentScale = ContentScale.Crop
        )
    }
}

/** The same units as the phone (shared TrafficUnits). */
private fun bytesText(value: Long): String = TrafficUnits.bytes(value)

private fun chooseJournalTarget(controller: DesktopController) {
    runCatching {
        DesktopDocument.journal().choose()?.let(controller::saveJournal)
    }.onFailure { controller.showMessage("Не удалось выбрать место для журнала. Повторите попытку.") }
}

private fun StoredState.settingEffects(localProxy: LocalProxyAccess?) = SettingEffects(
    mode == "PROXY", localProxy?.address, proxyUsername.isNotBlank(), defaultDnsPolicy, tunMtu, bypassApps.size,
    journalMaxMb, logLevel, edgeAlert, interfaceScale, reduceMotion, APP_VERSION,
    guard = crashGuard, strict = strictRoute, boot = autostart,
    probeHost = HealthEndpoint.saved(healthUrl)?.host,
    attempts = quickAttempts, maxPauseSeconds = backoffCapSeconds.toLong(),
    profileOverrides = profiles.count { it.modeOverride != null },
)

@Composable
internal fun Settings(
    saved: StoredState,
    controller: DesktopController,
    onRequestElevation: () -> Unit,
    localProxy: LocalProxyAccess? = null,
    locked: Boolean = false,
    onOpenNetwork: (() -> Unit)? = null,
    onOpenApps: (() -> Unit)? = null,
    onContext: (SettingPanel?) -> Unit = {}
) {
    val session by controller.state.collectAsState()
    val startup = session.startup?.takeIf { it.requested == saved.autostart }
    val trail = rememberSettingsTrail()
    var search by rememberSaveable { mutableStateOf("") }
    val current = trail.panel
    LaunchedEffect(current) { onContext(current) }
    key(current) {
        val scroll = rememberScrollState(trail.offset)
        val open: (SettingPanel) -> Unit = { panel ->
            if (panel == SettingPanel.APPS && onOpenApps != null) onOpenApps() else trail.open(panel, scroll.value)
        }
        Column(
            Modifier.fillMaxWidth().onKeyEvent { event ->
                when {
                    event.key != Key.Escape || event.type != KeyEventType.KeyDown -> false
                    current != null -> {
                        trail.back()
                        true
                    }
                    search.isNotEmpty() -> {
                        search = ""
                        true
                    }
                    else -> false
                }
            },
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (current != null) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val compact = maxWidth < 430.dp * scale
                    val focus = remember { FocusRequester() }
                    val input = LocalInputModeManager.current
                    LaunchedEffect(current) {
                        if (input.inputMode == InputMode.Keyboard) focus.requestFocus()
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        InstrumentAuxKey({ trail.back() }, Modifier.testTag("settings_back").focusRequester(focus)) {
                            Text(if (compact || trail.previous != null) "‹ Назад" else "‹ Настройки")
                        }
                        if (compact) {
                            Text(
                                current.title, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium, color = LightGuide.ink
                            )
                        } else {
                            InstrumentHeading(current.title, trail.previous?.title, Modifier.weight(1f))
                        }
                    }
                }
            }
            if (current == SettingPanel.APPS) {
                ProgramsThroughVpn(saved.bypassApps, saved.mode == "PROXY", controller::setBypassApps, Modifier.weight(1f)) {
                    ApplicationStrip(current, saved.settingEffects(localProxy), open)
                }
                return@Column
            }
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (current == null) {
                    InstrumentHeading("Настройки")
                    SettingsDirectory(
                        { panel ->
                            when (panel) {
                                SettingPanel.RUNTIME -> if (saved.mode == "PROXY") "Прокси" else "VPN"
                                SettingPanel.DEFAULTS -> saved.directDnsServer
                                SettingPanel.APPS ->
                                    if (saved.bypassApps.isEmpty()) {
                                        SettingsWords.APPS_ALL
                                    } else {
                                        SettingsWords.appsSome(saved.bypassApps.size)
                                    }
                                SettingPanel.LOGGING -> saved.journalMaxMb.toString() + " МБ"
                                SettingPanel.PROXY -> if (saved.proxyUsername.isBlank()) "Случайный" else "Свой вход"
                                SettingPanel.PROTECTION -> listOf(saved.crashGuard, saved.strictRoute).count { it }.toString() + " из 2"
                                SettingPanel.RECOVERY -> saved.quickAttempts.toString() + " попыт."
                                SettingPanel.INTEGRATION -> startup?.label ?: if (saved.autostart) "Автостарт" else "Вручную"
                                SettingPanel.APPEARANCE -> "${saved.interfaceScale} %"
                                SettingPanel.UPDATES -> APP_VERSION
                            }
                        }, open,
                        SettingsPlatform.WINDOWS, search, { search = it }, returnTo = trail.returnTo
                    )
                } else {
                    when (current) {
                        SettingPanel.RUNTIME -> Panel(Modifier.testTag("settings_run_mode")) {
                            SettingsRunMode(saved, controller, onRequestElevation, localProxy, locked)
                        }
                        SettingPanel.PROXY -> Panel {
                            if (localProxy != null) LocalProxyCard(localProxy)
                            ProxyPasswordSettings(saved, controller)
                        }
                        SettingPanel.PROTECTION -> Panel {
                            Text(SecurityTexts.PANEL_BODY, color = muted, fontSize = 12.sp)
                            SecurityToggle(
                                SecurityTexts.CRASH_GUARD,
                                SecurityTexts.CRASH_GUARD_HINT,
                                saved.crashGuard,
                                controller::setCrashGuard
                            )
                            SecurityToggle(
                                SecurityTexts.STRICT_ROUTE,
                                SecurityTexts.STRICT_ROUTE_HINT,
                                saved.strictRoute,
                                controller::setStrictRoute
                            )
                            Text(SecurityTexts.APPLIES_ON_RECONNECT, color = muted, fontSize = 12.sp)
                        }
                        SettingPanel.DEFAULTS -> EngineDefaultsPanel(
                            saved.engineDefaults(), DnsPolicy.fromStorage(saved.defaultDnsPolicy),
                            onDnsPolicy = controller::setDefaultDnsPolicy,
                            onDnsServer = controller::setDirectDnsServer, onMtu = controller::setTunMtu,
                            onSingleChannel = controller::setXmuxSingleChannel, onFragmentTls = controller::setTlsRecordFragment,
                            onKeyShare = controller::setRealityKeyShare
                        )
                        SettingPanel.RECOVERY -> {
                            EngineSettingsPage(current, saved, controller)
                            if (onOpenNetwork != null) {
                                Panel {
                                    SettingsLink(SettingsWords.NETWORK, "", tag = "settings_network", onClick = onOpenNetwork)
                                }
                            }
                        }
                        SettingPanel.LOGGING -> {
                            EngineSettingsPage(current, saved, controller)
                            Panel {
                                SettingsLink(
                                    "Сохранить журнал",
                                    "В файле могут остаться адреса сайтов и серверов. Проверьте его перед передачей.",
                                    tag = "settings_share_log", onClick = { chooseJournalTarget(controller) }
                                )
                            }
                        }
                        SettingPanel.INTEGRATION -> Panel {
                            var retried by remember { mutableStateOf(false) }
                            SettingsSwitch(SettingsWords.BOOT, SettingsWords.BOOT_HINT, saved.autostart, controller::setAutostart)
                            if (saved.autostart) {
                                Text(
                                    RESUME_VALIDATION_HINT,
                                    style = MaterialTheme.typography.bodySmall, color = muted
                                )
                            }
                            session.resumeWarning?.let { Text(it, color = LightGuide.warning, style = MaterialTheme.typography.bodySmall) }
                            when (val result = startup?.outcome) {
                                is WindowsAutostart.Outcome.Failed -> {
                                    Text(result.message, style = MaterialTheme.typography.bodySmall, color = LightGuide.warning)
                                    InstrumentAuxKey({
                                        retried = true
                                        controller.syncAutostart()
                                    }, Modifier.testTag("retry_autostart")) {
                                        Text("Повторить")
                                    }
                                }
                                WindowsAutostart.Outcome.NotInstalled ->
                                    Text("Запуск при входе доступен в собранном LerNET.exe.", color = muted, fontSize = 12.sp)
                                null -> if (startup != null) {
                                    Text(
                                        "Проверяем настройку в Windows…",
                                        modifier = Modifier.testTag("startup_pending"), style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                WindowsAutostart.Outcome.Done -> if (retried) {
                                    Text(
                                        if (saved.autostart) "Запуск при входе включён" else "Запуск при входе выключен",
                                        modifier = Modifier.testTag("startup_done"), color = LightGuide.accent,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            SettingsSwitch(
                                "Сигнал у края экрана · бета",
                                "При потере связи у края экрана появится знак для быстрой проверки и смены конфига.",
                                saved.edgeAlert, controller::setEdgeAlert
                            )
                        }
                        SettingPanel.APPEARANCE -> AppearanceControls(
                            saved.interfaceScale, saved.reduceMotion,
                            controller::setInterfaceScale, controller::setReduceMotion
                        )
                        SettingPanel.UPDATES -> Panel {
                            DesktopUpdateCard()
                            HorizontalDivider(color = desktopColors.outlineVariant)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(SettingsWords.VERSION + " " + APP_VERSION)
                                    Text(
                                        SettingsWords.CORE + " sing-box-lx " + WindowsBoxProcess.PINNED_CORE_VERSION,
                                        color = muted,
                                        fontSize = 12.sp
                                    )
                                }
                                // S8: an explicit copy button instead of a hidden gesture.
                                val copy = LocalUserCopy.current
                                InstrumentAuxKey(onClick = {
                                    val ok = copy("LerNET $APP_VERSION · sing-box-lx ${WindowsBoxProcess.PINNED_CORE_VERSION}")
                                    controller.showMessage(if (ok) "Версия скопирована" else "Буфер обмена недоступен")
                                }) {
                                    Text(SettingsWords.COPY)
                                }
                            }
                        }
                        SettingPanel.APPS -> Unit
                    }
                    ApplicationStrip(current, saved.settingEffects(localProxy).copy(startupStatus = startup?.label), open)
                }
            }
        }
    }
}

@Composable
private fun SettingsLink(title: String, subtitle: String, value: String = "", tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) Text(subtitle, color = muted, fontSize = 12.sp)
        }
        Text(if (value.isEmpty()) "›" else "$value ›", color = muted, fontSize = if (value.isEmpty()) 20.sp else 14.sp)
    }
}

/** A row with a switch, as the phone's «Включать VPN после перезагрузки». */
@Composable
internal fun SettingsSwitch(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    InstrumentToggleRow(
        checked, onChange, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
        padding = PaddingValues(vertical = 6.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (hint.isNotBlank()) Text(hint, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

/** The saved probe address and the active session can differ until the next start. */
@Composable
private fun EngineSettingsPage(page: SettingPanel, saved: StoredState, controller: DesktopController) {
    var journalMb by remember(saved.journalMaxMb) { mutableStateOf(saved.journalMaxMb.toString()) }
    var confirmJournal by remember { mutableStateOf<Int?>(null) }
    val journalValid = journalMb.toIntOrNull()?.let { it in 1..500 } == true
    Column(Modifier.fillMaxWidth().testTag("settings_experts"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (page == SettingPanel.LOGGING) {
            Panel {
                SettingHeading("", SettingsWords.JOURNAL, SettingsWords.JOURNAL_HELP)
                val incomplete by controller.tunnel.journalIncomplete.collectAsState()
                if (incomplete) {
                    Text(
                        "Часть журнала не удалось записать. Проверьте свободное место и доступ к папке LerNET.",
                        color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
                    )
                }
                InstrumentNumberField(
                    SettingsWords.JOURNAL_LIMIT, journalMb, { journalMb = it },
                    1..500, unit = SettingsWords.MEGABYTES, initial = saved.journalMaxMb
                )
                // Reducing the limit can delete earlier records. Keep application explicit.
                InstrumentKey(
                    onClick = { confirmJournal = journalMb.toInt() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = journalValid && journalMb.toIntOrNull() != saved.journalMaxMb
                ) { Text(SettingsWords.APPLY) }
                Text(SettingsWords.LOG_LEVEL, fontWeight = FontWeight.SemiBold)
                // Same three levels and words as on Android (audit-fixes); «Предупреждения» by default on both.
                SegmentedChoice(
                    listOf("warn" to SettingsWords.LOG_WARN, "info" to SettingsWords.LOG_INFO, "debug" to SettingsWords.LOG_DEBUG),
                    saved.logLevel
                ) {
                    controller.setLogLevel(it)
                }
                Text(
                    if (saved.logLevel == "error") {
                        "Сейчас записываются только ошибки (настройка из прошлой версии). Выберите уровень, чтобы сменить."
                    } else {
                        SettingsWords.logHelp(saved.logLevel)
                    },
                    color = muted, fontSize = 12.sp
                )
                Text(SettingsWords.LOG_REDACT, color = muted, fontSize = 12.sp)
            }
        }
        if (page == SettingPanel.RECOVERY) {
            Panel {
                HealthEndpointEditor(saved.healthUrl, controller.runningHealthUrl()) {
                    controller.setHealthUrl(it)
                }
            }
            Panel {
                Text("Восстановление соединения", style = MaterialTheme.typography.titleMedium)
                RecoveryNumber(
                    "Попыток в короткой серии", saved.quickAttempts, 1..20,
                    RETRY_TIMING_HINT
                ) {
                    controller.setQuickAttempts(it)
                }
                RecoveryNumber(
                    "Предел паузы между попытками, с", saved.backoffCapSeconds, 5..120,
                    "Ограничивает паузу в короткой серии. При потере сети или ограничении частоты запросов ожидание может быть дольше."
                ) {
                    controller.setBackoffCap(it)
                }
            }
        }
    }
    confirmJournal?.let { mb ->
        InstrumentDialog(
            onDismissRequest = { confirmJournal = null },
            title = { Text(SettingsWords.JOURNAL_CONFIRM_TITLE) },
            scroll = rememberScrollState(), text = { Text(SettingsWords.journalConfirm(mb)) },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    controller.setJournalMaxMb(mb)
                    confirmJournal = null
                }) { Text(SettingsWords.APPLY) }
            },
            dismissButton = { InstrumentAuxKey(onClick = { confirmJournal = null }) { Text("Отмена") } }
        )
    }
}

/** v2: the VPN/proxy choice moved off the home screen; full VPN stays the default. Words as on the phone. */
@Composable
internal fun SettingsRunMode(
    saved: StoredState,
    controller: DesktopController,
    onRequestElevation: () -> Unit,
    localProxy: LocalProxyAccess?,
    locked: Boolean
) {
    val selected = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
    val override = selected?.modeOverride
    val needsRights = DesktopStartup.needsElevation(saved, WindowsElevation.isElevated)
    var elevation by remember(saved, locked) { mutableStateOf(false) }
    Text(SettingsWords.MODE, fontWeight = FontWeight.SemiBold)
    SegmentedChoice(
        listOf(RunMode.FULL_VPN.name to SettingsWords.MODE_VPN, RunMode.PROXY.name to SettingsWords.MODE_PROXY),
        saved.mode, enabled = !locked,
    ) { value -> controller.switchMode(null, RunMode.valueOf(value)) }
    Text(SettingsWords.MODE_NOTE + " " + SettingsWords.MODE_NEXT, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
    if (locked) Text("Дождитесь завершения переключения.", color = blue, fontSize = 12.sp)
    if (selected != null && override != null) {
        Text(
            "Кассета «${selected.name}» использует свой режим · " +
                if (override == RunMode.PROXY.name) "прокси" else "полный VPN",
            color = muted, fontSize = 12.sp
        )
        if (!SubscriptionFolders.owned(selected.subscriptionUrl)) {
            InstrumentAuxKey(
                onClick = { controller.clearModeOverride(selected) },
                modifier = Modifier.testTag("mode_follow_global"), enabled = !locked
            ) { Text("Как для всех") }
        }
    }
    if (needsRights) {
        Text(
            "Для полного VPN нужны права администратора. Без них доступен только локальный прокси.",
            color = LightGuide.warning, fontSize = 12.sp, lineHeight = 18.sp
        )
        InstrumentAuxKey({ elevation = true }, Modifier.testTag("mode_request_admin"), enabled = !locked) {
            Text("Запросить права")
        }
        if (elevation) {
            val dismiss = { elevation = false }
            InstrumentDialog(
                onDismissRequest = dismiss, modifier = Modifier.testTag("mode_admin_dialog"),
                title = { Text("Перезапустить LerNET?") },
                scroll = rememberScrollState(), text = {
                    Text(
                        "Windows запросит права администратора. При согласии LerNET закроет текущий сеанс и откроется заново. " +
                            "Подключить VPN можно будет с пульта. Если отказаться, текущий сеанс продолжится.",
                        Modifier.fillMaxWidth()
                    )
                }, confirmButton = {
                    SpringCommand("Отмена", "Запросить", !locked, dismiss) {
                        if (elevation && controller.state.value.saved == saved) {
                            elevation = false
                            if (override != null || controller.prepareVpnElevation(null)) onRequestElevation()
                        }
                    }
                }
            )
        }
    }
    if (localProxy != null || controller.effectiveMode(selected) == RunMode.PROXY) {
        if (localProxy != null) {
            LocalProxyCard(localProxy)
        } else {
            Text(SettingsWords.PROXY_NOT_RUNNING, color = muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LocalProxyCard(access: LocalProxyAccess) {
    RunningProxyPanel(access, LocalUserCopy.current)
}

@Composable
private fun ProxyPasswordSettings(saved: StoredState, controller: DesktopController) {
    ProxyCredentialsEditor(saved.proxyUsername, saved.proxyPassword) { user, password ->
        controller.setProxyCredentials(user, password)
    }
}

@Composable
private fun SecurityToggle(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    InstrumentToggleRow(checked, onChange, role = Role.Checkbox) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(hint, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
internal fun SettingHeading(@Suppress("UNUSED_PARAMETER") tag: String, title: String, description: String) {
    // S6: one heading style for every group; the old coloured plaques are gone.
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        if (description.isNotBlank()) Text(description, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    NameplateDialog(title, initial, "Сохранить", onDismiss, onSave)
}

@Composable
private fun Panel(modifier: Modifier = Modifier, compact: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    InstrumentCard(
        modifier.fillMaxWidth(), border = BorderStroke(1.dp, desktopColors.outlineVariant.copy(alpha = .75f)),
        colors = CardDefaults.cardColors(containerColor = panel)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (compact) 16.dp else 20.dp, vertical = if (compact) 6.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 12.dp), content = content
        )
    }
}

internal fun vpnColor(tone: VpnTone): Color = when (tone) {
    VpnTone.OFF -> muted
    VpnTone.PROGRESS -> blue
    VpnTone.WARNING -> hold
    VpnTone.GOOD -> green
    VpnTone.BAD -> desktopColors.error
}

private fun chooseTransferFile(report: (String) -> Unit, suggestedName: String? = null): Path? = try {
    DesktopDocument.archive(suggestedName).choose()
} catch (_: Exception) {
    report("Не удалось открыть окно выбора файла. Повторите попытку.")
    null
}

@Composable
internal fun FailoverReportCard(
    report: FailoverReport,
    boundary: TrafficBoundary,
    actions: (@Composable ColumnScope.() -> Unit)? = null,
) {
    FailoverPanel(report, boundary, Modifier.fillMaxWidth().padding(bottom = 14.dp), actions)
}

/** Fluent-style InfoBar: a coloured edge, a title, an optional message and actions on the right. */
@Composable
private fun InfoBar(title: String, message: String?, tone: Color, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit) {
    Surface(
        color = tone.copy(alpha = .10f), shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, tone.copy(alpha = .35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    modifier = Modifier.heightIn(max = 162.dp).verticalScroll(rememberScrollState()),
                    fontWeight = FontWeight.SemiBold,
                    color = if (tone == muted) desktopColors.onSurface else tone
                )
                message?.takeIf { it.isNotBlank() }?.let {
                    SelectionContainer { Text(it, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                }
            }
            actions()
        }
    }
}
