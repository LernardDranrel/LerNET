@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.lernet.desktop

import androidx.compose.foundation.relocation.bringIntoViewRequester

import app.lernet.engine.site.SiteRoute as JournalRoute
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon

import app.lernet.ui.controls.CassetteBench
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.ConnectionConsole
import app.lernet.ui.controls.CompactLabel
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.WorkspaceSectionKeys
import app.lernet.ui.controls.ProfileDnsPanel
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsDirectory
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.AppearanceControls
import app.lernet.ui.controls.NameplateDialog

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.InstrumentCheck
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.TechnicalJournal
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.controls.InstrumentSwitch
import app.lernet.ui.controls.EngineDefaultsPanel

import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.edgeLink
import app.lernet.engine.policy.PultStatus

import app.lernet.ui.controls.ConnectionPowerButton
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LightGuideKey
import app.lernet.ui.controls.ProfileSelector
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.ImportWords
import app.lernet.engine.text.JournalWords
import app.lernet.engine.text.SettingsWords
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.expert.SubscriptionGlobe

import app.lernet.engine.policy.ExpertVpnHandover
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.NetworkPolicy
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import androidx.compose.animation.Crossfade
import androidx.compose.runtime.saveable.rememberSaveable
import app.lernet.desktop.expert.DesktopExpertSplash
import app.lernet.desktop.expert.rememberDesktopExpertSplash
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.drawWithContent
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LibraryProfileDetails
import app.lernet.ui.controls.LibraryZone
import app.lernet.ui.controls.LibraryZoneKind
import app.lernet.ui.controls.libraryLanding
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.application
import app.lernet.engine.RunMode
import app.lernet.engine.compile.OutboundPatch
import app.lernet.config.model.DnsPolicy
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import java.awt.Toolkit
import java.awt.FileDialog
import java.awt.Frame
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.delay
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.RowScope

private val background = LightGuide.background
private val panel = LightGuide.panel
private val blue = LightGuide.accent
private val muted = LightGuide.muted
private val green = LightGuide.success
/** The one extra palette colour: amber for «нет связи · VPN держим» (same value as LerNetHold on Android). */
internal val hold = LightGuide.hold
internal val APP_VERSION: String = AppVersionResource::class.java.getResourceAsStream("/lernet-version.txt")
    ?.bufferedReader()?.use { it.readText().trim() }?.takeIf { it.isNotBlank() } ?: "dev"
private object AppVersionResource
private data class ExpertArchivePreview(val raw: String, val fileName: String, val profiles: Int, val folders: Int)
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
        desktopApplication(startupCheck, null)
        return
    }
    // Started by «Запускать при входе в систему»: open in the tray and bring back a VPN that was left on.
    val autostart = WindowsAutostart.ARGUMENT in args
    val instance = try {
        DesktopInstance.open(WindowsWindowActivation.directory(), APP_VERSION, autostart,
            args.firstOrNull { it.startsWith("--after-process=") }?.substringAfter('=')?.toLongOrNull(),
            WindowsWindowActivation::allowForeground)
    } catch (failure: Exception) {
        System.err.println("LerNET $APP_VERSION: ${failure.message}")
        if (!autostart) javax.swing.JOptionPane.showMessageDialog(null,
            "Не удалось открыть окно LerNET $APP_VERSION.\n${failure.localizedMessage}", "LerNET", javax.swing.JOptionPane.ERROR_MESSAGE)
        return
    } ?: return
    instance.use { launchDesktop(it, autostart) }
}

private fun launchDesktop(instance: DesktopInstance, autostart: Boolean) {
    var startupFallbackMessage: String? = null
    if (System.getProperty("os.name").startsWith("Windows")) {
        val saved = runCatching { DesktopStore().load() }.getOrElse { DesktopStore.initialState() }
        if (autostart && !saved.autostart) return
        // The Expert left on comes back at sign-in and needs the administrator rights of its TUN.
        val expertResume = autostart && runCatching { DesktopSessionMarks(DesktopStore().workDirectory()).expertResumeWanted }.getOrDefault(false)
        if (DesktopStartup.needsElevation(saved, WindowsElevation.isElevated) || (expertResume && !WindowsElevation.isElevated)) {
            val elevation = WindowsElevation.relaunchAsAdministrator(if (autostart) WindowsAutostart.ARGUMENT else null)
            if (elevation.isSuccess) return
            startupFallbackMessage = "Не удалось запустить VPN от имени администратора. Доступен локальный прокси: " +
                (elevation.exceptionOrNull()?.let { app.lernet.engine.text.UserText.of(it, "запрос прав отменён") } ?: "запрос прав отменён")
        }
    }
    desktopApplication(null, startupFallbackMessage, autostart, instance)
}

private fun desktopApplication(startupCheck: String?, startupFallbackMessage: String?, autostart: Boolean = false,
                               instance: DesktopInstance? = null) = application {
    val controller = remember {
        DesktopController().also {
            startupFallbackMessage?.let(it::showMessage)
            if (startupCheck == null) {
                it.startSubscriptionSchedule()
                it.syncAutostart()
            }
        }
    }
    val expert = remember {
        if (startupCheck == null) {
            DesktopExpertController(controller).also { expert ->
                // Only what the user left on comes back; «Отключить» / «Выключить» clears it (same order as Android).
                when (SignInResume.decide(autostart, controller.sessionMarks.expertResumeWanted, controller.sessionMarks.resumeWanted)) {
                    SignInResume.EXPERT -> expert.resumeAtSignIn()
                    SignInResume.VPN -> controller.connect()
                    SignInResume.NONE -> Unit
                }
            }
        } else {
            null
        }
    }
    DisposableEffect(controller, expert) {
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        val closeController = { if (closed.compareAndSet(false, true)) { expert?.close(); controller.close() } }
        val hook = Thread({ closeController() }, "LerNET-shutdown")
        Runtime.getRuntime().addShutdownHook(hook)
        val listener = if (startupCheck == null) WindowsUpdateShutdown.listen {
            javax.swing.SwingUtilities.invokeLater { closeController(); exitApplication() }
        } else null
        onDispose {
            listener?.close()
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
            closeController()
        }
    }
    var visible by remember { mutableStateOf(!autostart) }
    var networkWindowOpen by remember { mutableStateOf(false) }
    val windowState = rememberWindowState(size = DpSize(1180.dp, 760.dp))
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
    val modeStates = rememberSaveableStateHolder()
    val shelfView = remember { DesktopShelfView() }
    var expertTab by rememberSaveable { mutableStateOf(false) }
    var homeRequest by remember { mutableIntStateOf(0) }
    var expertHomeRequested by remember { mutableStateOf(false) }
    var expertExitsRequested by remember { mutableStateOf(false) }
    var quick by remember { mutableStateOf(false) }
    // G1 as on the phone: the strip is for the other pages; the basic home says the state under its button.
    var expertConfirm by remember { mutableStateOf<ExpertIntent?>(null) }
    var expertImport by remember { mutableStateOf<ExpertArchivePreview?>(null) }
    var expertReplaceConfirm by remember { mutableStateOf(false) }
    var expertStartPending by remember { mutableStateOf(false) }
    var expertHandover by remember { mutableStateOf<Pair<String, NetworkPolicy>?>(null) }
    var keepVpn by remember { mutableStateOf(true) }
    var expertStartPreflight by remember { mutableStateOf<ExpertPreflightResult?>(null) }
    LaunchedEffect(expertStartPending) {
        if (expertStartPending) expertStartPreflight = WindowsExpertPreflight().read()
    }
    val chrome = trayChrome(
        expertUi?.phase,
        expertUi?.tunnelHealth,
        ui.vpnStatus(tunnel),
    )
    val icon = painterResource(chrome.icon)
    val expertOwns = expertUi?.phase?.let { it != ExpertPhase.STOPPED } == true
    val showExits = { quick = false; openMainWindow(); expertTab = true; expertExitsRequested = true }
    val link = when (expertUi?.phase) {
        null, ExpertPhase.STOPPED -> ui.vpnStatus(tunnel).edgeLink
        ExpertPhase.STOPPING -> EdgeLink.INACTIVE
        ExpertPhase.STARTING -> EdgeLink.CHECKING
        ExpertPhase.FAILED -> EdgeLink.LOST
        else -> expertUi.tunnelHealth.edgeLink(expertUi.networkReason != null)
    }
    DesktopQuickAccess(ui, controller, chrome.tooltip, expertOwns, link, quick,
        { quick = true }, { quick = false }, showExits)
    Tray(
        icon = icon,
        tooltip = chrome.tooltip,
        onAction = openMainWindow,
        menu = {
            Item("Открыть", onClick = openMainWindow)
            Item(if (expertOwns) chrome.tooltip else "Статус и конфиги", onClick = { quick = true })
            if (expertOwns) Item("Выходы схемы", onClick = showExits)
            Item("Анализ сети", onClick = { networkWindowOpen = true })
            // Audit G7: «Подключить» or «Отключить» by the state, like the phone's notification.
            val expertOn = expertUi?.phase in setOf(ExpertPhase.RUNNING, ExpertPhase.STARTING, ExpertPhase.APPLYING, ExpertPhase.FAILED)
            val action = ui.vpnStatus(tunnel).action
            val vpnOn = action == VpnAction.DISCONNECT
            Item(if (expertOn || vpnOn) "Отключить" else if (action == VpnAction.WAIT) VpnStatus.STOPPING.text else "Подключить",
                enabled = expertOn || action != VpnAction.WAIT, onClick = {
                when {
                    expertOn -> expert?.dispatch(ExpertIntent.Stop)
                    vpnOn -> controller.disconnect()
                    else -> controller.connect()
                }
            })
            Separator()
            Item("Выход", onClick = { expert?.close(); controller.close(); exitApplication() })
        },
    )
    Window(
        title = "LerNET",
        state = windowState,
        icon = icon,
        visible = visible,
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
                Files.writeString(Path.of(startupCheck), "ready")
                controller.close()
                exitApplication()
            }
        }
        InstrumentAppearance(ui.saved.interfaceScale, ui.saved.reduceMotion) {
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography,
            shapes = InstrumentShapes) {
            Surface(color = background, contentColor = desktopColors.onBackground) {
                if (startupCheck == null) DesktopUpdatePrompt()
                Column(Modifier.fillMaxSize()) {
                    val reducedMotion = ui.saved.reduceMotion || expertUi?.reducedMotion == true
                    val expertOwns = expertUi != null && expertUi.phase != ExpertPhase.STOPPED
                    val workspaceHeader: @Composable () -> Unit = {
                    DesktopModeTabs(
                        expert = expertTab && expertUi != null,
                        onSelect = { expertTab = it },
                        status = workspaceStatus(expertUi, tunnel, ui),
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
                        app.lernet.ui.controls.LocalConnectionNetworkReader provides { connectionNetworks.inventory.collectAsState().value },
                    ) {
                    Crossfade(expertTab, Modifier.weight(1f).fillMaxWidth(),
                        animationSpec = tween(if (reducedMotion) 0 else 160), label = "workspace") { showExpert ->
                        modeStates.SaveableStateProvider(showExpert) {
                            if (showExpert && expert != null && expertUi != null) {
                                val splash = rememberDesktopExpertSplash()
                                Box(Modifier.fillMaxSize()) {
                                val intakeCommands = remember { DesktopLibraryCommands() }
                                intakeCommands.Dialogs(controller, ui.saved)
                                DesktopExpert(expertUi, onTemplateChange = expert::changeTemplate,
                                    onAddProfile = { intakeCommands.openImport(null) },
                                    libraryRail = { inspect -> ExpertConfigShelf(controller, shelfView, inspect) },
                                    topChrome = workspaceHeader,
                                    showSidebarBrand = false,
                                    overviewRequested = expertHomeRequested,
                                    onOverviewShown = { expertHomeRequested = false },
                                    exitsRequested = expertExitsRequested, onExitsShown = { expertExitsRequested = false },
                                    onIntent = { intent ->
                                    when (intent) {
                                        ExpertIntent.OpenNetworkObservation -> networkWindowOpen = true
                                        ExpertIntent.Import -> chooseTransferFile(false)?.let { file ->
                                            try {
                                                check(Files.size(file) <= 20_000_000)
                                                val raw = Files.readString(file)
                                                val preview = app.lernet.config.policy.PolicyWorkspaceCodec.decode(raw)
                                                expertImport = ExpertArchivePreview(raw, file.fileName.toString(), preview.legacy.profiles.size, preview.legacy.groups.size)
                                                expertReplaceConfirm = false
                                            } catch (_: Exception) { expert.reportError("Не удалось прочитать архив LerNET. Проверьте формат и размер файла (до 20 МБ).") }
                                        }
                                        ExpertIntent.Export, ExpertIntent.EnableSystemGuard, ExpertIntent.RecoverSystemGuard -> expertConfirm = intent
                                        ExpertIntent.ChooseExecutable -> {
                                            val dialog = FileDialog(null as Frame?, "Выбрать исполняемый файл", FileDialog.LOAD)
                                            dialog.isVisible = true
                                            dialog.file?.let { expert.addExecutable(Path.of(dialog.directory, it).toString()) }
                                            dialog.dispose()
                                        }
                                        ExpertIntent.Start -> {
                                            expertHandover = controller.connectedVpnProfileId()?.let { profileId ->
                                                expertUi.saved.takeIf {
                                                    ExpertVpnHandover.available(it, expertUi.draft)
                                                }?.let { profileId to it }
                                            }
                                            keepVpn = true
                                            expertStartPreflight = null
                                            expertStartPending = true
                                        }
                                        else -> expert.dispatch(intent)
                                    }
                                }, appSettings = { area ->
                                    // As the phone's ⋮ → «Настройки приложения»: the common settings without leaving Expert
                                    // (the slot existed but was never filled, so Windows Expert had no way to them).
                                    Box(area) {
                                        Settings(ui.saved, controller, onRequestElevation = {
                                            WindowsElevation.relaunchAsAdministrator()
                                                .onSuccess { expert?.close(); controller.close(); exitApplication() }
                                                .onFailure { controller.showMessage(app.lernet.engine.text.UserText.of(it, "Не удалось запросить права администратора")) }
                                        }, onOpenNetwork = { networkWindowOpen = true }, locked = ui.busy)
                                    }
                                }, onCopyProfile = { expert.copyProfile(it) },
                                    onRenameFolder = { id, name -> expert.renameFolder(id, name) },
                                    onDeleteFolder = { expert.deleteFolder(it) },
                                    onRefreshSubscription = { expert.refreshSubscription(it) })
                                if (splash.visible) DesktopExpertSplash()
                                }
                            } else DesktopScreen(controller, homeRequest = homeRequest, shelfView = shelfView,
                                topChrome = workspaceHeader,
                                reducedMotion = reducedMotion, showSidebarBrand = false,
                                onOpenNetwork = { networkWindowOpen = true }, onRequestElevation = {
                                WindowsElevation.relaunchAsAdministrator()
                                    .onSuccess { expert?.close(); controller.close(); exitApplication() }
                                    .onFailure { controller.showMessage(app.lernet.engine.text.UserText.of(it, "Не удалось запросить права администратора")) }
                            })
                        }
                    }
                    }
                }
                if (expertStartPending) {
                    InstrumentDialog(
                        onDismissRequest = { expertStartPending = false },
                        title = { Text("Включить управление сетью?") },
                        text = {
                            Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("LerNET станет посредником для сетевых соединений устройства. " +
                                    "Они будут следовать сохранённой схеме; путь по умолчанию указан в её корне.")
                                expertHandover?.let { handover ->
                                    val name = ui.saved.profiles.firstOrNull { it.id == handover.first }?.name.orEmpty()
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        InstrumentCheck(checked = keepVpn, onCheckedChange = { keepVpn = it })
                                        Text("Сохранить VPN «$name» как основной путь")
                                    }
                                    Text(if (keepVpn) "Пустая схема направит трафик через этот конфиг и его правила." else
                                        "VPN будет отключён. Трафик пойдёт напрямую; заблокированные в твоей сети сайты могут перестать открываться.")
                                }
                                if (expertHandover == null && expertUi?.saved?.device?.defaultTarget ==
                                    PolicyTarget.Direct) {
                                    Text("Основной путь схемы — напрямую. Если обычный VPN подключён, он будет отключён. " +
                                        "Без отдельного правила сайты пойдут через твою обычную сеть.")
                                }
                                if (!WindowsElevation.isElevated) {
                                    Text("Windows запросит права администратора и откроет новую копию LerNET. " +
                                        "Текущее подключение будет остановлено. После этого открой Эксперт и подтверди включение.")
                                }
                                if (tunnel.status in setOf(TunnelStatus.RUNNING, TunnelStatus.STARTING)) {
                                    Text("Обычное подключение LerNET будет остановлено перед переключением. " +
                                        "В текущей копии с правами администратора, если прежнее подключение уже работало, " +
                                        "после ошибки запуска приложение попытается его восстановить.")
                                }
                                val snapshot = expertStartPreflight
                                if (snapshot == null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                        Text("Читаем текущие пути Windows…")
                                    }
                                } else {
                                    Text(if (snapshot.complete) "Сетевые настройки прочитаны" else
                                        "Часть сетевых сведений недоступна", fontWeight = FontWeight.SemiBold)
                                    Text("Это чтение настроек Windows, а не проверка Интернета. " +
                                        "Отсутствие IPv6-пути само по себе не означает конфликт VPN.",
                                        style = MaterialTheme.typography.bodySmall)
                                    var details by remember(snapshot.checkedAtMs) { mutableStateOf(false) }
                                    InstrumentAuxKey(onClick = { details = !details }) {
                                        Text(if (details) "Скрыть подробности ▴" else "Маршруты и ограничения проверки ▾")
                                    }
                                    if (details) {
                                        snapshot.facts.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                                        snapshot.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall) }
                                    }
                                }
                            }
                        },
                        confirmButton = { InstrumentCommand(enabled = expertStartPreflight != null, onClick = {
                            expertStartPending = false
                            if (!WindowsElevation.isElevated) {
                                WindowsElevation.relaunchAsAdministrator()
                                    .onSuccess { expert?.close(); controller.close(); exitApplication() }
                                    .onFailure { expert?.reportError(app.lernet.engine.text.UserText.of(it, "Не удалось запросить права администратора")) }
                            } else {
                                val handover = expertHandover.takeIf { keepVpn }
                                if (handover != null) expert?.startKeepingVpn(handover.first, handover.second)
                                else expert?.dispatch(ExpertIntent.Start)
                            }
                        }) { Text(if (expertHandover != null && keepVpn) "Сохранить VPN и включить" else "Включить") } },
                        dismissButton = { InstrumentAuxKey(onClick = { expertStartPending = false }) { Text("Отмена") } },
                    )
                }
                expertConfirm?.let { action ->
                    InstrumentDialog(onDismissRequest = { expertConfirm = null },
                        title = { Text(when (action) { ExpertIntent.Export -> "Сохранить рабочую область?"; ExpertIntent.EnableSystemGuard -> "Защитить всё устройство?"; else -> "Восстановить обычный доступ в сеть?" }) },
                        text = { Text(when (action) {
                            ExpertIntent.Export -> "Архив содержит настройки подключения и секреты конфигов. Передавайте его только доверенным людям."
                            ExpertIntent.EnableSystemGuard -> "При остановке LerNET Windows будет блокировать обычный выход " +
                                "в сеть для всего устройства. Разрешённые ветки внутри работающего туннеля смогут выходить напрямую. " +
                                "Внешние соединения другого VPN-клиента тоже могут быть заблокированы, " +
                                "включая его доступ к корпоративной сети. Обычные связи программ с localhost тоже блокируются. " +
                                "Для возврата обычной сети отдельно отключите " +
                                "системную защиту в разделе «Защита»."
                            else -> "Будут удалены только системные фильтры LerNET. После выключения туннеля приложения смогут использовать обычную сеть."
                        }) },
                        confirmButton = { InstrumentCommand(onClick = {
                            expertConfirm = null
                            when (action) {
                                ExpertIntent.Export -> chooseTransferFile(true, "LerNET-workspace.json")?.let { expert?.exportArchive(it) }
                                ExpertIntent.EnableSystemGuard -> expert?.enableSystemGuard()
                                ExpertIntent.RecoverSystemGuard -> expert?.dispatch(action)
                                else -> Unit
                            }
                        }) { Text("Продолжить") } }, dismissButton = { InstrumentAuxKey(onClick = { expertConfirm = null }) { Text("Отмена") } })
                }
                expertImport?.let { archive ->
                    InstrumentDialog(onDismissRequest = { expertImport = null },
                        title = { Text(if (expertReplaceConfirm) "Заменить всю рабочую область?" else "Импорт рабочей области") },
                        text = { Text(if (expertReplaceConfirm)
                            "Текущие конфиги, папки и сохранённая схема будут заменены содержимым «${archive.fileName}». Активные правила не изменятся до вашего отдельного применения."
                        else "${archive.fileName}\nКонфигов: ${archive.profiles} · папок: ${archive.folders}.\nДобавление создаёт копии с новыми идентификаторами. Замена переносит всю рабочую область, включая основной путь по умолчанию. Импорт не включает новые правила в работающем туннеле.") },
                        confirmButton = { InstrumentCommand(onClick = {
                            expert?.importArchive(archive.raw, replace = expertReplaceConfirm)
                            expertImport = null
                        }) { Text(if (expertReplaceConfirm) "Заменить" else "Добавить копии") } },
                        dismissButton = { Row {
                            if (!expertReplaceConfirm) InstrumentAuxKey(onClick = { expertReplaceConfirm = true }) { Text("Заменить всё…") }
                            InstrumentAuxKey(onClick = { expertImport = null }) { Text("Отмена") }
                        } })
                }
            }
        }
        }
    }
    if (networkWindowOpen) DesktopNetworkWorkspace(controller) { networkWindowOpen = false }
}

/** One status line for the window strip; the words match the phone's status strip. */
internal fun workspaceStatus(expertUi: ExpertUiState?, tunnel: TunnelSnapshot, ui: DesktopUiState): WorkspaceStatus {
    val pult = expertUi?.pultStatus ?: PultStatus.OFF
    when (pult) {
        PultStatus.OFF -> Unit
        PultStatus.WORKING -> {
            val active = expertUi?.connections.orEmpty().count { it.active == true }
            return WorkspaceStatus("Своя схема работает · ${connectionCount(active)}", StatusTone.OK)
        }
        PultStatus.CHECKING -> return WorkspaceStatus("Своя схема · проверяем выход", StatusTone.HOLD)
        PultStatus.HOLDING -> return WorkspaceStatus("Своя схема · сбой выхода", StatusTone.PROBLEM)
        PultStatus.STARTING -> return WorkspaceStatus("Своя схема включается…", StatusTone.PROGRESS)
        PultStatus.APPLYING -> return WorkspaceStatus("Своя схема · применяем изменения", StatusTone.PROGRESS)
        PultStatus.STOPPING -> return WorkspaceStatus("Своя схема выключается…", StatusTone.PROGRESS)
        PultStatus.PROBLEM -> return WorkspaceStatus("Своя схема: сбой", StatusTone.PROBLEM)
    }
    val profile = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }?.name
    val vpn = ui.vpnStatus(tunnel)
    val text = if (vpn == VpnStatus.ONLINE) app.lernet.engine.text.StatusWords.connected(profile, false) else vpn.text
    return WorkspaceStatus(text, when (vpn.tone) {
        VpnTone.OFF -> StatusTone.NEUTRAL
        VpnTone.PROGRESS -> StatusTone.PROGRESS
        VpnTone.WARNING -> StatusTone.HOLD
        VpnTone.GOOD -> StatusTone.OK
        VpnTone.BAD -> StatusTone.PROBLEM
    })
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
        // Same route as LerNET's other requests: through VPN when it is on, refused while it recovers.
        useLerNetProxy = {
            when (val route = app.lernet.config.net.AppTraffic.route) {
                is app.lernet.config.net.AppTraffic.Route.Through -> route.access
                app.lernet.config.net.AppTraffic.Route.Closed -> throw app.lernet.config.net.AppTraffic.ClosedException()
                app.lernet.config.net.AppTraffic.Route.Direct -> null
            }
        },
        readClientContext = {
            val saved = controller.state.value.saved
            val profile = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
            val outbound = profile?.outbounds?.firstOrNull { it.id == profile.selectedOutboundId }
            val endpoint = runCatching { outbound?.singBoxJson?.let { kotlinx.serialization.json.Json.parseToJsonElement(it).jsonObject["server"]?.jsonPrimitive?.content } }.getOrNull().orEmpty()
            app.lernet.desktop.observation.ClientObservationContext(profile?.name.orEmpty(), endpoint, outbound?.type.orEmpty(), profile?.modeOverride ?: saved.mode, controller.tunnel.state.value.status.name, controller.tunnel.state.value.message, APP_VERSION)
        },
    )
}

private enum class Tab(val label: String) {
    PROFILES("Пульт"), ROUTES("Схема"), DIAGNOSTICS("Диагностика"), NETWORK("Сеть"), TRACE("Трасса"), SITE("Проверка сайта"), SETTINGS("Настройки")
}
/** Fixed state for screenshot tests: [page] is a page name (PROFILES, ROUTES, DIAGNOSTICS, SETTINGS). */
internal data class DesktopScreenPreview(
    val tunnel: TunnelSnapshot? = null,
    val ui: ((DesktopUiState) -> DesktopUiState)? = null,
    val page: String? = null,
    val runningProfileId: String? = null,
    val site: DesktopSitePreview? = null,
)
internal data class DesktopSitePreview(val session: app.lernet.engine.site.SiteCheckSession,
    val recent: List<app.lernet.engine.site.SiteObservation>)
private data class ExportSelection(val groupId: String?, val suggestedName: String)


internal class DesktopShelfView {
    var search by mutableStateOf("")
    var collapsed by mutableStateOf(emptySet<String>())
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
        exportRequest = ExportSelection(group.id, "LerNET-${group.name.take(30)}.lernet.json")
    }

    @Composable
    fun CreateKey(controller: DesktopController) {
        var createMenu by remember { mutableStateOf(false) }
        Box {
            GroupActionButton("Добавить конфиг или папку", onClick = { createMenu = true }) { color ->
                KeyIcon(KeyGlyph.Add, tint = color)
            }
            InstrumentMenu(createMenu, onDismissRequest = { createMenu = false }) {
                InstrumentMenuItem(text = { Text("Импортировать конфиг") }, onClick = { openImport(null); createMenu = false })
                InstrumentMenuItem(text = { Text("Импорт архива LerNET") }, onClick = {
                    createMenu = false
                    chooseTransferFile(false)?.let(controller::importFrom)
                })
                InstrumentMenuItem(text = { Text("Создать папку") }, onClick = { newGroupOpen = true; createMenu = false })
                InstrumentMenuItem(text = { Text("Экспортировать всё") }, onClick = {
                    createMenu = false
                    exportRequest = ExportSelection(null, "LerNET-all.lernet.json")
                })
            }
        }
    }

    @Composable
    fun Dialogs(controller: DesktopController, saved: StoredState) {
        if (importOpen) ImportDialog(
            groupName = saved.groups.firstOrNull { it.id == importGroupId }?.name,
            initial = importDraft, onDismiss = { importOpen = false; importDraft = "" },
        ) { raw, name, mode -> controller.import(raw, importGroupId, name, mode); importOpen = false; importDraft = "" }
        if (newGroupOpen) NameDialog("Новая папка", "", { newGroupOpen = false }) {
            controller.addGroup(it); newGroupOpen = false
        }
        exportRequest?.let { request ->
            InstrumentDialog(
                onDismissRequest = { exportRequest = null },
                title = { Text("Экспорт настроек") },
                text = { Text("Архив содержит адреса серверов и ключи доступа к VPN. Сохраняйте и передавайте его только тем, кому доверяете.") },
                confirmButton = { InstrumentAuxKey(onClick = {
                    exportRequest = null
                    chooseTransferFile(true, request.suggestedName)?.let { controller.exportTo(it, request.groupId) }
                }) { Text("Сохранить архив") } },
                dismissButton = { InstrumentAuxKey(onClick = { exportRequest = null }) { Text("Отмена") } },
            )
        }
    }
}

@Composable
internal fun ExpertConfigShelf(controller: DesktopController, shelfView: DesktopShelfView, inspect: (String, Boolean) -> Unit) {
    val ui by controller.state.collectAsState()
    val tunnel by controller.tunnel.state.collectAsState()
    val commands = remember { DesktopLibraryCommands() }
    ConfigList(ui.saved, tunnel, ui.busy, ui.probes, controller, compact = true, shelfView = shelfView,
        inspect = inspect, onImport = { commands.openImport(it) }, onExportGroup = commands::exportGroup,
        onGroupRoutes = { inspect(it, true) }, onProfileRoutes = { inspect(it, false) }, onSelect = { inspect(it, false) }) {
        commands.CreateKey(controller)
    }
    commands.Dialogs(controller, ui.saved)
}

@Composable
internal fun DesktopScreen(controller: DesktopController, onRequestElevation: () -> Unit, onOpenNetwork: () -> Unit,
    preview: DesktopScreenPreview? = null, homeRequest: Int = 0, shelfView: DesktopShelfView = remember { DesktopShelfView() }, onHomeShown: (Boolean) -> Unit = {},
    reducedMotion: Boolean = false, showSidebarBrand: Boolean = true,
    topChrome: @Composable () -> Unit = { DesktopModeTabs(false, {}) }) {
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
        val proceed = { editorId = null; editorDirty = false; action() }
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
    var beforeTrace by remember { mutableStateOf(Tab.DIAGNOSTICS) }
    var beforeSite by remember { mutableStateOf(Tab.PROFILES) }
    val siteScope = rememberCoroutineScope()
    var siteCheck by remember { mutableStateOf<app.lernet.engine.site.SiteCheck?>(null) }
    val siteNavigationState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val journalTape = remember { app.lernet.ui.controls.JournalTape() }
    fun openSite(observation: app.lernet.engine.site.SiteObservation? = null) = navigate {
        if (tab != Tab.SITE) beforeSite = tab
        siteCheck?.stop()
        siteCheck = app.lernet.engine.site.SiteCheck(siteScope, observation?.let { controller.siteExitNames()?.apply(it) ?: it })
        tab = Tab.SITE
    }
    fun openTrace() = navigate {
        if (tab != Tab.TRACE) beforeTrace = tab
        tab = Tab.TRACE
    }
    var libraryOpen by rememberSaveable { mutableStateOf(false) }
    var choosingCassette by remember { mutableStateOf(false) }
    val mainFocus = androidx.compose.ui.platform.LocalFocusManager.current
    val cassetteFocus = remember { FocusRequester() }
    var pickerCaller by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(choosingCassette, tab, editorId) {
        if (tab != Tab.PROFILES || editorId != null) {
            choosingCassette = false
            pickerCaller = null
        } else if (!choosingCassette) {
            pickerCaller?.let { caller ->
                pickerCaller = null
                withFrameNanos {}
                if (!runCatching { caller.requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) }.getOrDefault(false)) cassetteFocus.requestFocus()
            }
        }
    }
    var inspectorOpen by rememberSaveable { mutableStateOf(false) }
    var dockBounds by remember { mutableStateOf<Rect?>(null) }
    var dockTarget by remember { mutableStateOf(false) }
    val siteDrop = remember { app.lernet.ui.controls.SiteReserveDrop() }
    val paneSettings = LocalWorkspacePanes.current ?: remember { WorkspacePaneSettings() }
    val inspectorHost = remember(paneSettings) { DesktopInspectorHost { paneSettings.inspectorHidden = false; inspectorOpen = true } }
    CompositionLocalProvider(LocalDesktopInspector provides inspectorHost.takeIf { ui.saved.profiles.isNotEmpty() }) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val showInspector = ui.saved.profiles.isNotEmpty()
    val panes = DesktopPaneWidths(maxWidth, paneSettings)
    val dockInspector = showInspector && panes.dockInspector
    val dockLibrary = panes.dockLibrary
    val library: @Composable () -> Unit = {
        DesktopWorkspaceSidebar(width = panes.library, showBrand = showSidebarBrand) {
            ConfigList(ui.saved, tunnel, ui.busy, ui.probes, controller, compact = true, shelfView = shelfView,
                choosing = choosingCassette, onEndSelection = { choosingCassette = false; libraryOpen = false },
                onFolderSelected = { id -> libraryOpen = false; choosingCassette = false; navigate { controller.selectFolder(id); tab = Tab.PROFILES } },
                onEditor = { profile -> libraryOpen = false; navigate { editorId = profile.id; tab = Tab.PROFILES } },
                dockBounds = { dockBounds.takeIf { tab == Tab.PROFILES && editorId == null } }, onDockHover = { dockTarget = it },
                siteDrop = siteDrop.takeIf { tab == Tab.SITE },
                onImport = { groupId -> commands.openImport(groupId) },
                onGroupRoutes = { groupId -> libraryOpen = false; navigate { routeOwnerId = "grp_$groupId"; tab = Tab.ROUTES } },
                onExportGroup = commands::exportGroup,
                onSelect = { id -> libraryOpen = false; choosingCassette = false; navigate { controller.select(id); tab = Tab.PROFILES } },
                onProfileRoutes = { id -> libraryOpen = false; navigate { routeOwnerId = id; tab = Tab.ROUTES } },
            ) {
                commands.CreateKey(controller)
            }
        }
    }
    Row(Modifier.fillMaxSize().background(background)) {
        if (dockLibrary) { library(); PaneGrip(true, panes) }
        Column(Modifier.weight(1f).fillMaxHeight().instrumentDesk()) {
            CompositionLocalProvider(LocalDesktopHeaderActions provides DesktopHeaderActions(
                library = { choosingCassette = false; if (panes.canDockLibrary) paneSettings.libraryHidden = dockLibrary else libraryOpen = true },
                inspector = if (showInspector) ({ if (panes.canDockInspector) paneSettings.inspectorHidden = dockInspector else inspectorOpen = true }) else null,
                libraryDocked = dockLibrary, inspectorDocked = dockInspector,
                settings = { navigate { tab = Tab.SETTINGS } },
            ), content = topChrome)
            val holding = ui.tried != null && tunnel.status != TunnelStatus.STOPPED
            val runningId = if (preview == null) controller.runningProfileId() else preview.runningProfileId
            Box(Modifier.weight(1f).fillMaxWidth()) {
              Column(Modifier.fillMaxSize().padding(panes.contentPadding)) {
                val editing = ui.saved.profiles.firstOrNull { it.id == editorId }
                if (editing != null) androidx.compose.runtime.key(editing.id) {
                    DesktopProfileEditor(editing, ui.saved, controller, { editorId = null; editorDirty = false },
                        embedded = true, onDirty = { editorDirty = it })
                } else when (tab) {
                    Tab.PROFILES -> ProfileHome(ui.saved, tunnel, ui.vpnStatus(tunnel), ui.probes, ui.tunnelLatencyMs, trace, controller,
                        runningProfileId = runningId,
                        dockTarget = dockTarget, onDockBounds = { dockBounds = it },
                        cassetteFocus = cassetteFocus,
                        onOpenLibrary = { caller ->
                            pickerCaller = caller
                            mainFocus.clearFocus(force = true)
                            choosingCassette = true
                            if (!dockLibrary) libraryOpen = true
                        },
                        onFirstImport = { raw ->
                            val group = ui.saved.groups.firstOrNull { it.id == ui.saved.selectedFolderId && it.subscriptionUrl == null }
                                ?: ui.saved.groups.singleOrNull { it.subscriptionUrl == null }
                            commands.openImport(group?.id, raw)
                        },
                        onFirstFolder = { controller.addGroup(it) },
                        onRestore = { chooseTransferFile(false)?.let(controller::importFrom) },
                        detail = homeDetail(ui, tunnel, holding),
                        onImport = { groupId -> commands.openImport(groupId) },
                        localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                        tried = ui.tried.takeIf { holding }, diagnostics = diagnostics,
                        onJournal = { navigate { tab = Tab.DIAGNOSTICS } },
                        onOpenRules = { owner -> routeOwnerId = owner; tab = Tab.ROUTES },
                        onOpenConfig = { profile -> navigate { editorId = profile; tab = Tab.PROFILES } },
                        connectionError = ui.connectionError, reducedMotion = reducedMotion, onOpenTrace = ::openTrace,
                        onNetworkReport = { tab = Tab.NETWORK },
                        onInspectPath = { paneSettings.inspectorHidden = false; if (!dockInspector) inspectorOpen = true },
                        onCheckSite = { openSite() })
                    Tab.NETWORK -> DesktopNetworkWorkspace(controller)
                    Tab.ROUTES -> DesktopRoutes(ui.saved, controller, routeOwnerId)
                    Tab.DIAGNOSTICS -> {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            if (journalTape.position == null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                InstrumentAuxKey(::openTrace, Modifier.testTag("diagnostics_trace")) { Text("Трасса") }
                                InstrumentAuxKey({ tab = Tab.NETWORK }, Modifier.testTag("diagnostics_network")) { Text("Сеть устройства") }
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                siteNavigationState.SaveableStateProvider("journal") {
                                    Diagnostics(tunnel, diagnostics, connectionHistory, controller, onCheckSite = { openSite(it) },
                                        deck = journalTape)
                                }
                            }
                        }
                    }
                    Tab.TRACE -> DesktopTracePage(ui.saved.traceHost(runningId.takeIf { ui.vpnStatus(tunnel).action != VpnAction.CONNECT }),
                        trace, controller, onBack = { tab = beforeTrace },
                        onJournal = { tab = Tab.DIAGNOSTICS })
                    Tab.SITE -> {
                        val sitePreview = preview?.site
                        val underlay by rememberUpdatedState(
                            if (sitePreview == null) app.lernet.ui.controls.connectionNetworkInventory().current.takeIf { it.transport.isNotBlank() }
                            else null,
                        )
                        val recent = sitePreview?.recent ?: remember(diagnostics.connections, connectionHistory, tunnel.attemptId) {
                            val labels = controller.siteExitNames()
                            (diagnostics.connections + connectionHistory).distinctBy { it.id }.mapNotNull {
                                it.siteObservation()?.let { entry -> labels?.apply(entry) ?: entry }
                            }
                        }
                        val owner = ui.saved.profiles.firstOrNull { it.id == runningId }?.let { profile ->
                            profile.groupId?.let { "grp_$it" } ?: profile.id
                        }
                        app.lernet.ui.controls.SiteCheckWorkspace(null, recent,
                            readContext = { sitePreview?.session?.context ?: controller.siteContext(underlay) },
                            retainedCheck = siteCheck,
                            readSession = { sitePreview?.session ?: controller.siteProbeSession { underlay } },
                            onBack = { tab = beforeSite }, sourceVersion = ui.saved,
                            reserveDrop = siteDrop,
                            onOpenJournal = { tab = Tab.DIAGNOSTICS }, onOpenRules = owner?.let { routeOwner ->
                                { routeOwnerId = routeOwner; tab = Tab.ROUTES }
                            })
                    }
                    Tab.SETTINGS -> Settings(ui.saved, controller, onRequestElevation, onOpenNetwork = onOpenNetwork,
                        onContext = { settingContext = it },
                        localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                        locked = ui.busy || tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RECONNECTING))
                }
              }
              DesktopNotices(ui, tunnel, holding, tab, controller, Modifier.align(Alignment.BottomCenter))
            }
            val primary = listOf(Tab.PROFILES, Tab.ROUTES, Tab.DIAGNOSTICS)
            val active = when (tab) {
                Tab.NETWORK, Tab.TRACE -> Tab.DIAGNOSTICS
                Tab.SITE -> beforeSite
                else -> tab
            }
            WorkspaceSectionKeys(primary, active, { it.label }, { next -> navigate { tab = next } },
                glyph = { when (it) {
                    Tab.PROFILES -> KeyGlyph.Deck
                    Tab.ROUTES -> KeyGlyph.Branch
                    else -> KeyGlyph.Pulse
                } },
                tag = { "top_${it.name.lowercase()}" }, reactivateSelected = tab != active)
        }
        if (showInspector) {
            val vpn = ui.vpnStatus(tunnel)
            val readings = buildList {
                val runningMember = if (preview == null) controller.runningProfileId() else preview.runningProfileId
                addAll(app.lernet.ui.controls.pathReadings(ui.waitingForNetwork, null, ui.reachability, ui.tunnelLatencyMs,
                    lastEndpoint = ui.inspectorEndpoint(runningMember)))
                ui.connectionError?.let { add(InspectorReading("Причина", it.message, LightGuide.problem)) }
            }
            val contextTitle = when (tab) {
                Tab.PROFILES -> "Проверка пути"
                Tab.ROUTES -> "Область правил"
                Tab.DIAGNOSTICS -> "Текущий сеанс"
                Tab.NETWORK -> "Источник наблюдений"
                Tab.TRACE -> "Проверка пути"
                Tab.SITE -> "Текущий сеанс"
                Tab.SETTINGS -> settingContext?.title ?: "Настройки клиента"
            }
            val details = when (tab) {
                Tab.ROUTES -> listOf(InspectorReading("Владелец", ui.saved.profiles.firstOrNull { it.id == routeOwnerId }?.name
                    ?: ui.saved.groups.firstOrNull { "grp_" + it.id == routeOwnerId }?.name ?: "Текущий источник"),
                    InspectorReading("Правил в библиотеке", ui.saved.rules.size.toString()))
                Tab.SETTINGS -> if (settingContext == null) ui.saved.settingEffects(
                    ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING }).readings(null)
                else buildList {
                    val chosen = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }
                    val full = controller.effectiveMode(chosen) == RunMode.FULL_VPN
                    add(InspectorReading("Сеанс", vpn.text))
                    add(InspectorReading("Выбрана кассета", chosen?.name ?: "Нет выбранной кассеты"))
                    if (chosen != null) {
                        add(InspectorReading("При следующем запуске кассеты", if (full) "Полный VPN" else "Прокси"))
                        if (!full && (chosen.modeOverride ?: ui.saved.mode) == RunMode.FULL_VPN.name) {
                            add(InspectorReading("Для полного VPN", "Нужны права администратора", LightGuide.warning))
                        } else add(InspectorReading("Источник режима", if (chosen.modeOverride == null) "Общие настройки" else "Свойства кассеты"))
                    }
                    when (settingContext) {
                        SettingPanel.DEFAULTS, SettingPanel.RECOVERY ->
                            add(InspectorReading("Собственный DNS", if (chosen?.dnsJson.isNullOrBlank()) "Не задан" else "Есть в кассете"))
                        SettingPanel.PROXY -> if (tunnel.status == TunnelStatus.RUNNING)
                            ui.localProxy?.let { add(InspectorReading("Действующий вход", it.address)) }
                        SettingPanel.INTEGRATION, SettingPanel.APPEARANCE, SettingPanel.LOGGING, SettingPanel.UPDATES ->
                            add(InspectorReading("Профили в библиотеке", ui.saved.profiles.size.toString()))
                        else -> Unit
                    }
                }
                Tab.NETWORK -> listOf(InspectorReading("Система", "Windows"),
                    InspectorReading("Сеанс", vpn.text))
                else -> readings
            }
            val profile = ui.saved.profiles.firstOrNull { it.id == editorId }
            val profileReadings = profile?.let {
                listOf(InspectorReading("Конфиг", it.name),
                    InspectorReading("Источник", it.selectedOutbound?.type?.uppercase() ?: "—"),
                    InspectorReading("Изменения", if (editorDirty) "Черновик" else "Сохранено"))
            }
            if (dockInspector) PaneGrip(false, panes)
            DesktopInspector(if (profile == null) contextTitle else "Свойства профиля", profileReadings ?: details, null,
                inspectorOpen && !panes.canDockInspector, { inspectorOpen = false }, dockInspector, panes.inspector,
                if (tab == Tab.PROFILES && profile == null) ({ navigate { tab = Tab.DIAGNOSTICS } }) else null,
                if (profile == null && tab != Tab.TRACE) ::openTrace else null)
        }
    }
    if (!dockLibrary && libraryOpen) DesktopSideSheet(true, { libraryOpen = false; choosingCassette = false }, panes.library,
        title = if (choosingCassette) null else "Библиотека", content = library)
    }
    }
    leaveEditor?.let { leave ->
        InstrumentDialog({ leaveEditor = null }, title = { Text("Выйти из редактора?") }, text = { Text("Изменения профиля ещё не сохранены.") },
            confirmButton = { InstrumentCommand({ leaveEditor = null; leave() }) { Text("Выйти") } },
            dismissButton = { InstrumentAuxKey({ leaveEditor = null }) { Text("Продолжить правку") } })
    }
    commands.Dialogs(controller, ui.saved)
}

@Composable
private fun DesktopNotices(ui: DesktopUiState, tunnel: TunnelSnapshot, holding: Boolean, tab: Tab,
    controller: DesktopController, modifier: Modifier) {
    val status = if (holding) "Нет связи · VPN держим" else
        (if (tunnel.status == TunnelStatus.RUNNING) ui.healthMessage else tunnel.message).ifBlank { "Готово к подключению" }
    val progress = ui.changingConnection || tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RECONNECTING)
    val message = ui.message.takeIf { it.isNotBlank() && it != status && it !in plainStates &&
        !(tab == Tab.PROFILES && progress) && ui.connectionError == null }
    val deleted by controller.deleted.collectAsState()
    LaunchedEffect(deleted) {
        if (deleted != null) { delay(10_000); controller.dismissDeleted() }
    }
    val notice = listOfNotNull(ui.guardProblem, ui.networkWarning.takeIf(String::isNotBlank), message).distinct().joinToString("\n")
    var dismissed by remember(notice) { mutableStateOf(false) }
    if ((notice.isBlank() || dismissed) && deleted == null) return
    Surface(modifier.padding(12.dp).widthIn(max = 590.dp), color = LightGuide.panel,
        shape = RoundedCornerShape(8.dp), shadowElevation = 6.dp) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (notice.isNotBlank() && !dismissed) InfoBar(notice, null,
                if (ui.guardProblem != null) desktopColors.error else if (ui.networkWarning.isNotBlank()) LightGuide.problem else muted) {
                InstrumentAuxKey({ dismissed = true }) { Text("Закрыть") }
            }
            deleted?.let { item ->
                InfoBar("Конфиг «${item.profile.name}» удалён", null, muted, Modifier.testTag("deleted_bar")) {
                    InstrumentAuxKey(onClick = controller::undoDelete, modifier = Modifier.testTag("undo_delete")) { Text("Отменить") }
                    InstrumentAuxKey(onClick = controller::dismissDeleted) { Text("Закрыть") }
                }
            }
        }
    }
}

@Composable
internal fun ConfigList(saved: StoredState, tunnel: TunnelSnapshot, busy: Boolean, probes: Map<String, ProbeResult>,
    controller: DesktopController, compact: Boolean = false, onImport: (String?) -> Unit, onGroupRoutes: (String) -> Unit,
    onExportGroup: (StoredGroup) -> Unit, onSelect: (String) -> Unit, onProfileRoutes: (String) -> Unit = {},
    dockBounds: () -> Rect? = { null }, onDockHover: (Boolean) -> Unit = {}, onEditor: ((StoredProfile) -> Unit)? = null,
    siteDrop: app.lernet.ui.controls.SiteReserveDrop? = null,
    choosing: Boolean = false, onEndSelection: () -> Unit = {}, shelfView: DesktopShelfView = remember { DesktopShelfView() },
    inspect: ((String, Boolean) -> Unit)? = null, onFolderSelected: (String) -> Unit = controller::selectFolder, addAction: @Composable () -> Unit) {
    // Сознательная смена конфига всегда разрешена (решения 23.10 п.1): спрашиваем, не блокируем.
    val selectProfile = confirmedProfileSelection(saved, tunnel, onSelect)
    val selectFolder = confirmedProfileSelection(saved, tunnel, onFolderSelected, folder = true)
    if (choosing) {
        DesktopCassetteChooser(saved, probes, shelfView, onEndSelection, selectProfile, selectFolder)
        return
    }
    var settingsGroup by remember { mutableStateOf<String?>(null) }
    var openFolderBoost by remember { mutableStateOf(false) }
    fun openFolderSettings(groupId: String, boost: Boolean = false) {
        openFolderBoost = boost
        settingsGroup = groupId
    }
    val search = shelfView.search
    val grouped = remember(saved.profiles) { saved.profiles.groupBy { it.groupId } }
    saved.groups.firstOrNull { it.id == settingsGroup }?.let { group ->
        FolderConnectionDialog(group.name, grouped[group.id].orEmpty().map { it.id to it.name },
            group.connection, group.autoSwap, folderId = group.id, boostRuntime = controller.boostRuntime,
            openBoost = openFolderBoost, close = { settingsGroup = null }) { swap, policy ->
            if (controller.setFolderConnection(group.id, swap, policy)) settingsGroup = null
        }
    }
    var editProfile by remember { mutableStateOf<StoredProfile?>(null) }
    var comparing by remember { mutableStateOf<String?>(null) }
    var subscriptionInfo by remember { mutableStateOf<String?>(null) }
    saved.groups.firstOrNull { it.id == subscriptionInfo }?.let { folder ->
        folder.subscriptionUrl?.let { url ->
            app.lernet.ui.controls.SubscriptionDetails(folder.name, url, saved.profiles.count { it.groupId == folder.id },
                controller::subscriptionEntry, controller::refreshSubscription) { subscriptionInfo = null }
        }
    }
    val compare: ((String) -> Unit)? = if (saved.profiles.size > 1) ({ comparing = it }) else null
    comparing?.let { origin ->
        val slots = remember(saved.profiles, saved.groups) {
            val folders = saved.groups.associate { it.id to it.name }
            saved.profiles.map { profile ->
                val outbound = profile.selectedOutbound
                app.lernet.ui.controls.ComparisonSlot(profile.id, profile.name, folders[profile.groupId] ?: "Без папки",
                    outbound?.type?.uppercase().orEmpty()) {
                    app.lernet.config.model.ProfileFacts.of(outbound, profile.outbounds.size, profile.modeOverride,
                        profile.dnsPolicy, !profile.dnsJson.isNullOrBlank(), !profile.extensionsJson.isNullOrBlank(),
                        SubscriptionFolders.owned(profile.subscriptionUrl))
                }
            }
        }
        app.lernet.ui.controls.CompareProfiles(origin, slots) { comparing = null }
    }
    val openEditor: (StoredProfile) -> Unit = onEditor ?: { editProfile = it }
    var renameGroup by remember { mutableStateOf<StoredGroup?>(null) }
    var deleteGroup by remember { mutableStateOf<StoredGroup?>(null) }
    var groupMenu by remember { mutableStateOf<String?>(null) }
    var moveMenu by remember { mutableStateOf(false) }
    val expanded = remember(saved.groups, shelfView.collapsed) { saved.groups.map { it.id }.toSet() - shelfView.collapsed }
    fun openFolder(id: String) { shelfView.collapsed = shelfView.collapsed - id }
    fun toggleFolder(id: String) {
        shelfView.collapsed = if (id in expanded) shelfView.collapsed + id else shelfView.collapsed - id
    }
    val profileBounds = remember { mutableStateMapOf<String, Rect>() }
    val groupBounds = remember { mutableStateMapOf<String, Rect>() }
    var rootBounds by remember { mutableStateOf<Rect?>(null) }
    var listBounds by remember { mutableStateOf<Rect?>(null) }
    val listState = rememberLazyListState(shelfView.firstIndex, shelfView.firstOffset)
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> shelfView.firstIndex = index; shelfView.firstOffset = offset }
    }
    var grip by remember { mutableStateOf<LibraryGrip?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    val draggingId = grip?.takeUnless { it.folder }?.id
    val draggingGroupId = grip?.takeIf { it.folder }?.id
    val dragDelta = pointer - origin
    val density = androidx.compose.ui.platform.LocalDensity.current
    fun windowPoint(local: Offset) = local + (listBounds?.topLeft ?: Offset.Zero)
    val profilesById = remember(saved.profiles) { saved.profiles.associateBy { it.id } }
    val groupsById = remember(saved.groups) { saved.groups.associateBy { it.id } }
    fun landing(point: Offset, id: String): app.lernet.ui.controls.LibraryLanding? {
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
            SubscriptionFolders.owned(profilesById[destination.zone.profileId]?.subscriptionUrl)) return null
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
            if (!source.folder) selectProfile(source.id)
            else if (!grouped[source.id].isNullOrEmpty()) selectFolder(source.id)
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
    Column(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (grip != null && it.type == KeyEventType.KeyDown && it.key == Key.Escape) { grip = null; true } else false
    }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 31.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(hint ?: (app.lernet.engine.text.ConfigListWords.TITLE + " · " + saved.profiles.size), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                addAction()
                if (saved.profiles.isNotEmpty()) {
                    var commandsOpen by remember { mutableStateOf(false) }
                    Box {
                        GroupActionButton("Действия библиотеки", { commandsOpen = true }) { KeyIcon(KeyGlyph.MoreHorizontal, tint = it) }
                        InstrumentMenu(commandsOpen, { commandsOpen = false }) {
                            InstrumentMenuItem(text = { Text("Проверить все") }, enabled = probes.values.none { it.checking }, onClick = {
                                commandsOpen = false
                                controller.probe(saved.profiles.map { it.id })
                            })
                        }
                    }
                }
            }
            if (saved.profiles.isNotEmpty() || saved.groups.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                InstrumentSearch(search, { shelfView.search = it }, "Поиск по библиотеке",
                    Modifier.fillMaxWidth().testTag("library_search"))
            }
            val known = saved.profiles.mapNotNull { probes[it.id] }
            if (known.isNotEmpty()) {
                val done = known.filter { !it.checking }
                Text(app.lernet.engine.text.ConfigListWords.summary(done.size, saved.profiles.size, done.count { it.latencyMs != null }, known.any { it.checking }),
                    modifier = Modifier.padding(top = 7.dp), color = muted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = LightGuide.outlineMuted)
            Spacer(Modifier.height(6.dp))
            LazyColumn(state = listState, modifier = Modifier.weight(1f).onGloballyPositioned { listBounds = it.boundsInWindow() }
                .libraryPointer(sourceAt = { local ->
                    val point = windowPoint(local)
                    val profile = profileBounds.entries.firstOrNull { it.value.contains(point) &&
                        point.x < it.value.right - with(density) { 40.dp.toPx() } }
                    val group = groupBounds.entries.firstOrNull { it.value.contains(point) &&
                        point.x < it.value.right - with(density) { 72.dp.toPx() } }
                    when {
                        profile != null -> LibraryGrip(profile.key, false)
                        group != null -> LibraryGrip(group.key, true)
                        else -> null
                    }
                }, begin = { source, local -> origin = windowPoint(local); pointer = origin; grip = source },
                    move = { pointer = windowPoint(it) }, finish = { drop(it) }, cancel = { grip = null }),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (saved.profiles.isEmpty() && saved.groups.isEmpty()) item {
                    app.lernet.ui.controls.EmptySignalPanel("Библиотека пуста",
                        "Добавь ссылку или выбери файл. Кассету можно будет перенести в папку и поставить в гнездо.",
                        Modifier.testTag("library_empty"), "Импорт", { onImport(null) }, media = true)
                } else if (search.isNotBlank() && saved.profiles.none { it.name.contains(search, true) } &&
                    saved.groups.none { it.name.contains(search, true) }) item {
                    app.lernet.ui.controls.EmptySignalPanel("Нет совпадений", "Попробуй часть названия кассеты или папки.",
                        Modifier.testTag("library_empty_filter"), "Сбросить поиск", { shelfView.search = "" }, media = true)
                }
                saved.groups.forEach { group ->
                    val folderMatches = group.name.contains(search, ignoreCase = true)
                    val visible = grouped[group.id].orEmpty().filter { folderMatches || it.name.contains(search, true) }
                    if (!folderMatches && visible.isEmpty()) return@forEach
                    item("group-" + group.id) {
                        DisposableEffect(group.id) { onDispose { groupBounds.remove(group.id) } }
                        val groupFocus = remember(group.id) { FocusRequester() }
                        LibraryRow(
                            modifier = Modifier.fillMaxWidth().testTag("library_folder_" + group.id)
                                .onGloballyPositioned { groupBounds[group.id] = it.boundsInWindow() }
                                .insertionEdge(hoveredGroupOrder?.takeIf { it.key == group.id }?.let { pointer.y > it.value.center.y })
                                .graphicsLayer { translationY = if (draggingGroupId == group.id) dragDelta.y else 0f
                                    shadowElevation = if (draggingGroupId == group.id) 20f else 0f }
                                .focusRequester(groupFocus).focusable()
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                                        deleteGroup = group; true
                                    } else false
                                }
                                .clickable {
                                    groupFocus.requestFocus()
                                    when {
                                        inspect != null -> inspect(group.id, true)
                                        !grouped[group.id].isNullOrEmpty() -> selectFolder(group.id)
                                        group.subscriptionUrl != null -> openFolderSettings(group.id)
                                        else -> onImport(group.id)
                                    }
                                },
                            selected = saved.selectedFolderId == group.id,
                            lifted = draggingGroupId == group.id,
                            target = hoveredGroup == group.id,
                        ) {
                            val subscription = SubscriptionFolders.owned(group.subscriptionUrl)
                            val members = grouped[group.id].orEmpty()
                            Row(Modifier.fillMaxWidth().padding(start = 1.dp, end = 5.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                app.lernet.ui.controls.FolderDisclosure(group.id in expanded || search.isNotBlank(), { toggleFolder(group.id) },
                                    "library_expand_" + group.id, enabled = search.isBlank())
                                if (subscription) SubscriptionGlobe() else FolderGlyph()
                                Spacer(Modifier.width(7.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(group.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(configCount(members.size),
                                            color = muted, fontSize = 12.sp, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
                                        if (group.autoSwap) {
                                            Spacer(Modifier.width(4.dp))
                                            Text(app.lernet.engine.text.ConfigListWords.AUTO, color = green, fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                                                    .background(green.copy(alpha = .12f))
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                                    .semantics { contentDescription = app.lernet.engine.text.ConfigListWords.AUTO_DESCRIPTION })
                                        }
                                    }
                                    val groupResults = members.mapNotNull { probes[it.id] }
                                    val checking = groupResults.count { it.checking }
                                    if (checking > 0) {
                                        CompactLabel(app.lernet.engine.text.ConfigListWords.folderChecking(checking, members.size),
                                            "Замер $checking/${members.size}", color = muted, style = MaterialTheme.typography.labelSmall)
                                    } else if (groupResults.isNotEmpty()) {
                                        val answers = groupResults.count { it.latencyMs != null }
                                        CompactLabel(app.lernet.engine.text.ConfigListWords.folderAnswer(answers, members.size),
                                            "Ответы $answers/${members.size}", color = blue, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                GroupActionButton("Проверить серверы папки",
                                    onClick = { controller.probe(members.map { it.id }) }) { color ->
                                    PingGlyph(color)
                                }
                                Spacer(Modifier.width(2.dp))
                                Box {
                                    GroupActionButton("Действия с папкой", onClick = { groupMenu = group.id }) { color ->
                                        KeyIcon(KeyGlyph.MoreVertical, tint = color)
                                    }
                                    InstrumentMenu(expanded = groupMenu == group.id, onDismissRequest = { groupMenu = null }) {
                                        if (subscription) {
                                            InstrumentMenuItem(text = { Text("Сведения о подписке") }, onClick = {
                                                groupMenu = null
                                                subscriptionInfo = group.id
                                            })
                                            InstrumentMenuItem(text = { Text("Обновить список") }, onClick = {
                                                group.subscriptionUrl?.let(controller::refreshSubscription)
                                                groupMenu = null
                                            })
                                        } else {
                                            InstrumentMenuItem(text = { Text("Добавить конфиг сюда") }, onClick = { onImport(group.id); groupMenu = null })
                                        }
                                        InstrumentMenuItem(text = { Text("Настройки выхода папки") },
                                            onClick = { groupMenu = null; openFolderSettings(group.id) })
                                        InstrumentMenuItem(text = { Text("Boost") },
                                            onClick = { groupMenu = null; openFolderSettings(group.id, boost = true) })
                                        InstrumentMenuItem(text = { Text("Правила папки") }, onClick = { onGroupRoutes(group.id); groupMenu = null })
                                        InstrumentMenuItem(text = { Text("Экспортировать папку") }, onClick = { groupMenu = null; onExportGroup(group) })
                                        InstrumentMenuItem(text = { Text("Переименовать") }, onClick = { renameGroup = group; groupMenu = null })
                                        InstrumentMenuItem(
                                            text = { Text(if (subscription) "Удалить подписку" else "Удалить папку") },
                                            onClick = { deleteGroup = group; groupMenu = null },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    items(if (group.id in expanded || search.isNotBlank()) visible else emptyList(), key = { it.id }) { profile ->
                        DisposableEffect(profile.id) { onDispose { profileBounds.remove(profile.id) } }
                        ProfileRow(profile, saved.selectedFolderId == null && profile.id == saved.selectedProfileId, true, probes[profile.id],
                            canMoveEarlier = grouped[group.id]?.firstOrNull()?.id != profile.id, canMoveLater = grouped[group.id]?.lastOrNull()?.id != profile.id,
                            onProbe = { controller.probe(listOf(profile.id)) }, onMove = { controller.moveProfile(profile.id, it) }, compare = compare,
                            onDuplicate = { controller.duplicateProfile(profile.id) }, onRename = { controller.rename(profile.id, it) },
                            groups = saved.groups.filter { !SubscriptionFolders.owned(it.subscriptionUrl) }, onSetGroup = { destination ->
                                if (controller.setGroup(profile.id, destination) && destination != null) openFolder(destination)
                            },
                            allowMount = inspect == null, dragging = draggingId == profile.id, insertionAfter = target?.takeIf { it.zone.profileId == profile.id }?.after, indent = true, dragOffset = dragDelta,
                            onBounds = { profileBounds[profile.id] = it },

                            onDelete = { controller.delete(profile.id) }, compact = compact, assignedCountry = group.connection.countries[profile.id],
                            onEdit = { openEditor(profile) }, onRules = { onGroupRoutes(group.id) }) {
                            if (inspect != null) inspect(profile.id, false) else selectProfile(profile.id)
                        }
                    }
                }
                items(grouped[null].orEmpty().filter { it.name.contains(search, true) }, key = { it.id }) { profile ->
                    DisposableEffect(profile.id) { onDispose { profileBounds.remove(profile.id) } }
                    ProfileRow(profile, saved.selectedFolderId == null && profile.id == saved.selectedProfileId, true, probes[profile.id],
                        canMoveEarlier = grouped[null]?.firstOrNull()?.id != profile.id, canMoveLater = grouped[null]?.lastOrNull()?.id != profile.id,
                        onProbe = { controller.probe(listOf(profile.id)) }, onMove = { controller.moveProfile(profile.id, it) }, compare = compare,
                        onDuplicate = { controller.duplicateProfile(profile.id) }, onRename = { controller.rename(profile.id, it) },
                        groups = saved.groups.filter { !SubscriptionFolders.owned(it.subscriptionUrl) }, onSetGroup = { destination ->
                            if (controller.setGroup(profile.id, destination) && destination != null) openFolder(destination)
                        },
                        allowMount = inspect == null, dragging = draggingId == profile.id, insertionAfter = target?.takeIf { it.zone.profileId == profile.id }?.after, indent = false, dragOffset = dragDelta,
                        onBounds = { profileBounds[profile.id] = it },

                        onDelete = { controller.delete(profile.id) }, compact = compact,
                        onEdit = { openEditor(profile) }, onRules = { onProfileRoutes(profile.id) }) {
                        if (inspect != null) inspect(profile.id, false) else selectProfile(profile.id)
                    }
                }
                if (draggingId != null) item("drop-root") {
                    DisposableEffect(Unit) { onDispose { rootBounds = null } }
                    Surface(color = if (hoveredRoot) LightGuide.selection else panel, shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (hoveredRoot) blue else desktopColors.outline),
                        modifier = Modifier.fillMaxWidth().onGloballyPositioned { rootBounds = it.boundsInWindow() }) {
                        Text("На верхний уровень", color = if (hoveredRoot) blue else muted, modifier = Modifier.padding(14.dp))
                    }
                }
            }
    }

    renameGroup?.let { group ->
        NameDialog("Название папки", group.name, { renameGroup = null }) {
            controller.renameGroup(group.id, it); renameGroup = null
        }
    }
    deleteGroup?.let { group ->
        val confirm = { controller.deleteGroup(group.id); deleteGroup = null }
        val subscription = SubscriptionFolders.owned(group.subscriptionUrl)
        app.lernet.ui.controls.RemoveLibraryItem(if (subscription) "Удалить подписку?" else "Удалить папку?", group.name,
            if (subscription) "Папка и конфиги из подписки будут удалены. Скопированные себе конфиги останутся."
            else "Конфиги останутся в общем списке. Правила папки будут удалены.",
            { deleteGroup = null }, confirm, modifier = Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.Enter, Key.NumPadEnter -> { confirm(); true }
                    Key.Escape -> { deleteGroup = null; true }
                    else -> false
                }
            },
        )
    }
    editProfile?.let { profile -> DesktopProfileEditor(profile, saved, controller) { editProfile = null } }
}

@Composable
internal fun ProfileHome(saved: StoredState, tunnel: TunnelSnapshot, vpn: VpnStatus, probes: Map<String, ProbeResult>, tunnelLatencyMs: Long?, trace: TraceSnapshot,
    controller: DesktopController, onImport: (String?) -> Unit,
    localProxy: LocalProxyAccess?, tried: FailoverReport?, diagnostics: CoreDiagnostics,
    onOpenRules: (String) -> Unit, detail: String? = null,
    connectionError: ConnectionError? = null, reducedMotion: Boolean = false, runningProfileId: String? = null,
    dockTarget: Boolean = false, onDockBounds: (Rect?) -> Unit = {},
    onFirstImport: ((String) -> Unit)? = null, onFirstFolder: ((String) -> Unit)? = null, onRestore: (() -> Unit)? = null,
    onOpenLibrary: ((FocusRequester) -> Unit)? = null, cassetteFocus: FocusRequester = remember { FocusRequester() },
    onOpenTrace: (() -> Unit)? = null, onNetworkReport: (() -> Unit)? = null, onInspectPath: (() -> Unit)? = null,
    onJournal: (() -> Unit)? = null,
    onOpenConfig: ((String) -> Unit)? = null, onCheckSite: (() -> Unit)? = null) {
    val selected = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
    if (selected == null) {
        val folder = saved.groups.firstOrNull { it.id == saved.selectedFolderId && it.subscriptionUrl == null }
            ?: saved.groups.singleOrNull { it.subscriptionUrl == null }
        FirstProfilePanel(onFirstImport ?: { onImport(folder?.id) },
            onFirstFolder ?: { controller.addGroup(it); Unit }, onRestore ?: { chooseTransferFile(false)?.let(controller::importFrom); Unit },
            folderName = folder?.name) { receive ->
            var fileError by remember { mutableStateOf<String?>(null) }
            app.lernet.ui.controls.EmptyCassetteSlot({
                chooseConfigText()?.onSuccess { fileError = null; receive(it) }
                    ?.onFailure { fileError = app.lernet.engine.text.UserText.of(it, "Не удалось прочитать файл") }
            }, fileError)
        }
        return
    }
    val active = vpn.action != VpnAction.CONNECT
    val traceHost = remember(saved, active, runningProfileId) { saved.traceHost(runningProfileId.takeIf { active }) }
    val stop = app.lernet.ui.controls.confirmedSessionStop(vpn, runningProfileId ?: selected.id, controller::disconnect)
    val holding = tried != null
    val proxyMode = controller.effectiveMode(selected) == RunMode.PROXY
    val group = saved.groups.firstOrNull { it.id == selected.groupId }
    val failed = vpn == VpnStatus.FAILED
    val failureAnchor = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
        .takeIf { failed && !active && !holding }
    val statusTitle = if (vpn == VpnStatus.JAMMED || vpn == VpnStatus.ALL_SILENT) detail?.ifBlank { null } ?: vpn.text else vpn.text
    val statusTone = vpnColor(vpn.tone)
    // Audit H7: one attention zone, the most important note first and «Ещё N» for the rest.
    val attention = buildList<@Composable () -> Unit> {
        // Same order as the phone: the error card first, then the hold report with its buttons inside.
        if (failureAnchor != null) add {
            Box(Modifier.bringIntoViewRequester(failureAnchor)) {
                HomeFailedCard(connectionError, tunnel.message, selected, controller, onOpenRules, onOpenLibrary)
            }
        }
        tried?.let { report -> add { FailoverReportCard(report) { HoldActions(saved, selected, controller) } } }
        if (hasSkippedConditions(saved, selected)) add { HomeSkippedConditions(saved, selected) }
        if (proxyMode) add { HomeNote(HomeWords.PROXY_NOTE) }
    }
    var attentionOpen by remember { mutableStateOf(false) }
    val traceAnchor = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 826.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            app.lernet.ui.controls.HomeConsoleHeading("Пульт", traceAnchor.takeIf { traceHost.isNotBlank() }, onCheckSite)
            val hint = detail?.takeIf { it.isNotBlank() && it != statusTitle && !failed }
                ?: when (vpn) {
                    VpnStatus.ONLINE -> "Туннель активен"
                    VpnStatus.OFF -> "Кассета установлена"
                    VpnStatus.FAILED -> connectionError?.message?.let { app.lernet.engine.text.UserText.clean(it, "") }
                        ?.takeIf { it.isNotBlank() } ?: app.lernet.engine.text.CoreFailureWords.title(tunnel.message)
                    else -> null
                }
            ConnectionConsole(statusTitle, hint, statusTone,
                problem = failureAnchor,
                meter = app.lernet.ui.controls.sessionMeterSlot(controller.sessionTrail,
                    { id -> saved.profiles.firstOrNull { it.id == id }?.name }, onJournal),
                actionLabel = if (holding || failed) null else when (vpn.action) {
                    VpnAction.CONNECT -> "Подключить"
                    VpnAction.DISCONNECT -> "Отключить"
                    VpnAction.WAIT -> null
                },
                elapsed = app.lernet.ui.controls.sessionElapsed(tunnel.runningSinceEpochMs.takeIf { tunnel.status == TunnelStatus.RUNNING }),
                power = { diameter ->
                ConnectionPower(vpn, statusTitle, reducedMotion, diameter) {
                    when (vpn.action) {
                        VpnAction.CONNECT -> controller.connect()
                        VpnAction.DISCONNECT -> stop()
                        VpnAction.WAIT -> Unit
                    }
                }
            }, source = {
                HomeProfileLine(saved, selected, group, proxyMode, cassetteFocus, onOpenLibrary,
                    dockTarget = dockTarget, onDockBounds = onDockBounds,
                    inspection = onOpenConfig?.let { edit ->
                        app.lernet.ui.controls.CassetteInspection(vpn.text, { onOpenRules(routeOwner(selected)) }, { edit(selected.id) })
                    },
                    latencyMs = probes[selected.id]?.takeUnless { it.latencyIsEndToEnd }?.latencyMs,
                    activeExit = runningProfileId?.let { id -> saved.profiles.firstOrNull { it.id == id }?.name },
                    verified = vpn == VpnStatus.ONLINE && runningProfileId == selected.id, reducedMotion = reducedMotion)
            })
            app.lernet.ui.controls.ConnectionPathStrip(
                network = if (vpn == VpnStatus.WAITING_NETWORK) "Нет связи" else "Исходная сеть",
                scheme = group?.name ?: "Профиля",
                exit = vpn.exitLabel(proxyMode),
                openNetwork = onNetworkReport,
                openScheme = { onOpenRules(routeOwner(selected)) },
                openExit = onInspectPath,
            )
            if (attention.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().testTag("home_attention"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    attention.first()()
                    if (attention.size > 1) {
                        if (attentionOpen) attention.drop(1).forEach { it() }
                        InstrumentAuxKey(onClick = { attentionOpen = !attentionOpen }, modifier = Modifier.testTag("home_attention_more")) {
                            Text(if (attentionOpen) HomeWords.ATTENTION_LESS else HomeWords.attentionMore(attention.size - 1))
                        }
                    }
                }
            }
            if (traceHost.isNotBlank()) app.lernet.ui.controls.HomeTracePanel(onOpenTrace, traceAnchor) {
                HopJourney(trace.forHost(traceHost), traceHost, controller.tracer::cancel) { controller.traceServer(traceHost) }
            }
            ProfileDnsPanel(selected.dnsJson, selected.selectedOutbound?.tag ?: "proxy",
                app.lernet.config.model.DnsPolicy.fromStorage(selected.dnsPolicy.takeUnless { it == "SYSTEM" } ?: saved.defaultDnsPolicy), saved.directDnsServer)
            // While LerNET holds the tunnel the report says what was tried; the checks would only repeat it.
            if (!holding) HomeLinkPanel(selected, tunnel, vpn, probes[selected.id], tunnelLatencyMs, diagnostics, controller)
        }
    }
}

@Composable
private fun HomeProfileLine(saved: StoredState, selected: StoredProfile, group: StoredGroup?, proxyMode: Boolean, focus: FocusRequester,
    onOpenLibrary: ((FocusRequester) -> Unit)?, latencyMs: Long?, activeExit: String?, verified: Boolean,
    reducedMotion: Boolean, dockTarget: Boolean, onDockBounds: (Rect?) -> Unit,
    inspection: app.lernet.ui.controls.CassetteInspection?) {
    val directory = group?.takeIf { it.id == saved.selectedFolderId }
    DisposableEffect(Unit) { onDispose { onDockBounds(null) } }
    Box {
        ProfileSelector(
            name = directory?.name ?: selected.name,
            subtitle = directory?.let { app.lernet.ui.controls.orderLabel(it.connection.order) }
                ?: HomeWords.profileSubtitle(group?.name, group?.autoSwap == true, proxyMode),
            modifier = Modifier.then(if (inspection == null) Modifier.focusRequester(focus) else Modifier)
                .onGloballyPositioned { onDockBounds(it.boundsInWindow()) }, dropTarget = dockTarget,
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
internal fun confirmedProfileSelection(saved: StoredState, tunnel: TunnelSnapshot, onSelect: (String) -> Unit, folder: Boolean = false): (String) -> Unit {
    var pendingSwitchId by remember { mutableStateOf<String?>(null) }
    pendingSwitchId?.let { id ->
        val name = (if (folder) saved.groups.firstOrNull { it.id == id }?.name else saved.profiles.firstOrNull { it.id == id }?.name) ?: return@let
        InstrumentDialog(
            onDismissRequest = { pendingSwitchId = null },
            title = { Text("Сменить и переподключить?") },
            text = {
                val current = saved.groups.firstOrNull { it.id == saved.selectedFolderId }?.name
                    ?: saved.profiles.firstOrNull { it.id == saved.selectedProfileId }?.name
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    app.lernet.ui.controls.SourceChange(current, name)
                }
            },
            confirmButton = {
                app.lernet.ui.controls.SpringCommand("Отмена", "Сменить", true, { pendingSwitchId = null }) {
                    pendingSwitchId = null
                    onSelect(id)
                }
            },
        )
    }

    return { id ->
        val active = tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RUNNING, TunnelStatus.RECONNECTING)
        val changesMember = if (folder) saved.profiles.none { it.id == saved.selectedProfileId && it.groupId == id } else id != saved.selectedProfileId
        if (active && changesMember) pendingSwitchId = id else onSelect(id)
    }
}

/** The phone's error card: what failed, «Подробнее» with the technical line, «Повторить», «Другой конфиг», the journal. */
@Composable
private fun HomeFailedCard(error: ConnectionError?, technical: String, selected: StoredProfile,
    controller: DesktopController, onOpenRules: (String) -> Unit, onOpenLibrary: ((FocusRequester) -> Unit)?) {
    // As on the phone the card names what failed; «Не удалось подключиться» is already the headline above it.
    val title = (error?.message ?: technical.takeIf { it.isNotBlank() && it !in plainStates })
        ?.let { app.lernet.engine.text.UserText.clean(it, it) }?.takeIf { it.isNotBlank() } ?: HomeWords.FAILED
    val detail = technical.takeIf { it.isNotBlank() && it != title && it !in plainStates }
    var expanded by remember { mutableStateOf(false) }
    val onCard = ButtonDefaults.textButtonColors(contentColor = desktopColors.onErrorContainer)
    Surface(color = desktopColors.errorContainer, contentColor = desktopColors.onErrorContainer, shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("connection_error_card")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (detail != null) {
                InstrumentAuxKey(colors = onCard, onClick = { expanded = !expanded }) { Text(if (expanded) HomeWords.HIDE_DETAILS else HomeWords.DETAILS) }
                if (expanded) {
                    Text(detail, fontSize = 12.sp)
                    InstrumentAuxKey(colors = onCard, onClick = { copyToClipboard(detail) }) { Text("Скопировать") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InstrumentCommand(onClick = { controller.dismissConnectionError(); controller.connect() }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = desktopColors.error, contentColor = desktopColors.onError)) {
                    Text(HomeWords.RETRY)
                }
                if (onOpenLibrary != null) {
                    val focus = remember { FocusRequester() }
                    InstrumentKey(onClick = { onOpenLibrary(focus) }, modifier = Modifier.weight(1f).focusRequester(focus)) { Text(HomeWords.OTHER_CONFIG) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.routeOwnerId?.let { owner -> InstrumentAuxKey(colors = onCard, onClick = { controller.dismissConnectionError(); onOpenRules(owner) }) { Text("Открыть правила") } }
                InstrumentAuxKey(colors = onCard, onClick = {
                    val dialog = FileDialog(null as Frame?, "Сохранить журнал", FileDialog.SAVE)
                    dialog.file = "LerNET-журнал-" + java.time.LocalDate.now() + ".txt"
                    dialog.isVisible = true
                    dialog.file?.let { controller.saveJournal(Path.of(dialog.directory, it)) }
                    dialog.dispose()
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

/** Audit H1/H6 (mockup 1): one «Связь» card — internet through the VPN, server, speed, total, and the path as a row. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeLinkPanel(selected: StoredProfile, tunnel: TunnelSnapshot, vpn: VpnStatus,
    probe: ProbeResult?, tunnelLatencyMs: Long?, diagnostics: CoreDiagnostics, controller: DesktopController) {
    var fullConfirm by remember { mutableStateOf(false) }
    val running = tunnel.status == TunnelStatus.RUNNING
    val checking = probe?.checking == true
    // The same rows, words and rules as the phone's LinkCard (shared HomeWords); no tooltip with protocol names.
    Panel(Modifier.fillMaxWidth().testTag("home_link_card"), compact = true) {
        app.lernet.ui.controls.LinkCheckHeader(HomeWords.LINK_TITLE,
            if (checking) HomeWords.CHECKING_BUTTON else app.lernet.engine.policy.LinkCheck.GENTLE_LABEL,
            !checking, !checking && !running, { controller.probe(listOf(selected.id)) }, { fullConfirm = true })
        if (fullConfirm) {
            InstrumentDialog(
                onDismissRequest = { fullConfirm = false },
                title = { Text(app.lernet.engine.policy.LinkCheck.FULL_CONFIRM_TITLE) },
                text = { Text(app.lernet.engine.policy.LinkCheck.FULL_CONFIRM_BODY) },
                confirmButton = {
                    InstrumentAuxKey(onClick = {
                        fullConfirm = false
                        controller.probe(listOf(selected.id), app.lernet.engine.policy.LinkCheck.Intensity.FULL)
                    }) { Text(app.lernet.engine.policy.LinkCheck.FULL_CONFIRM) }
                },
                dismissButton = { InstrumentAuxKey(onClick = { fullConfirm = false }) { Text("Отмена") } },
            )
        }
        probe?.budgetWaitMs?.let { wait ->
            Text(app.lernet.engine.policy.BudgetNotice.full(wait, expert = false), color = muted, fontSize = 12.sp)
        }
        val latency = tunnelLatencyMs ?: probe?.takeUnless { checking }?.tunnelLatencyMs
        val reading = HomeWords.tunnelReading(vpn, latency)
        HomeLinkRow(HomeWords.INTERNET, reading.text, good = reading.tone == VpnTone.GOOD, bad = reading.tone == VpnTone.BAD)
        if (reading.tone == VpnTone.GOOD && probe?.tunnelFailed == true) {
            HorizontalDivider(color = desktopColors.outlineVariant)
            HomeLinkRow(HomeWords.LAST_TUNNEL_CHECK, HomeWords.NO_ANSWER, bad = true)
        }
        HorizontalDivider(color = desktopColors.outlineVariant)
        HomeLinkRow(HomeWords.SERVER, when {
            checking -> HomeWords.CHECKING
            probe?.latencyMs != null -> HomeWords.answers(probe.latencyMs)
            probe != null -> HomeWords.NO_ANSWER
            else -> HomeWords.UNCHECKED
        }, good = probe?.latencyMs != null && !checking, bad = probe != null && !checking && probe.latencyMs == null)
        if (running) {
            val rate = rememberTrafficRate(diagnostics.uploadTotal, diagnostics.downloadTotal)
            HorizontalDivider(color = desktopColors.outlineVariant)
            HomeLinkRow(HomeWords.SPEED, HomeWords.pair(app.lernet.engine.text.TrafficUnits.rate(rate.first), app.lernet.engine.text.TrafficUnits.rate(rate.second)))
            // As the phone: the total appears once something has gone through.
            if (diagnostics.uploadTotal > 0 || diagnostics.downloadTotal > 0) {
                HorizontalDivider(color = desktopColors.outlineVariant)
                HomeLinkRow(HomeWords.TOTAL, HomeWords.pair(bytesText(diagnostics.uploadTotal), bytesText(diagnostics.downloadTotal)))
            }
        }
    }
}

@Composable
private fun HomeLinkRow(label: String, value: String, good: Boolean = false, bad: Boolean = false, link: Boolean = false,
    tag: String? = null, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        // As the phone's LinkRow: the label in the text colour, a plain value muted.
        Text(label, color = desktopColors.onSurface, fontSize = 14.sp, modifier = Modifier.width(170.dp))
        Text(value, fontSize = 14.sp, color = when {
            good -> green
            bad -> desktopColors.error
            link -> blue
            else -> muted
        }, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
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

/** Bytes per second from the core's running totals, sampled when they change. */
@Composable
private fun rememberTrafficRate(up: Long, down: Long): Pair<Long, Long> {
    var last by remember { mutableStateOf(Triple(up, down, System.currentTimeMillis())) }
    var rate by remember { mutableStateOf(0L to 0L) }
    LaunchedEffect(up, down) {
        val now = System.currentTimeMillis()
        val dt = (now - last.third).coerceAtLeast(1)
        if (dt >= 500) {
            rate = ((up - last.first).coerceAtLeast(0) * 1000 / dt) to ((down - last.second).coerceAtLeast(0) * 1000 / dt)
            last = Triple(up, down, now)
        }
    }
    return rate
}

/** Words that only name the state; the home already shows the state under the button. */
private val plainStates = setOf("Отключено", "Подключено", "Подключаемся…", "Готово к подключению")

/** One extra line under the state on the home, only when it says something the state itself does not. */
private fun homeDetail(ui: DesktopUiState, tunnel: TunnelSnapshot, holding: Boolean): String? = when {
    holding -> null
    // As on the phone: «Подключаемся…» is enough; «Готовим/Запускаем VPN» only restated it.
    tunnel.status == TunnelStatus.STARTING -> null
    ui.changingConnection || tunnel.status == TunnelStatus.RECONNECTING ->
        ui.message.takeIf { it.isNotBlank() && it !in plainStates } ?: tunnel.message.takeIf { it !in plainStates }
    tunnel.status == TunnelStatus.RUNNING && ui.reachability != TunnelReachability.VERIFIED -> ui.healthMessage
    tunnel.status == TunnelStatus.FAILED -> tunnel.message
    else -> null
}?.let { app.lernet.engine.text.UserText.clean(it, "") }?.takeIf { it.isNotBlank() }

internal fun configCount(n: Int): String = app.lernet.engine.text.ConfigListWords.configCount(n)

private fun routeOwner(profile: StoredProfile): String = profile.groupId?.let { "grp_$it" } ?: profile.id

/** Mockup 10: while LerNET holds the tunnel the person can pick a config from another folder or switch VPN off. */
@Composable
private fun HoldActions(saved: StoredState, selected: StoredProfile, controller: DesktopController) {
    var other by remember { mutableStateOf(false) }
    val candidates = saved.profiles.filter { it.groupId != selected.groupId }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth()) {
            InstrumentKey(onClick = { other = true }, enabled = candidates.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(HomeWords.OTHER_FOLDER, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            }
            InstrumentMenu(other, onDismissRequest = { other = false }) {
                candidates.forEach { profile ->
                    val folder = saved.groups.firstOrNull { it.id == profile.groupId }?.name ?: HomeWords.NO_FOLDER
                    InstrumentMenuItem(text = { Text("${profile.name}  ·  $folder", maxLines = 1) },
                        onClick = { other = false; controller.select(profile.id) })
                }
            }
        }
        InstrumentKey(onClick = controller::disconnect, modifier = Modifier.fillMaxWidth()) {
            Text(HomeWords.TURN_OFF, maxLines = 1, fontSize = 12.sp)
        }
    }
    Text(HomeWords.TURN_OFF_NOTE,
        color = muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun HomeChip(text: String, tone: Color) {
    Text(text, color = tone, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(tone.copy(alpha = .13f)).padding(horizontal = 6.dp, vertical = 2.dp))
}

@Composable
private fun HomeCardHeader(title: String, action: String?, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null) InstrumentAuxKey(onClick = onClick, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(action, fontSize = 12.sp) }
    }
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
            Text("«${rule.title.ifBlank { "Без названия" }}»: условие для Android-приложений в Windows не работает",
                fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (top.size > 5) Text("и ещё ${top.size - 5}", color = muted, fontSize = 12.sp)
        Text("Такие ветки пропускаются на этом компьютере вместе с вложенными правилами; на Android они работают.",
            color = muted, fontSize = 12.sp, lineHeight = 16.sp)
    }
}


@Composable
private fun SegmentedChoice(choices: List<Pair<String, String>>, selected: String, enabled: Boolean = true,
    onSelect: (String) -> Unit) {
    val keys = choices.map { it.first }
    if (selected in keys) InstrumentTabs(keys, selected, { id -> choices.first { it.first == id }.second },
        onSelect, enabled = { enabled }, minKeyHeight = 42.dp)
}

@Composable
private fun ConnectionPower(vpn: VpnStatus, title: String, reducedMotion: Boolean, diameter: Dp, onClick: () -> Unit) {
    ConnectionPowerButton(
        action = when (vpn.action) {
            VpnAction.DISCONNECT -> "Отключить VPN"
            VpnAction.CONNECT -> "Подключить VPN"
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

private fun Modifier.insertionEdge(after: Boolean?): Modifier = if (after == null) this else drawWithContent {
    drawContent()
    val y = if (after) size.height - 2.dp.toPx() else 2.dp.toPx()
    drawLine(LightGuide.accent, Offset(3.dp.toPx(), y), Offset(size.width - 3.dp.toPx(), y), 2.dp.toPx())
    drawCircle(LightGuide.accent, 3.dp.toPx(), Offset(4.dp.toPx(), y))
}

@Composable
private fun GroupActionButton(label: String, onClick: () -> Unit,
    icon: @Composable (Color) -> Unit) {
    TooltipArea(tooltip = { HoverHint(label) }) {
        InstrumentIconKey(onClick, Modifier.size(31.dp).semantics { contentDescription = label }) { icon(LightGuide.ink) }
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
internal fun FolderChevron(expanded: Boolean) {
    Canvas(Modifier.size(12.dp)) {
        val stroke = 1.6.dp.toPx()
        if (expanded) {
            drawLine(muted, Offset(size.width * .25f, size.height * .38f),
                Offset(size.width * .5f, size.height * .62f), stroke, cap = StrokeCap.Round)
            drawLine(muted, Offset(size.width * .5f, size.height * .62f),
                Offset(size.width * .75f, size.height * .38f), stroke, cap = StrokeCap.Round)
        } else {
            drawLine(muted, Offset(size.width * .38f, size.height * .25f),
                Offset(size.width * .62f, size.height * .5f), stroke, cap = StrokeCap.Round)
            drawLine(muted, Offset(size.width * .62f, size.height * .5f),
                Offset(size.width * .38f, size.height * .75f), stroke, cap = StrokeCap.Round)
        }
    }
}

@Composable
internal fun FolderGlyph() = LibraryMediaGlyph(folder = true)

@Composable
internal fun ProfileGlyph() = LibraryMediaGlyph(folder = false)

@Composable
private fun ProfileRow(profile: StoredProfile, selected: Boolean, enabled: Boolean, probe: ProbeResult?, onProbe: () -> Unit,
    compare: ((String) -> Unit)?,
    canMoveEarlier: Boolean, canMoveLater: Boolean,
    onMove: (Int) -> Unit, onDuplicate: () -> Unit, onRename: (String) -> Unit, groups: List<StoredGroup>, onSetGroup: (String?) -> Unit,
    allowMount: Boolean, dragging: Boolean, insertionAfter: Boolean?, indent: Boolean, dragOffset: Offset,
    onBounds: (Rect) -> Unit,
    onDelete: () -> Unit, compact: Boolean = false, assignedCountry: String? = null, onEdit: () -> Unit = {}, onRules: () -> Unit = {}, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf(false) }
    var pendingDelete by remember(profile.id) { mutableStateOf(false) }
    if (pendingDelete) app.lernet.ui.controls.RemoveLibraryItem("Удалить конфиг?", profile.name,
        "Конфиг будет удалён из библиотеки.", { pendingDelete = false }, { pendingDelete = false; onDelete() })
    val focus = remember { FocusRequester() }
    val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
    val rowModifier = Modifier.fillMaxWidth().padding(start = if (indent) 28.dp else 0.dp).testTag("library_profile_" + profile.id)
        .onGloballyPositioned { onBounds(it.boundsInWindow()) }
    LibraryRow(
        modifier = rowModifier.insertionEdge(insertionAfter)
            .graphicsLayer { translationY = if (dragging) dragOffset.y else 0f; shadowElevation = if (dragging) 20f else 0f }
            .focusRequester(focus).focusable()
            .onPreviewKeyEvent { event ->
                if (owned) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                    pendingDelete = true; true
                } else false
            }
            .clickable(enabled = enabled && !dragging) { focus.requestFocus(); onClick() },
        selected = selected, lifted = dragging,
    ) {
        Column(Modifier.padding(start = 12.dp, end = 8.dp, top = if (compact) 6.dp else 10.dp, bottom = if (compact) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProfileGlyph()
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(profile.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                    LibraryProfileDetails(profile.name, assignedCountry, profile.selectedOutbound?.singBoxJson) {
                        if (!compact) return@LibraryProfileDetails
                        // One short line under the name, word for word as the phone's drawer (shared ConfigCheckWords).
                        if (probe == null) profile.selectedOutbound?.type?.takeIf { it.isNotBlank() }?.let {
                            Text(it.uppercase(), style = MaterialTheme.typography.labelSmall,
                                color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        configCheckLine(probe)?.let { line ->
                            CompactLabel(
                                line.text, line.compactText,
                                color = when (line.tone) {
                                    app.lernet.engine.text.ConfigCheckWords.Tone.OK -> green
                                    app.lernet.engine.text.ConfigCheckWords.Tone.BAD -> desktopColors.error
                                    app.lernet.engine.text.ConfigCheckWords.Tone.NEUTRAL -> muted
                                },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = if (probe?.budgetWaitMs != null) 2 else 1,
                            )
                        }
                    }
                }
                Box {
                    InstrumentIconKey(onClick = { menu = true }, modifier = Modifier.size(32.dp).testTag("library_manage_" + profile.id).semantics { contentDescription = "Действия с конфигом " + profile.name }) {
                        KeyIcon(KeyGlyph.MoreVertical)
                    }
                    if (menu) CassetteBench(profile.name, profile.selectedOutbound?.type?.uppercase() ?: "Конфиг",
                        groups.firstOrNull { it.id == profile.groupId }?.name ?: if (owned) "Подписка" else "Без папки",
                        configCheckLine(probe)?.text ?: "Нет измерения", probe?.checking == true,
                        close = { menu = false }, probe = onProbe, copy = { menu = false; onDuplicate() },
                        compare = compare?.let { open -> { menu = false; open(profile.id) } },
                        edit = if (owned) null else ({ menu = false; onEdit() }),
                        rules = if (owned) null else ({ menu = false; onRules() }),
                        rename = onRename.takeUnless { owned },
                        move = if (owned) null else ({ menu = false; folderMenu = true }),
                        remove = if (owned) null else ({ menu = false; pendingDelete = true }),
                        select = if (allowMount && !selected) ({ menu = false; onClick() }) else null,
                        earlier = if (owned || !canMoveEarlier) null else ({ menu = false; onMove(-1) }),
                        later = if (owned || !canMoveLater) null else ({ menu = false; onMove(1) }),
                        measurementDetail = probe?.let { result ->
                            val line = configCheckLine(result)
                            if (line?.tone != app.lernet.engine.text.ConfigCheckWords.Tone.BAD) null
                            else (if (result.tunnelFailed && result.latencyMs != null) result.tunnelMessage else result.message)
                                .lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() && !it.equals(line.text, ignoreCase = true) }
                        })
                    if (folderMenu) app.lernet.ui.controls.MoveProfileDialog(profile.name, profile.groupId,
                        groups.map { it.id to it.name }, { folderMenu = false }, { destination ->
                            folderMenu = false
                            onSetGroup(destination)
                        })
                }
            }
            if (!compact) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProbeMiniMetric("До сервера",
                    when {
                        probe?.latencyMs != null -> "Отвечает"
                        probe?.checking == true -> "Проверяем…"
                        probe != null -> "Нет ответа"
                        else -> "Не проверено"
                    }, probe?.latencyMs?.let { "$it мс" } ?: "—", probe?.latencyMs != null, Modifier.weight(1f))
                ProbeMiniMetric("Через VPN", when {
                    probe?.tunnelLatencyMs != null -> "Работает"
                    probe?.checking == true -> "Проверяем…"
                    // «Проверим при переключении» is not a failure: LinkCheck measures another config's full path on switching.
                    probe?.tunnelFailed == true -> "Не работает"
                    else -> "Не проверено"
                }, probe?.tunnelLatencyMs?.let { "$it мс" } ?: "—",
                    probe?.tunnelLatencyMs != null, Modifier.weight(1f))
                TooltipArea(tooltip = { HoverHint("Проверить связь") }) {
                    InstrumentAuxKey(onClick = onProbe, enabled = probe?.checking != true,
                        modifier = Modifier.size(28.dp).semantics { contentDescription = "Проверить связь" },
                        contentPadding = PaddingValues(0.dp)) { PingGlyph(blue) }
                }
            }
            val wait = probe?.budgetWaitMs
            if (!compact && wait != null) {
                Text(app.lernet.engine.policy.BudgetNotice.short(wait), color = muted, fontSize = 12.sp)
            }
        }
    }
}

internal fun DesktopUiState.inspectorEndpoint(runningMember: String?): EndpointObservation? {
    val member = runningMember ?: saved.selectedProfileId ?: return null
    val probe = probes[member] ?: return null
    if (probe.latencyIsEndToEnd || probe.directCheckUnavailable) return null
    return when {
        probe.checking || probe.budgetWaitMs != null -> EndpointObservation.Checking
        probe.latencyMs != null -> EndpointObservation.Answer(probe.latencyMs)
        probe.message.isNotBlank() -> EndpointObservation.NoAnswer(probe.message.lineSequence().first().trim())
        else -> null
    }
}

internal fun configCheckLine(probe: ProbeResult?): app.lernet.engine.text.ConfigCheckWords.Line? = probe?.let {
    if (it.directCheckUnavailable && !it.checking) return@let app.lernet.engine.text.ConfigCheckWords.Line(
        it.message, app.lernet.engine.text.ConfigCheckWords.Tone.NEUTRAL, "Без замера")
    app.lernet.engine.text.ConfigCheckWords.line(
        checking = it.checking, budgetWaitMs = it.budgetWaitMs, serverOk = it.latencyMs != null, serverMs = it.latencyMs,
        serverChecked = !it.checking, tunnelMs = it.tunnelLatencyMs, tunnelFailed = it.tunnelFailed,
    )
}

@Composable
private fun ProbeMiniMetric(label: String, status: String, value: String, healthy: Boolean,
    modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = muted, fontSize = 12.sp, maxLines = 1)
        Text(status, color = if (healthy) green else if (status == "Нет ответа" || status == "Не работает")
            desktopColors.error else muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = if (healthy) green else muted,
            fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
/** Audit J7: the same filters as on the phone. */
internal enum class JournalKind(val label: String) {
    ALL(JournalWords.ALL), VPN(JournalWords.VPN), DIRECT(JournalWords.DIRECT), SILENT(JournalWords.SILENT)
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
    return byKind && (q.isEmpty() || listOf(appLabel, row.host, row.destination, row.rule, row.process).any { it.contains(q, ignoreCase = true) })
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
    onCheckSite: ((app.lernet.engine.site.SiteObservation) -> Unit)? = null,
    deck: app.lernet.ui.controls.JournalTape = remember { app.lernet.ui.controls.JournalTape() },
) {
    var display by rememberSaveable { mutableStateOf("requests") }
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(JournalKind.ALL) }
    var selectedId by rememberSaveable { mutableStateOf(initialSelectedId) }
    var captured by remember { mutableStateOf<LiveConnection?>(null) }
    fun closeDetails() { selectedId = null; captured = null }
    val summary = app.lernet.ui.controls.rememberTrafficSummary<LiveConnection> { captured = it; selectedId = it.id }
    val journalModeFocus = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val position = deck.position
    if (position != null) {
        app.lernet.ui.controls.ConnectionTapePanel(position, deck::close, onCheckSite)
        return
    }
    val rows = remember(history, diagnostics.connections) {
        (diagnostics.connections + history).distinctBy { it.id }.sortedByDescending { it.lastSeenAt.takeIf { t -> t > 0 } ?: Long.MAX_VALUE }
    }
    // Pack content under the nav buttons: fill the page, list takes the rest (no fillMaxSize gap at the top).
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
            val modes: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (display == "log") JournalWords.TECHNICAL else "Запросы", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    InstrumentAuxKey({ display = if (display == "log") "requests" else "log" },
                        Modifier.focusRequester(journalModeFocus).testTag(if (display == "log") "journal_requests" else "journal_log")) {
                        Text(if (display == "log") "К запросам" else JournalWords.TECHNICAL)
                    }
                }
            }
            val actions = listOf(
                InstrumentAction("Скопировать журнал", {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard
                        .setContents(java.awt.datatransfer.StringSelection(controller.journalForClipboard()), null)
                    controller.showMessage("Последние строки журнала скопированы")
                }, true, "technical_copy"),
                InstrumentAction("Сохранить журнал", {
                    val dialog = FileDialog(null as Frame?, "Сохранить журнал", FileDialog.SAVE)
                    dialog.file = "LerNET-журнал-" + java.time.LocalDate.now() + ".txt"
                    dialog.isVisible = true
                    dialog.file?.let { controller.saveJournal(Path.of(dialog.directory, it)) }
                    dialog.dispose()
                }, true, "technical_save"),
            )
            if (display == "log" && maxWidth >= 740.dp * scale) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
            TechnicalJournal(tunnel.logs, Modifier.weight(1f))
            return@Column
        }
        if (rows.isNotEmpty() || query.isNotEmpty() || kind != JournalKind.ALL) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InstrumentSearch(query, { query = it }, JournalWords.SEARCH, Modifier.fillMaxWidth().testTag("journal_search"))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            JournalKind.entries.forEach { option ->
                InstrumentChoice(kind == option, onClick = { kind = option }, label = { Text(option.label) },
                    modifier = Modifier.testTag("journal_filter_${option.name.lowercase()}"))
            }
            }
        }
        Spacer(Modifier.height(8.dp))
        val labels = remember(rows) { rows.associate { it.id to WindowsProcessIdentity.resolve(it.process) } }
        val visible = rows.filter { journalMatches(it, labels[it.id]?.label.orEmpty(), query, kind) }
        val tape = remember(visible) {
            val names = controller.siteExitNames()
            app.lernet.engine.site.ConnectionTape.capture(visible.mapNotNull { row ->
                row.siteObservation()?.let { names?.apply(it) ?: it }
            })
        }
        if (tape != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                app.lernet.ui.controls.TapeKey(tape, { closeDetails(); deck.open(tape) }, Modifier.weight(1f))
                app.lernet.ui.controls.TrafficSummaryKey(summary, visible, { row ->
                    row.siteObservation()?.let { app.lernet.engine.site.TrafficEntry.from(it, labels[row.id]?.label.orEmpty()) }
                })
            }
            Spacer(Modifier.height(6.dp))
        }
        val inspector = LocalDesktopInspector.current
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val selected = captured ?: rows.firstOrNull { it.id == selectedId }
            val site = selected?.siteObservation()
            val openSite = if (site != null && onCheckSite != null) ({ onCheckSite(site) }) else null
            if (selected != null && inspector != null) BindDesktopInspector(::closeDetails, journalModeFocus) { area, dismissal ->
                JournalDetails(selected, area, dismissal.selection, openSite)
            } else if (selected != null && maxWidth < 680.dp) {
                JournalDetails(selected, Modifier.fillMaxWidth(), ::closeDetails, openSite)
                return@BoxWithConstraints
            }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("journal_list"), state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (visible.isEmpty()) item {
                    Text(when {
                        rows.isEmpty() && tunnel.status != TunnelStatus.RUNNING -> JournalWords.NEED_VPN
                        rows.isEmpty() -> JournalWords.EMPTY
                        else -> JournalWords.NOTHING_FOUND
                    }, color = muted, modifier = Modifier.padding(12.dp))
                    if (query.isNotEmpty() || kind != JournalKind.ALL) InstrumentAuxKey({
                        query = ""
                        kind = JournalKind.ALL
                    }, Modifier.testTag("journal_restore_all")) { Text("Показать все") }
                    else if (rows.isEmpty()) {
                        val demo = remember { app.lernet.engine.site.ConnectionTape.demonstration() }
                        app.lernet.ui.controls.TapeKey(demo, { deck.open(demo) })
                    }
                }
                items(visible, key = { it.id }) { row ->
                    val process = labels[row.id] ?: WindowsProcessIdentity.resolve(row.process)
                    val chosen = row.id == selectedId
                    Surface(color = if (chosen) desktopColors.secondaryContainer else panel, shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().inspectorOrigin().clickable {
                            captured = null
                            selectedId = if (chosen) null else row.id
                            if (!chosen) inspector?.open?.invoke()
                        }) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            process.icon?.let { icon ->
                                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(28.dp))
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(process.label.ifBlank { JournalWords.SYSTEM }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(row.host.ifBlank { row.destination },
                                    if (journalSilent(row)) JournalWords.NO_REPLY else row.rule.takeIf { it.isNotBlank() }?.let(JournalWords::ruleLabeled))
                                    .joinToString(" · "), color = muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            JournalBadge(journalRoute(row))
                        }
                    }
                }
            }
                if (inspector == null && selected != null) JournalDetails(selected, Modifier.width(320.dp), ::closeDetails, openSite)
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
    Text(label, color = tone, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(tone.copy(alpha = .14f)).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Audit J8: details in a side panel, the same words as the phone's bottom sheet. */
@Composable
private fun JournalDetails(row: LiveConnection, modifier: Modifier, onClose: (() -> Unit)?, onCheckSite: (() -> Unit)?) {
    val process = remember(row.process) { WindowsProcessIdentity.resolve(row.process) }
    Panel(modifier.fillMaxHeight().testTag("journal_details")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(process.label.ifBlank { JournalWords.SYSTEM }, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (onClose != null) InstrumentAuxKey(onClick = onClose) { Text("Закрыть") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            JournalDetail(JournalWords.WHERE, row.destination)
            if (row.host.isNotBlank()) JournalDetail(JournalWords.SITE, row.host)
            if (onCheckSite != null) app.lernet.ui.controls.SiteCheckKey(onCheckSite, Modifier.fillMaxWidth())
            JournalDetail(JournalWords.HOW, when (journalRoute(row)) {
                JournalRoute.VPN -> JournalWords.VIA_VPN
                JournalRoute.DIRECT -> JournalWords.VIA_DIRECT
                JournalRoute.BLOCK -> JournalWords.BADGE_BLOCK
                JournalRoute.UNKNOWN -> JournalWords.UNKNOWN_ROUTE
            })
            JournalDetail(JournalWords.RULE, row.rule.takeIf { it.isNotBlank() }?.let(JournalWords::kernel) ?: JournalWords.RULE_UNKNOWN)
            JournalDetail(JournalWords.STATE, when {
                row.active -> JournalWords.STATE_OPEN
                journalSilent(row) -> JournalWords.STATE_SILENT
                else -> JournalWords.STATE_DONE
            })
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
    val reached = trace.message.startsWith("Маршрут до сервера найден") || trace.hops.any { it.ip == server }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Сервер назначения", color = LightGuide.ink, fontWeight = FontWeight.SemiBold)
                Text(server.ifBlank { "Адрес появится после выбора конфига" }, color = muted, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (trace.running && onCancel != null) {
                InstrumentAuxKey(onCancel, Modifier.testTag("trace_cancel")) { Text("Остановить") }
            } else {
                InstrumentAuxKey(onClick = onTrace, enabled = server.isNotBlank() && !trace.running) {
                    Text(if (trace.running) "Проверяем…" else "Проверить путь")
                }
            }
        }
        TraceMap(trace, server)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (trace.running) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp)
            else Box(Modifier.size(6.dp).background(if (reached) green else desktopColors.outline, CircleShape))
            Text(trace.message.ifBlank { "Покажет узлы между устройством и VPN-сервером." }, color = muted, fontSize = 12.sp,
                modifier = Modifier.weight(1f))
        }
        if (trace.hops.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                InstrumentAuxKey(onClick = { expanded = !expanded }, modifier = Modifier.testTag("trace_details")) {
                    Text(if (expanded) "Свернуть узлы" else "Все узлы")
                }
            }
            if (expanded) TraceDetails(trace.hops)
        }
    }
}

@Composable
private fun TraceMap(trace: TraceSnapshot, target: String) {
    val stops = remember(trace.hops) { trace.hops.map { RouteMapHop(it.number, it.ip, it.country, it.rttMs) } }
    RouteWorldMap(stops, target = target, probing = trace.running)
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
                Text("${hop.number}. " + facts.joinToString(" · ").ifBlank { "Нет ответа на ICMP" },
                    color = if (hop.ip == null) muted else desktopColors.onSurface, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CountryFlagIcon(code: String) {
    val path = remember(code) {
        val normalized = code.lowercase()
        if (normalized.length == 2 && normalized.all(Char::isLetter) &&
            Thread.currentThread().contextClassLoader.getResource("flags/4x3/$normalized.png") != null) {
            "flags/4x3/$normalized.png"
        } else null
    }
    if (path != null) {
        Image(painter = painterResource(path), contentDescription = "Флаг ${code.uppercase()}",
            modifier = Modifier.size(width = 23.dp, height = 17.dp).clip(RoundedCornerShape(2.dp)), contentScale = ContentScale.Crop)
    }
}

/** The same units as the phone (shared TrafficUnits). */
private fun bytesText(value: Long): String = app.lernet.engine.text.TrafficUnits.bytes(value)

/** S5: a field applies itself once it is valid and the person stopped typing; no separate «Сохранить». */
@Composable
private fun AutoApply(value: String, valid: Boolean, changed: Boolean, apply: () -> Unit) {
    var sent by remember { mutableStateOf<String?>(null) }
    val flush by androidx.compose.runtime.rememberUpdatedState {
        if (valid && changed && sent != value) {
            sent = value
            apply()
        }
    }
    LaunchedEffect(value, valid, changed) {
        if (!changed) sent = null
        delay(700)
        flush()
    }
    DisposableEffect(Unit) { onDispose { flush() } }
}

private fun StoredState.settingEffects(localProxy: LocalProxyAccess?) = app.lernet.ui.controls.SettingEffects(
    mode == "PROXY", localProxy?.address, proxyUsername.isNotBlank(), defaultDnsPolicy, tunMtu, bypassApps.size,
    journalMaxMb, logLevel, edgeAlert, interfaceScale, reduceMotion, APP_VERSION,
    guard = crashGuard, strict = strictRoute, boot = autostart,
    probeHost = runCatching { java.net.URI(healthUrl).host }.getOrNull(),
    profileOverrides = profiles.count { it.modeOverride != null },
)

@Composable
internal fun Settings(saved: StoredState, controller: DesktopController, onRequestElevation: () -> Unit,
    localProxy: LocalProxyAccess? = null, locked: Boolean = false, onOpenNetwork: (() -> Unit)? = null,
    onOpenApps: (() -> Unit)? = null, onContext: (SettingPanel?) -> Unit = {}) {
    var page by rememberSaveable { mutableStateOf<SettingPanel?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val directoryScroll = rememberScrollState()
    val current = page
    val open: (SettingPanel) -> Unit = { panel ->
        if (panel == SettingPanel.APPS && onOpenApps != null) onOpenApps() else page = panel
    }
    LaunchedEffect(current) { onContext(current) }
    if (current == SettingPanel.APPS) {
        ProgramsThroughVpn(saved, controller) { page = null }
        return
    }
    androidx.compose.runtime.key(current) {
    Column(Modifier.fillMaxWidth().verticalScroll(if (current == null) directoryScroll else rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            InstrumentHeading("Настройки")
            SettingsDirectory({ panel -> when (panel) {
                SettingPanel.RUNTIME -> if (saved.mode == "PROXY") "Прокси" else "VPN"
                SettingPanel.DEFAULTS -> saved.directDnsServer
                SettingPanel.APPS -> if (saved.bypassApps.isEmpty()) SettingsWords.APPS_ALL else SettingsWords.appsSome(saved.bypassApps.size)
                SettingPanel.LOGGING -> saved.journalMaxMb.toString() + " МБ"
                SettingPanel.PROXY -> if (saved.proxyUsername.isBlank()) "Случайный" else "Свой вход"
                SettingPanel.PROTECTION -> listOf(saved.crashGuard, saved.strictRoute).count { it }.toString() + " из 2"
                SettingPanel.RECOVERY -> if (app.lernet.engine.policy.PolicyConfigAssembler.validProbeUrl(saved.healthUrl)) "HTTPS" else "Адрес?"
                SettingPanel.INTEGRATION -> if (saved.autostart) "Автостарт" else "Вручную"
                SettingPanel.APPEARANCE -> "${saved.interfaceScale} %"
                SettingPanel.UPDATES -> APP_VERSION
            } }, open,
                app.lernet.ui.controls.SettingsPlatform.WINDOWS, search, { search = it })
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InstrumentAuxKey({ page = null }, Modifier.testTag("settings_back")) { Text("‹ Настройки") }
                InstrumentHeading(current.title)
            }
            when (current) {
                SettingPanel.RUNTIME -> Panel(Modifier.testTag("settings_run_mode")) { SettingsRunMode(saved, controller, onRequestElevation, localProxy, locked) }
                SettingPanel.PROXY -> Panel {
                    if (localProxy != null) LocalProxyCard(localProxy)
                    ProxyPasswordSettings(saved, controller)
                }
                SettingPanel.PROTECTION -> Panel {
            Text(SecurityTexts.PANEL_BODY, color = muted, fontSize = 12.sp)
            SecurityToggle(SecurityTexts.CRASH_GUARD, SecurityTexts.CRASH_GUARD_HINT, saved.crashGuard, controller::setCrashGuard)
            SecurityToggle(SecurityTexts.STRICT_ROUTE, SecurityTexts.STRICT_ROUTE_HINT, saved.strictRoute, controller::setStrictRoute)
            Text(SecurityTexts.APPLIES_ON_RECONNECT, color = muted, fontSize = 12.sp)
                }
                SettingPanel.DEFAULTS -> EngineDefaultsPanel(saved.engineDefaults(), DnsPolicy.fromStorage(saved.defaultDnsPolicy),
                    onDnsPolicy = controller::setDefaultDnsPolicy, onDnsServer = controller::setDirectDnsServer, onMtu = controller::setTunMtu,
                    onSingleChannel = controller::setXmuxSingleChannel, onFragmentTls = controller::setTlsRecordFragment,
                    onKeyShare = controller::setRealityKeyShare)
                SettingPanel.RECOVERY -> {
                    EngineSettingsPage(current, saved, controller)
                    if (onOpenNetwork != null) Panel { SettingsLink(SettingsWords.NETWORK, "", tag = "settings_network", onClick = onOpenNetwork) }
                }
                SettingPanel.LOGGING -> {
                    EngineSettingsPage(current, saved, controller)
                    Panel {
            SettingsLink("Сохранить журнал для разработчика", "Ключи и пароли из него убраны", onClick = {
                val dialog = FileDialog(null as Frame?, "Сохранить журнал", FileDialog.SAVE)
                dialog.file = "LerNET-журнал-" + java.time.LocalDate.now() + ".txt"
                dialog.isVisible = true
                dialog.file?.let { controller.saveJournal(Path.of(dialog.directory, it)) }
                dialog.dispose()
            })
                    }
                }
                SettingPanel.INTEGRATION -> Panel {
            SettingsSwitch(SettingsWords.BOOT, SettingsWords.BOOT_HINT, saved.autostart, controller::setAutostart)
            SettingsSwitch("Поверх экрана: beta", "При потере связи у края экрана появится знак для быстрой проверки и смены конфига.",
                saved.edgeAlert, controller::setEdgeAlert)
                }
                SettingPanel.APPEARANCE -> AppearanceControls(saved.interfaceScale, saved.reduceMotion,
                    controller::setInterfaceScale, controller::setReduceMotion)
                SettingPanel.UPDATES -> Panel {
                    DesktopUpdateCard()
                    HorizontalDivider(color = desktopColors.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(SettingsWords.VERSION + " " + APP_VERSION)
                    Text(SettingsWords.CORE + " sing-box-lx " + WindowsBoxProcess.PINNED_CORE_VERSION, color = muted, fontSize = 12.sp)
                }
                // S8: an explicit copy button instead of a hidden gesture.
                InstrumentAuxKey(onClick = { copyToClipboard("LerNET $APP_VERSION · sing-box-lx ${WindowsBoxProcess.PINNED_CORE_VERSION}") }) {
                    Text(SettingsWords.COPY)
                }
            }
                }
                SettingPanel.APPS -> Unit
            }
            app.lernet.ui.controls.ApplicationStrip(current, saved.settingEffects(localProxy), open)
        }
    }
    }
}

@Composable
private fun SettingsGroupTitle(title: String) {
    Text(title, color = blue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun SettingsLink(title: String, subtitle: String, value: String = "", tag: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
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
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (hint.isNotBlank()) Text(hint, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
        InstrumentSwitch(checked, onCheckedChange = onChange)
    }
}

internal object WindowsRunningPrograms {
    fun executableNames(): List<String> = runCatching {
        ProcessHandle.allProcesses().use { processes ->
            processes.iterator().asSequence().mapNotNull { process ->
                process.info().command().orElse(null)?.let { Path.of(it).fileName?.toString() }
            }.filter { it.endsWith(".exe", ignoreCase = true) }.toList()
        }
    }.getOrDefault(emptyList())
}

/**
 * Audit R3: «Программы через VPN». A checked program goes through the VPN; an unchecked one goes direct
 * (a first route rule `process_name → direct`). The list is the running programs plus the ones already chosen.
 */
@Composable
private fun ProgramsThroughVpn(saved: StoredState, controller: DesktopController, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var added by rememberSaveable { mutableStateOf("") }
    var changed by rememberSaveable { mutableStateOf(false) }
    val running = remember { WindowsRunningPrograms.executableNames() }
    val bypass = saved.bypassApps
    val names = (running + bypass).distinctBy(String::lowercase).sortedBy(String::lowercase)
        .filter { query.isBlank() || it.contains(query.trim(), ignoreCase = true) }
    fun set(next: Collection<String>) {
        changed = true
        controller.setBypassApps(next)
    }
    Column(Modifier.fillMaxWidth().widthIn(max = 860.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            InstrumentAuxKey(onClick = onBack) { Text("← " + SettingsWords.TITLE) }
            Text(SettingsWords.APPS, style = MaterialTheme.typography.titleLarge)
        }
        Text(SettingsWords.APPS_HELP, color = muted, fontSize = 13.sp, lineHeight = 19.sp)
        if (changed) Text(SettingsWords.APPS_RECONNECT, color = desktopColors.tertiary, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            InstrumentSearch(query, { query = it }, SettingsWords.APPS_SEARCH, Modifier.weight(1f))
            InstrumentField(added, { added = it.take(120) }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Файл приложения, например game.exe") })
            InstrumentKey(onClick = { set(bypass + added.trim()); added = "" }, enabled = added.trim().isNotEmpty()) { Text("Пустить мимо VPN") }
        }
        if (bypass.isNotEmpty()) InstrumentAuxKey(onClick = { set(emptyList()) }) { Text(SettingsWords.APPS_ALL_ON) }
        Panel(Modifier.weight(1f, fill = false)) {
            if (names.isEmpty()) Text("Приложений не найдено.", color = muted)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 560.dp)) {
                items(names, key = { it.lowercase() }) { name ->
                    val through = bypass.none { it.equals(name, ignoreCase = true) }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .clickable { set(if (through) bypass + name else bypass.filterNot { it.equals(name, ignoreCase = true) }) }
                        .padding(vertical = 4.dp, horizontal = 4.dp).testTag("program_$name"),
                        verticalAlignment = Alignment.CenterVertically) {
                        InstrumentCheck(through, onCheckedChange = null)
                        Text(name, Modifier.weight(1f).padding(start = 8.dp), fontSize = 14.sp)
                        Text(if (through) "через VPN" else "напрямую", color = if (through) muted else desktopColors.tertiary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/** «Для опытных»: the phone's page with the same cards in the same order; «Адрес проверки» is Windows' own, last. */
@Composable
private fun EngineSettingsPage(page: SettingPanel, saved: StoredState, controller: DesktopController) {
    var healthUrl by remember { mutableStateOf(saved.healthUrl) }
    var journalMb by remember(saved.journalMaxMb) { mutableStateOf(saved.journalMaxMb.toString()) }
    var confirmJournal by remember { mutableStateOf<Int?>(null) }
    val healthValid = app.lernet.engine.policy.PolicyConfigAssembler.validProbeUrl(healthUrl.trim())
    val journalValid = journalMb.toIntOrNull()?.let { it in 1..500 } == true
    AutoApply(healthUrl, healthValid, healthUrl.trim() != saved.healthUrl) { controller.setHealthUrl(healthUrl) }
    Column(Modifier.fillMaxWidth().testTag("settings_experts"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (page == SettingPanel.LOGGING) Panel {
            SettingHeading("", SettingsWords.JOURNAL, SettingsWords.JOURNAL_HELP)
            app.lernet.ui.controls.InstrumentNumberField(SettingsWords.JOURNAL_LIMIT, journalMb, { journalMb = it },
                1..500, unit = SettingsWords.MEGABYTES, initial = saved.journalMaxMb)
            // Reducing the limit can delete earlier records. Keep application explicit.
            InstrumentKey(onClick = { confirmJournal = journalMb.toInt() },
                modifier = Modifier.fillMaxWidth(),
                enabled = journalValid && journalMb.toIntOrNull() != saved.journalMaxMb) { Text(SettingsWords.APPLY) }
            Text(SettingsWords.LOG_LEVEL, fontWeight = FontWeight.SemiBold)
            // Same three levels and words as on Android (audit-fixes); «Предупреждения» by default on both.
            SegmentedChoice(listOf("warn" to SettingsWords.LOG_WARN, "info" to SettingsWords.LOG_INFO, "debug" to SettingsWords.LOG_DEBUG),
                saved.logLevel) {
                controller.setLogLevel(it)
            }
            Text(if (saved.logLevel == "error") "Сейчас записываются только ошибки (настройка из прошлой версии). Выберите уровень, чтобы сменить."
                else SettingsWords.logHelp(saved.logLevel), color = muted, fontSize = 12.sp)
            Text(SettingsWords.LOG_REDACT, color = muted, fontSize = 12.sp)
        }
        if (page == SettingPanel.RECOVERY) Panel {
            SettingHeading("", "Адрес проверки связи",
                "Через него проверяется интернет через выбранный конфиг: после подключения, после смены сети и когда ответов нет.")
            InstrumentField(healthUrl, { healthUrl = it }, modifier = Modifier.fillMaxWidth().testTag("settings_health_url"), label = { Text("Адрес проверки") },
                singleLine = true, isError = !healthValid,
                placeholder = { Text("https://example.org/check") },
                supportingText = { Text(if (healthValid) "Небольшой HTTPS-ресурс, доступный через VPN"
                    else "Нужен адрес https:// с именем сервера, без логина, пароля и #. Порт от 1 до 65535.") })
            if (healthUrl != app.lernet.engine.compile.ConfigAssembler.ANDROID_PROBE_URL) {
                InstrumentAuxKey({ healthUrl = app.lernet.engine.compile.ConfigAssembler.ANDROID_PROBE_URL },
                    Modifier.fillMaxWidth().testTag("settings_health_reset")) { Text("Вернуть адрес по умолчанию") }
            }
        }
    }
    confirmJournal?.let { mb ->
        InstrumentDialog(onDismissRequest = { confirmJournal = null },
            title = { Text(SettingsWords.JOURNAL_CONFIRM_TITLE) },
            text = { Text(SettingsWords.journalConfirm(mb)) },
            confirmButton = { InstrumentAuxKey(onClick = { controller.setJournalMaxMb(mb); confirmJournal = null }) { Text(SettingsWords.APPLY) } },
            dismissButton = { InstrumentAuxKey(onClick = { confirmJournal = null }) { Text("Отмена") } })
    }
}

/** v2: the VPN/proxy choice moved off the home screen; full VPN stays the default. Words as on the phone. */
@Composable
internal fun SettingsRunMode(saved: StoredState, controller: DesktopController, onRequestElevation: () -> Unit,
    localProxy: LocalProxyAccess?, locked: Boolean) {
    val selected = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(SettingsWords.MODE, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(120.dp))
        Box(Modifier.weight(1f)) {
            SegmentedChoice(
                listOf(RunMode.FULL_VPN.name to SettingsWords.MODE_VPN, RunMode.PROXY.name to SettingsWords.MODE_PROXY),
                saved.mode, enabled = !locked,
            ) { value ->
                if (value == RunMode.FULL_VPN.name && !WindowsElevation.isElevated) {
                    if (controller.prepareVpnElevation(null)) onRequestElevation()
                } else controller.switchMode(null, RunMode.valueOf(value))
            }
        }
    }
    Text(SettingsWords.MODE_NOTE + " " + SettingsWords.MODE_NEXT, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
    // Windows' own fact: a full VPN needs administrator rights.
    if (saved.mode == RunMode.FULL_VPN.name && !WindowsElevation.isElevated) Text(
        "Для полного VPN нужны права администратора: Windows спросит их при выборе VPN или при запуске. Если доступ не дан, LerNET работает как прокси.",
        color = muted, fontSize = 12.sp, lineHeight = 18.sp)
    if (locked) Text("Дождитесь завершения переключения.", color = blue, fontSize = 12.sp)
    if (selected?.modeOverride != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("У конфига «${selected.name}» свой режим: " +
                (if (controller.effectiveMode(selected) == RunMode.PROXY) "прокси" else "полный VPN"),
                color = muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            InstrumentAuxKey(onClick = { controller.clearModeOverride(selected.id) }, enabled = !locked) { Text("Как для всех") }
        }
    }
    if (controller.effectiveMode(selected) == RunMode.PROXY) {
        if (localProxy != null) LocalProxyCard(localProxy)
        else Text(SettingsWords.PROXY_NOT_RUNNING, color = muted, fontSize = 12.sp)
    }
}

@Composable
private fun LocalProxyCard(access: LocalProxyAccess) {
    app.lernet.ui.controls.RunningProxyPanel(access) { copyToClipboard(it) }
}

@Composable
private fun ProxyPasswordSettings(saved: StoredState, controller: DesktopController) {
    app.lernet.ui.controls.ProxyCredentialsEditor(saved.proxyUsername, saved.proxyPassword) { user, password ->
        controller.setProxyCredentials(user, password)
    }
}
@Composable
private fun SecurityToggle(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        InstrumentCheck(checked = checked, onCheckedChange = onChange)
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
private fun SettingAdvice(title: String, text: String) {
    Surface(color = Color(0xFF19283A), shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(text, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}
@Composable
internal fun ImportDialog(
    groupName: String?,
    onDismiss: () -> Unit,
    initial: String = "",
    onImport: (String, String?, app.lernet.config.parse.GuessedMode?) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    var displayName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var forced by remember { mutableStateOf<app.lernet.config.parse.GuessedMode?>(null) }
    val inspection = app.lernet.ui.controls.inspectImport(value)
    val chips = listOf(
        null to "Авто",
        app.lernet.config.parse.GuessedMode.VLESS to ImportWords.CHIP_VLESS,
        app.lernet.config.parse.GuessedMode.JSON_PASTE to ImportWords.CHIP_JSON,
        app.lernet.config.parse.GuessedMode.JSON_URL to ImportWords.CHIP_URL,
        app.lernet.config.parse.GuessedMode.SUBSCRIPTION to ImportWords.CHIP_SUB,
    )
    InstrumentDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (groupName == null) ImportWords.TITLE else ImportWords.intoFolder(groupName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ImportWords.HINT, color = muted)
                InstrumentField(
                    displayName, { displayName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(ImportWords.NAME) }, placeholder = { Text(ImportWords.NAME_HINT) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    InstrumentAuxKey(modifier = Modifier.weight(1f), onClick = {
                        value = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }
                            .getOrElse { error = "Не удалось прочитать буфер обмена"; value }
                    }) { Text(ImportWords.PASTE) }
                    InstrumentAuxKey(modifier = Modifier.weight(1f), onClick = {
                        chooseConfigText()?.onSuccess { value = it; error = "" }
                            ?.onFailure { error = app.lernet.engine.text.UserText.of(it, "Не удалось прочитать файл") }
                    }) { Text(ImportWords.FROM_FILE) }
                    InstrumentAuxKey(modifier = Modifier.weight(1f), onClick = {
                        val picker = FileDialog(null as Frame?, ImportWords.FROM_QR, FileDialog.LOAD)
                        picker.isVisible = true
                        picker.file?.let { name ->
                            val file = Path.of(picker.directory, name)
                            val decoded = DesktopQr.decodeFile(file)
                            when {
                                decoded == null && !Files.exists(file) -> error = ImportWords.QR_FAIL
                                decoded == null -> error = ImportWords.QR_NONE
                                else -> { value = decoded; error = "" }
                            }
                        }
                        picker.dispose()
                    }) { Text(ImportWords.FROM_QR) }
                }
                InstrumentTabs(chips.map { it.first }, forced,
                    { selected -> chips.first { it.first == selected }.second }, { forced = it })
                InstrumentField(value, { value = it; error = "" }, modifier = Modifier.fillMaxWidth().testTag("import_input"),
                    minLines = 3, maxLines = 7,
                    placeholder = { Text(ImportWords.INPUT_EXAMPLE) })
                app.lernet.ui.controls.ImportReadout(inspection, value, true) { value = it }
                if (error.isNotBlank()) Text(error, color = desktopColors.error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            InstrumentAuxKey(
                onClick = { onImport(value.trim(), displayName.trim().ifBlank { null }, forced) },
                enabled = value.isNotBlank() && !(inspection?.archive == true && inspection.warning),
            ) { Text(when {
                inspection?.archive == true -> "Восстановить архив"
                inspection?.remote == true -> "Загрузить и сохранить"
                else -> ImportWords.ACTION
            }) }
        },
        dismissButton = { InstrumentAuxKey(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    NameplateDialog(title, initial, "Сохранить", onDismiss, onSave)
}

@Composable
private fun Panel(modifier: Modifier = Modifier, compact: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    InstrumentCard(modifier.fillMaxWidth(), border = BorderStroke(1.dp, desktopColors.outlineVariant.copy(alpha = .75f)),
        colors = CardDefaults.cardColors(containerColor = panel)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 16.dp else 20.dp, vertical = if (compact) 6.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 12.dp), content = content)
    }
}

internal fun vpnColor(tone: VpnTone): Color = when (tone) {
    VpnTone.OFF -> muted
    VpnTone.PROGRESS -> blue
    VpnTone.WARNING -> hold
    VpnTone.GOOD -> green
    VpnTone.BAD -> desktopColors.error
}


private fun copyToClipboard(value: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value), null)
}

private fun chooseConfigText(): Result<String>? {
    val picker = FileDialog(null as Frame?, "Выбрать конфигурацию", FileDialog.LOAD)
    return try {
        picker.isVisible = true
        picker.file?.let { name ->
            runCatching {
                val file = Path.of(picker.directory, name)
                check(Files.size(file) <= 20_000_000) { "Файл больше 20 МБ" }
                Files.readString(file)
            }
        }
    } finally { picker.dispose() }
}

private fun chooseTransferFile(save: Boolean, suggestedName: String = ""): Path? {
    val dialog = FileDialog(null as Frame?, if (save) "Экспорт архива LerNET" else "Импорт архива LerNET",
        if (save) FileDialog.SAVE else FileDialog.LOAD)
    if (save) dialog.file = suggestedName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    dialog.isVisible = true
    val result = dialog.file?.let { Path.of(dialog.directory, it) }
    dialog.dispose()
    return result
}


/** Mockup 10 E: which configs were tried, why, and when the next attempt is. Traffic does not leak meanwhile. */
@Composable
internal fun FailoverReportCard(report: FailoverReport, actions: (@Composable ColumnScope.() -> Unit)? = null) {
    val time = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    Surface(
        color = Color(0xFF1A1F2B), shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFF3A3324)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp).testTag("failover_report"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(report.groupName?.let { "Все конфиги папки «$it» недоступны" } ?: "Все конфиги папки недоступны", fontWeight = FontWeight.SemiBold)
            Text("Что пробовали", color = muted, fontSize = 12.sp)
            report.attempts.forEach { attempt ->
                // Name and time on one line, the reason in full under it: a side card is too narrow for three columns.
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(desktopColors.error, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(attempt.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            java.time.Instant.ofEpochMilli(attempt.atMs).atZone(java.time.ZoneId.systemDefault()).format(time),
                            color = muted, fontSize = 12.sp,
                        )
                    }
                    Text(attempt.reason, Modifier.padding(start = 15.dp), color = muted, fontSize = 12.sp)
                }
            }
            Text(
                (report.nextRetry?.let { "Следующая попытка через $it. " } ?: "Пробуем снова автоматически. ") + "Маршруты VPN остаются на месте — трафик не уходит в обход.",
                color = muted, fontSize = 12.sp,
            )
            // As the phone: «Конфиг из другой папки» and «Выключить VPN» inside the report, under what was tried.
            actions?.let { Spacer(Modifier.height(4.dp)); it() }
        }
    }
}

/** Fluent-style InfoBar: a coloured edge, a title, an optional message and actions on the right. */
@Composable
private fun InfoBar(title: String, message: String?, tone: Color, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit) {
    Surface(color = tone.copy(alpha = .10f), shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, tone.copy(alpha = .35f)),
        modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = if (tone == muted) desktopColors.onSurface else tone)
                message?.takeIf { it.isNotBlank() }?.let {
                    SelectionContainer { Text(it, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                }
            }
            actions()
        }
    }
}
