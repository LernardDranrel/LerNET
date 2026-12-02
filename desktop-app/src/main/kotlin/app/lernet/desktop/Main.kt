@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.lernet.desktop

import app.lernet.ui.controls.CassetteBench
import app.lernet.ui.controls.ConnectionConsole
import app.lernet.ui.controls.DnsIpv4Field
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.InstrumentTabs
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
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSwitch

import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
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
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.application
import app.lernet.engine.RunMode
import app.lernet.engine.compile.EngineDefaults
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
    // Started by «Запускать при входе в систему»: open in the tray and bring back a VPN that was left on.
    val autostart = WindowsAutostart.ARGUMENT in args
    var startupFallbackMessage: String? = null
    if (startupCheck == null && System.getProperty("os.name").startsWith("Windows")) {
        val saved = runCatching { DesktopStore().load() }.getOrDefault(StoredState())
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
    desktopApplication(startupCheck, startupFallbackMessage, autostart)
}

private fun desktopApplication(startupCheck: String?, startupFallbackMessage: String?, autostart: Boolean = false) = application {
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
    val tunnel by controller.tunnel.state.collectAsState()
    val ui by controller.state.collectAsState()
    val expertUi = expert?.state?.collectAsState()?.value
    val modeStates = rememberSaveableStateHolder()
    var expertTab by rememberSaveable { mutableStateOf(false) }
    var homeRequest by remember { mutableIntStateOf(0) }
    var expertHomeRequested by remember { mutableStateOf(false) }
    var expertExitsRequested by remember { mutableStateOf(false) }
    var quick by remember { mutableStateOf<Boolean?>(null) }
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
    val showExits = { quick = null; visible = true; expertTab = true; expertExitsRequested = true }
    val linkTrouble = if (expertOwns) expertUi?.phase == ExpertPhase.FAILED ||
        expertUi?.tunnelHealth == app.lernet.engine.policy.ExpertTunnelHealth.ERROR else ui.vpnStatus(tunnel).needsAttention
    DesktopQuickAccess(ui, tunnel, controller, chrome.tooltip, expertOwns, linkTrouble, quick,
        { quick = false }, { quick = null }, showExits)
    Tray(
        icon = icon,
        tooltip = chrome.tooltip,
        onAction = { visible = true },
        menu = {
            Item("Открыть", onClick = { visible = true })
            Item(chrome.tooltip, onClick = { quick = false })
            Item(if (expertOwns) "Выходы схемы" else "Сменить конфиг", onClick = { if (expertOwns) showExits() else quick = true })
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
                    HorizontalDivider(color = desktopColors.outlineVariant)
                    }
                    Crossfade(expertTab, Modifier.weight(1f).fillMaxWidth(),
                        animationSpec = tween(if (reducedMotion) 0 else 160), label = "workspace") { showExpert ->
                        modeStates.SaveableStateProvider(showExpert) {
                            if (showExpert && expert != null && expertUi != null) {
                                val splash = rememberDesktopExpertSplash()
                                Box(Modifier.fillMaxSize()) {
                                DesktopExpert(expertUi, onTemplateChange = expert::changeTemplate,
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
                            } else DesktopScreen(controller, homeRequest = homeRequest,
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
    DesktopNetworkWindow(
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
    PROFILES("Подключение"), ROUTES("Правила"), DIAGNOSTICS("Журнал"), NETWORK("Сеть"), SETTINGS("Настройки")
}
/** Fixed state for screenshot tests: [page] is a page name (PROFILES, ROUTES, DIAGNOSTICS, SETTINGS). */
internal data class DesktopScreenPreview(
    val tunnel: TunnelSnapshot? = null,
    val ui: ((DesktopUiState) -> DesktopUiState)? = null,
    val page: String? = null,
    val runningProfileId: String? = null,
)
private data class ExportSelection(val groupId: String?, val suggestedName: String)

@Composable
internal fun DesktopScreen(controller: DesktopController, onRequestElevation: () -> Unit, onOpenNetwork: () -> Unit,
    preview: DesktopScreenPreview? = null, homeRequest: Int = 0, onHomeShown: (Boolean) -> Unit = {},
    reducedMotion: Boolean = false, showSidebarBrand: Boolean = true,
    topChrome: @Composable () -> Unit = {}) {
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
    var importOpen by remember { mutableStateOf(false) }
    var importDraft by remember { mutableStateOf("") }
    var importGroupId by remember { mutableStateOf<String?>(null) }
    var newGroupOpen by remember { mutableStateOf(false) }
    var createMenu by remember { mutableStateOf(false) }
    var routeOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportRequest by remember { mutableStateOf<ExportSelection?>(null) }
    var libraryOpen by rememberSaveable { mutableStateOf(false) }
    var inspectorOpen by rememberSaveable { mutableStateOf(false) }
    var dockBounds by remember { mutableStateOf<Rect?>(null) }
    var dockTarget by remember { mutableStateOf(false) }
    val inspectorHost = remember { DesktopInspectorHost { inspectorOpen = true } }
    CompositionLocalProvider(LocalDesktopInspector provides inspectorHost) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // Windows up to about 1100 px get a narrower config column with one-line rows.
    val compact = maxWidth < 1100.dp
    val showInspector = ui.saved.profiles.isNotEmpty()
    val dockInspector = showInspector && maxWidth >= 1120.dp
    val dockLibrary = maxWidth >= 780.dp
    val library: @Composable () -> Unit = {
        DesktopWorkspaceSidebar(onOpenNetwork, width = if (!dockLibrary) 300.dp else if (compact) 216.dp else 252.dp, showBrand = showSidebarBrand) {
            ConfigList(ui.saved, tunnel, ui.busy, ui.probes, controller, compact = true,
                onEditor = { profile -> libraryOpen = false; navigate { editorId = profile.id; tab = Tab.PROFILES } },
                dockBounds = dockBounds, onDockHover = { dockTarget = it },
                onImport = { groupId -> importGroupId = groupId; importOpen = true },
                onGroupRoutes = { groupId -> libraryOpen = false; navigate { routeOwnerId = "grp_$groupId"; tab = Tab.ROUTES } },
                onExportGroup = { group -> exportRequest = ExportSelection(group.id, "LerNET-${group.name.take(30)}.lernet.json") },
                onSelect = { id -> libraryOpen = false; navigate { controller.select(id); tab = Tab.PROFILES } },
                onProfileRoutes = { id -> libraryOpen = false; navigate { routeOwnerId = id; tab = Tab.ROUTES } },
            ) {
                Box {
                    GroupActionButton("Добавить конфиг или папку", onClick = { createMenu = true }) { color ->
                        Text("+", color = color, fontSize = 20.sp, lineHeight = 20.sp)
                    }
                    InstrumentMenu(createMenu, onDismissRequest = { createMenu = false }) {
                        InstrumentMenuItem(text = { Text("Импортировать конфиг") }, onClick = { importGroupId = null; importOpen = true; createMenu = false })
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
        }
    }
    Row(Modifier.fillMaxSize().background(background)) {
        if (dockLibrary) library()
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!dockLibrary) LibraryPanelKey { libraryOpen = true }
                Column(Modifier.weight(1f)) { topChrome() }
                if (showInspector && !dockInspector) InstrumentIconKey({ inspectorOpen = true }) {
                    Text("ⓘ", Modifier.semantics { contentDescription = "Сведения о сеансе" })
                }
                InstrumentIconKey({ navigate { tab = Tab.SETTINGS } }, Modifier.testTag("top_settings")) {
                    Text("⚙", Modifier.semantics { contentDescription = "Настройки" })
                }
            }
            val holding = ui.tried != null && tunnel.status != TunnelStatus.STOPPED
            Box(Modifier.weight(1f).fillMaxWidth()) {
              Column(Modifier.fillMaxSize().padding(22.dp)) {
                Spacer(Modifier.height(4.dp))
                val editing = ui.saved.profiles.firstOrNull { it.id == editorId }
                if (editing != null) androidx.compose.runtime.key(editing.id) {
                    DesktopProfileEditor(editing, ui.saved, controller, { editorId = null; editorDirty = false },
                        embedded = true, onDirty = { editorDirty = it })
                } else when (tab) {
                    Tab.PROFILES -> ProfileHome(ui.saved, tunnel, ui.vpnStatus(tunnel), ui.probes, ui.tunnelLatencyMs, trace, controller,
                        runningProfileId = if (preview == null) controller.runningProfileId() else preview.runningProfileId,
                        dockTarget = dockTarget, onDockBounds = { dockBounds = it },
                        onFirstImport = { raw ->
                            importDraft = raw
                            importGroupId = ui.saved.groups.firstOrNull { it.id == ui.saved.selectedFolderId && it.subscriptionUrl == null }?.id
                                ?: ui.saved.groups.singleOrNull { it.subscriptionUrl == null }?.id
                            importOpen = true
                        },
                        onFirstFolder = { controller.addGroup(it) },
                        onRestore = { chooseTransferFile(false)?.let(controller::importFrom) },
                        detail = homeDetail(ui, tunnel, holding),
                        onImport = { groupId -> importGroupId = groupId; importOpen = true },
                        localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                        tried = ui.tried.takeIf { holding }, diagnostics = diagnostics,
                        onOpenRules = { owner -> routeOwnerId = owner; tab = Tab.ROUTES },
                        onOpenJournal = { tab = Tab.DIAGNOSTICS }, connectionError = ui.connectionError, reducedMotion = reducedMotion)
                    Tab.NETWORK -> DesktopNetworkWorkspace(controller)
                    Tab.ROUTES -> DesktopRoutes(ui.saved, controller, routeOwnerId)
                    Tab.DIAGNOSTICS -> Diagnostics(tunnel, diagnostics, connectionHistory, controller)
                    Tab.SETTINGS -> Settings(ui.saved, controller, onRequestElevation, onOpenNetwork = onOpenNetwork,
                        localProxy = ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING },
                        locked = ui.busy || tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RECONNECTING))
                }
              }
              DesktopNotices(ui, tunnel, holding, tab, controller, Modifier.align(Alignment.BottomCenter))
            }
            InstrumentTabs(Tab.entries.filter { it != Tab.SETTINGS }, tab, { it.label }, { next -> navigate { tab = next } },
                tag = { "top_${it.name.lowercase()}" })
        }
        if (showInspector) {
            val vpn = ui.vpnStatus(tunnel)
            val readings = buildList {
                val member = (if (preview == null) controller.runningProfileId() else preview.runningProfileId) ?: ui.saved.selectedProfileId
                val measured = ui.probes[member]?.takeUnless { it.latencyIsEndToEnd }?.latencyMs
                addAll(app.lernet.ui.controls.pathReadings(ui.waitingForNetwork, measured, ui.reachability, ui.tunnelLatencyMs))
                ui.connectionError?.let { add(InspectorReading("Причина", it.message, LightGuide.problem)) }
            }
            val contextTitle = when (tab) {
                Tab.PROFILES -> "Проверка пути"
                Tab.ROUTES -> "Область правил"
                Tab.DIAGNOSTICS -> "Текущий сеанс"
                Tab.NETWORK -> "Источник наблюдений"
                Tab.SETTINGS -> "Настройки клиента"
            }
            val details = when (tab) {
                Tab.ROUTES -> listOf(InspectorReading("Владелец", ui.saved.profiles.firstOrNull { it.id == routeOwnerId }?.name
                    ?: ui.saved.groups.firstOrNull { "grp_" + it.id == routeOwnerId }?.name ?: "Текущий источник"),
                    InspectorReading("Правил в библиотеке", ui.saved.rules.size.toString()))
                Tab.SETTINGS -> listOf(InspectorReading("Режим по умолчанию", if (ui.saved.mode == "PROXY") "Локальный прокси" else "VPN"),
                    InspectorReading("Версия", APP_VERSION))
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
            DesktopInspector(if (profile == null) contextTitle else "Свойства профиля", profileReadings ?: details, onOpenNetwork,
                inspectorOpen, { inspectorOpen = false }, dockInspector,
                if (tab == Tab.PROFILES && profile == null) ({ navigate { tab = Tab.DIAGNOSTICS } }) else null)
        }
    }
    if (!dockLibrary && libraryOpen) DesktopSideSheet(true, { libraryOpen = false }, library)
    }
    }
    leaveEditor?.let { leave ->
        InstrumentDialog({ leaveEditor = null }, title = { Text("Выйти из редактора?") }, text = { Text("Изменения профиля ещё не сохранены.") },
            confirmButton = { InstrumentCommand({ leaveEditor = null; leave() }) { Text("Выйти") } },
            dismissButton = { InstrumentAuxKey({ leaveEditor = null }) { Text("Продолжить правку") } })
    }
    if (importOpen) ImportDialog(
        groupName = ui.saved.groups.firstOrNull { it.id == importGroupId }?.name,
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
    dockBounds: Rect? = null, onDockHover: (Boolean) -> Unit = {}, onEditor: ((StoredProfile) -> Unit)? = null, addAction: @Composable () -> Unit) {
    // Сознательная смена конфига всегда разрешена (решения 23.10 п.1): спрашиваем, не блокируем.
    val selectProfile = confirmedProfileSelection(saved, tunnel, onSelect)
    val selectFolder = confirmedProfileSelection(saved, tunnel, controller::selectFolder, folder = true)
    var settingsGroup by remember { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val grouped = remember(saved.profiles) { saved.profiles.groupBy { it.groupId } }
    saved.groups.firstOrNull { it.id == settingsGroup }?.let { group ->
        FolderConnectionDialog(group.name, grouped[group.id].orEmpty().map { it.id to it.name },
            group.connection, group.autoSwap, close = { settingsGroup = null }) { swap, policy ->
            if (controller.setFolderConnection(group.id, swap, policy)) settingsGroup = null
        }
    }
    var editProfile by remember { mutableStateOf<StoredProfile?>(null) }
    val openEditor: (StoredProfile) -> Unit = onEditor ?: { editProfile = it }
    var renameGroup by remember { mutableStateOf<StoredGroup?>(null) }
    var deleteGroup by remember { mutableStateOf<StoredGroup?>(null) }
    var groupMenu by remember { mutableStateOf<String?>(null) }
    var moveMenu by remember { mutableStateOf(false) }
    var expanded by remember(saved.groups) { mutableStateOf(saved.groups.map { it.id }.toSet()) }
    val profileBounds = remember { mutableStateMapOf<String, Rect>() }
    val groupBounds = remember { mutableStateMapOf<String, Rect>() }
    var rootBounds by remember { mutableStateOf<Rect?>(null) }
    var listBounds by remember { mutableStateOf<Rect?>(null) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    var draggingGroupId by remember { mutableStateOf<String?>(null) }
    var groupDragStart by remember { mutableStateOf(Offset.Zero) }
    var groupDragDelta by remember { mutableStateOf(Offset.Zero) }
    val hoverPoint = if (draggingId != null) dragStart + dragDelta else null
    val hoveredProfile = hoverPoint?.let { point ->
        profileBounds.entries.firstOrNull { entry ->
            entry.key != draggingId && entry.value.contains(point) &&
                !SubscriptionFolders.owned(saved.profiles.firstOrNull { it.id == entry.key }?.subscriptionUrl)
        }?.key
    }
    val hoveredGroup = if (hoveredProfile == null) hoverPoint?.let { point ->
        groupBounds.entries.firstOrNull { entry ->
            entry.value.contains(point) &&
                !SubscriptionFolders.owned(saved.groups.firstOrNull { it.id == entry.key }?.subscriptionUrl)
        }?.key
    } else null
    val hoveredRoot = hoveredProfile == null && hoveredGroup == null && hoverPoint?.let { rootBounds?.contains(it) } == true
    val groupHoverPoint = if (draggingGroupId != null) groupDragStart + groupDragDelta else null
    val overDock = (hoverPoint ?: groupHoverPoint)?.let { dockBounds?.contains(it) } == true
    LaunchedEffect(overDock) { onDockHover(overDock) }
    val hoveredGroupOrder = groupHoverPoint?.let { point -> groupBounds.entries.firstOrNull { it.key != draggingGroupId && it.value.contains(point) }?.key }
    val beginDrag: (String, Offset) -> Unit = { id, windowPoint ->
        draggingId = id
        dragStart = windowPoint
        dragDelta = Offset.Zero
    }
    val finishDrag: () -> Unit = {
        val id = draggingId
        if (id != null) {
            val point = dragStart + dragDelta
            val target = profileBounds.entries.firstOrNull { it.key != id && it.value.contains(point) }
            when {
                dockBounds?.contains(point) == true -> selectProfile(id)
                SubscriptionFolders.owned(saved.profiles.firstOrNull { it.id == id }?.subscriptionUrl) -> Unit
                target != null -> {
                    val after = point.y > target.value.center.y
                    controller.dropProfile(id, target.key, null, after)
                    saved.profiles.firstOrNull { it.id == target.key }?.groupId?.let { expanded = expanded + it }
                }
                else -> {
                    val group = groupBounds.entries.firstOrNull { it.value.contains(point) }?.key
                    if (group != null) { controller.dropProfile(id, null, group, false); expanded = expanded + group }
                    else if (rootBounds?.contains(point) == true || listBounds?.contains(point) == true) controller.dropProfile(id, null, null, false)
                }
            }
        }
        draggingId = null
        dragDelta = Offset.Zero
    }
    val finishGroupDrag: () -> Unit = {
        val source = draggingGroupId
        val point = groupDragStart + groupDragDelta
        val target = groupBounds.entries.firstOrNull { it.key != source && it.value.contains(point) }
        if (source != null && dockBounds?.contains(point) == true) {
            if (!grouped[source].isNullOrEmpty()) selectFolder(source)
        } else if (source != null && target != null) controller.reorderGroup(source, target.key, point.y > target.value.center.y)
        draggingGroupId = null
        groupDragDelta = Offset.Zero
    }
    Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(app.lernet.engine.text.ConfigListWords.TITLE + " · " + saved.profiles.size, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                addAction()
            }
            if (saved.profiles.isNotEmpty() || saved.groups.isNotEmpty())
                InstrumentField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Поиск по библиотеке") })
            if (saved.profiles.isNotEmpty()) InstrumentAuxKey(onClick = { controller.probe(saved.profiles.map { it.id }) }, enabled = probes.values.none { it.checking },
                contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Проверить все", fontSize = 12.sp) }
            val known = saved.profiles.mapNotNull { probes[it.id] }
            if (known.isNotEmpty()) {
                val done = known.filter { !it.checking }
                Text(app.lernet.engine.text.ConfigListWords.summary(done.size, saved.profiles.size, done.count { it.latencyMs != null }, known.any { it.checking }),
                    color = muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(modifier = Modifier.weight(1f).onGloballyPositioned { listBounds = it.boundsInWindow() }, verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
                                .wholeCardDrag(group.id,
                                    onDragStart = { local ->
                                        draggingGroupId = group.id
                                        groupDragStart = (groupBounds[group.id]?.topLeft ?: Offset.Zero) + local
                                        groupDragDelta = Offset.Zero
                                    },
                                    onDrag = { groupDragDelta += it },
                                    onDragEnd = finishGroupDrag, onDragCancel = { draggingGroupId = null; groupDragDelta = Offset.Zero })
                                .graphicsLayer { translationY = if (draggingGroupId == group.id) groupDragDelta.y else 0f
                                    shadowElevation = if (draggingGroupId == group.id) 20f else 0f }
                                .focusRequester(groupFocus).focusable()
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                                        deleteGroup = group; true
                                    } else false
                                }
                                .clickable { groupFocus.requestFocus(); expanded = if (group.id in expanded) expanded - group.id else expanded + group.id },
                            selected = saved.selectedFolderId == group.id,
                            lifted = draggingGroupId == group.id,
                            target = hoveredGroup == group.id || hoveredGroupOrder == group.id,
                        ) {
                            val subscription = SubscriptionFolders.owned(group.subscriptionUrl)
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 5.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (subscription) SubscriptionGlobe() else FolderGlyph()
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
                                        if (group.autoSwap) {
                                            Spacer(Modifier.width(6.dp))
                                            Text(app.lernet.engine.text.ConfigListWords.AUTO, color = green, fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                                                    .background(green.copy(alpha = .12f))
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                                    .semantics { contentDescription = app.lernet.engine.text.ConfigListWords.AUTO_DESCRIPTION })
                                        }
                                        Spacer(Modifier.width(4.dp))
                                        FolderChevron(group.id in expanded)
                                    }
                                    Text(configCount(saved.profiles.count { it.groupId == group.id }),
                                        color = muted, fontSize = 12.sp, maxLines = 1)
                                    val groupResults = saved.profiles.filter { it.groupId == group.id }.mapNotNull { probes[it.id] }
                                    val groupTotal = saved.profiles.count { it.groupId == group.id }
                                    if (groupResults.any { it.checking }) {
                                        Text(app.lernet.engine.text.ConfigListWords.folderChecking(groupResults.count { it.checking }, groupTotal), color = muted, fontSize = 12.sp, maxLines = 1)
                                    } else if (groupResults.isNotEmpty()) {
                                        Text(app.lernet.engine.text.ConfigListWords.folderAnswer(groupResults.count { it.latencyMs != null }, groupTotal),
                                            color = blue, fontSize = 12.sp, maxLines = 1)
                                    }
                                }
                                GroupActionButton("Проверить серверы папки",
                                    onClick = { controller.probe(saved.profiles.filter { it.groupId == group.id }.map { it.id }) }) { color ->
                                    PingGlyph(color)
                                }
                                Spacer(Modifier.width(2.dp))
                                Box {
                                    GroupActionButton("Действия с папкой", onClick = { groupMenu = group.id }) { color ->
                                        Text("⋮", color = color, fontSize = 18.sp, lineHeight = 18.sp)
                                    }
                                    InstrumentMenu(expanded = groupMenu == group.id, onDismissRequest = { groupMenu = null }) {
                                        InstrumentMenuItem(text = { Text("Выбрать папку для VPN") }, enabled = !grouped[group.id].isNullOrEmpty(),
                                            onClick = { groupMenu = null; selectFolder(group.id) })
                                        InstrumentMenuItem(text = { Text("Настройки выхода папки") },
                                            onClick = { groupMenu = null; settingsGroup = group.id })
                                        if (subscription) {
                                            InstrumentMenuItem(text = { Text("Обновить список") }, onClick = {
                                                group.subscriptionUrl?.let(controller::refreshSubscription)
                                                groupMenu = null
                                            })
                                        } else {
                                            InstrumentMenuItem(text = { Text("Добавить конфиг сюда") }, onClick = { onImport(group.id); groupMenu = null })
                                        }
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
                        ProfileRow(profile, profile.id == saved.selectedProfileId, true, probes[profile.id],
                            onProbe = { controller.probe(listOf(profile.id)) }, onMove = { controller.moveProfile(profile.id, it) },
                            onDuplicate = { controller.duplicateProfile(profile.id) }, onRename = { controller.rename(profile.id, it) },
                            groups = saved.groups.filter { !SubscriptionFolders.owned(it.subscriptionUrl) }, onSetGroup = { destination ->
                                if (controller.setGroup(profile.id, destination) && destination != null) expanded = expanded + destination
                            },
                            dragging = draggingId == profile.id, dropTarget = hoveredProfile == profile.id, indent = true, dragOffset = dragDelta,
                            onBounds = { profileBounds[profile.id] = it },
                            onDragStart = { local -> beginDrag(profile.id, (profileBounds[profile.id]?.topLeft ?: Offset.Zero) + local) },
                            onDrag = { dragDelta += it }, onDragEnd = finishDrag,
                            onDragCancel = { draggingId = null; dragDelta = Offset.Zero },
                            onDelete = { controller.delete(profile.id) }, compact = compact,
                            onEdit = { openEditor(profile) }, onRules = { onGroupRoutes(group.id) }) {
                            selectProfile(profile.id)
                        }
                    }
                }
                items(grouped[null].orEmpty().filter { it.name.contains(search, true) }, key = { it.id }) { profile ->
                    DisposableEffect(profile.id) { onDispose { profileBounds.remove(profile.id) } }
                    ProfileRow(profile, profile.id == saved.selectedProfileId, true, probes[profile.id],
                        onProbe = { controller.probe(listOf(profile.id)) }, onMove = { controller.moveProfile(profile.id, it) },
                        onDuplicate = { controller.duplicateProfile(profile.id) }, onRename = { controller.rename(profile.id, it) },
                        groups = saved.groups.filter { !SubscriptionFolders.owned(it.subscriptionUrl) }, onSetGroup = { destination ->
                            if (controller.setGroup(profile.id, destination) && destination != null) expanded = expanded + destination
                        },
                        dragging = draggingId == profile.id, dropTarget = hoveredProfile == profile.id, indent = false, dragOffset = dragDelta,
                        onBounds = { profileBounds[profile.id] = it },
                        onDragStart = { local -> beginDrag(profile.id, (profileBounds[profile.id]?.topLeft ?: Offset.Zero) + local) },
                        onDrag = { dragDelta += it }, onDragEnd = finishDrag,
                        onDragCancel = { draggingId = null; dragDelta = Offset.Zero },
                        onDelete = { controller.delete(profile.id) }, compact = compact,
                        onEdit = { openEditor(profile) }, onRules = { onProfileRoutes(profile.id) }) {
                        selectProfile(profile.id)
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
        InstrumentDialog(
            modifier = Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.Enter, Key.NumPadEnter -> { confirm(); true }
                    Key.Escape -> { deleteGroup = null; true }
                    else -> false
                }
            },
            onDismissRequest = { deleteGroup = null },
            title = {
                val title = if (SubscriptionFolders.owned(group.subscriptionUrl)) {
                    "Удалить подписку «${group.name}»?"
                } else {
                    "Удалить папку «${group.name}»?"
                }
                Text(title)
            },
            text = {
                Text(
                    if (SubscriptionFolders.owned(group.subscriptionUrl)) {
                        "Папка и конфиги из подписки будут удалены. Скопированные себе конфиги останутся."
                    } else {
                        "Конфиги останутся в общем списке. Правила папки будут удалены."
                    },
                )
            },
            confirmButton = { InstrumentAuxKey(onClick = confirm) { Text("Удалить") } },
            dismissButton = { InstrumentAuxKey(onClick = { deleteGroup = null }) { Text("Отмена") } },
        )
    }
    editProfile?.let { profile -> DesktopProfileEditor(profile, saved, controller) { editProfile = null } }
}

@Composable
internal fun ProfileHome(saved: StoredState, tunnel: TunnelSnapshot, vpn: VpnStatus, probes: Map<String, ProbeResult>, tunnelLatencyMs: Long?, trace: TraceSnapshot,
    controller: DesktopController, onImport: (String?) -> Unit,
    localProxy: LocalProxyAccess?, tried: FailoverReport?, diagnostics: CoreDiagnostics,
    onOpenRules: (String) -> Unit, onOpenJournal: () -> Unit, detail: String? = null,
    connectionError: ConnectionError? = null, reducedMotion: Boolean = false, runningProfileId: String? = null,
    dockTarget: Boolean = false, onDockBounds: (Rect?) -> Unit = {},
    onFirstImport: ((String) -> Unit)? = null, onFirstFolder: ((String) -> Unit)? = null, onRestore: (() -> Unit)? = null) {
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
    val endpoint = remember(selected.selectedOutbound?.singBoxJson) {
        selected.selectedOutbound?.let { OutboundPatch.read(it.singBoxJson) }
    }
    val active = vpn.action != VpnAction.CONNECT
    val holding = tried != null
    val proxyMode = controller.effectiveMode(selected) == RunMode.PROXY
    val group = saved.groups.firstOrNull { it.id == selected.groupId }
    val failed = vpn == VpnStatus.FAILED
    val statusTitle = if (vpn == VpnStatus.JAMMED || vpn == VpnStatus.ALL_SILENT) detail?.ifBlank { null } ?: vpn.text else vpn.text
    val statusTone = vpnColor(vpn.tone)
    // Audit H7: one attention zone, the most important note first and «Ещё N» for the rest.
    val attention = buildList<@Composable () -> Unit> {
        // Same order as the phone: the error card first, then the hold report with its buttons inside.
        if (failed && !active && !holding) add { HomeFailedCard(connectionError, tunnel.message, saved, selected, controller, onOpenRules) }
        tried?.let { report -> add { FailoverReportCard(report) { HoldActions(saved, selected, controller) } } }
        if (hasSkippedConditions(saved, selected)) add { HomeSkippedConditions(saved, selected) }
        if (proxyMode) add { HomeNote(HomeWords.PROXY_NOTE) }
    }
    var attentionOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            InstrumentHeading("Подключение")
            val hint = detail?.takeIf { it.isNotBlank() && it != statusTitle && !failed }
                ?: if (!holding && !failed && vpn.action != VpnAction.WAIT) {
                    if (active) HomeWords.TAP_DISCONNECT else HomeWords.TAP_CONNECT
                } else null
            ConnectionConsole(statusTitle, hint, statusTone, power = {
                ConnectionPower(vpn, statusTitle, reducedMotion) {
                    when (vpn.action) {
                        VpnAction.CONNECT -> controller.connect()
                        VpnAction.DISCONNECT -> controller.disconnect()
                        VpnAction.WAIT -> Unit
                    }
                }
            }, source = {
                HomeProfileLine(saved, selected, group, proxyMode, confirmedProfileSelection(saved, tunnel, controller::select),
                    dockTarget = dockTarget, onDockBounds = onDockBounds,
                    onSelectFolder = confirmedProfileSelection(saved, tunnel, controller::selectFolder, folder = true),
                    latencyMs = probes[selected.id]?.takeUnless { it.latencyIsEndToEnd }?.latencyMs,
                    activeExit = runningProfileId?.let { id -> saved.profiles.firstOrNull { it.id == id }?.name },
                    verified = vpn == VpnStatus.ONLINE && runningProfileId == selected.id, reducedMotion = reducedMotion,
                    onRules = { onOpenRules(routeOwner(selected)) })
            })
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
            // While LerNET holds the tunnel the report says what was tried; the checks would only repeat it.
            ProfileDnsPanel(selected.dnsJson, selected.selectedOutbound?.tag ?: "proxy",
                app.lernet.config.model.DnsPolicy.fromStorage(selected.dnsPolicy.takeUnless { it == "SYSTEM" } ?: saved.defaultDnsPolicy), saved.directDnsServer)
            if (!holding) HomeLinkPanel(selected, endpoint, tunnel, vpn, probes[selected.id], tunnelLatencyMs, diagnostics, trace, controller)
            InstrumentKey(onClick = onOpenJournal, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("home_journal_row")) {
                Text(HomeWords.JOURNAL_ROW)
            }
        }
    }
}

@Composable
private fun HomeProfileLine(saved: StoredState, selected: StoredProfile, group: StoredGroup?, proxyMode: Boolean,
    onSelect: (String) -> Unit, onSelectFolder: (String) -> Unit, latencyMs: Long?, activeExit: String?, verified: Boolean,
    reducedMotion: Boolean, dockTarget: Boolean, onDockBounds: (Rect?) -> Unit, onRules: () -> Unit) {
    var change by remember { mutableStateOf(false) }
    val directory = group?.takeIf { it.id == saved.selectedFolderId }
    DisposableEffect(Unit) { onDispose { onDockBounds(null) } }
    Box {
        ProfileSelector(
            name = directory?.name ?: selected.name,
            subtitle = directory?.let { app.lernet.ui.controls.orderLabel(it.connection.order) }
                ?: HomeWords.profileSubtitle(group?.name, group?.autoSwap == true, proxyMode),
            modifier = Modifier.onGloballyPositioned { onDockBounds(it.boundsInWindow()) }, dropTarget = dockTarget,
            changeLabel = HomeWords.CHANGE, rulesLabel = HomeWords.RULES,
            onChoose = if (saved.profiles.size > 1 || group != null) ({ change = true }) else null,
            onRules = onRules,
            sourceId = directory?.let { "folder/${it.id}" } ?: "profile/${selected.id}", folder = directory != null,
            activeExit = activeExit, latencyMs = latencyMs, verified = verified, reducedMotion = reducedMotion,
        )
        ConfigChoiceMenu(change, saved, exclude = selected.id.takeIf { directory == null }, onDismiss = { change = false },
            onFolder = onSelectFolder, onPick = onSelect)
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
                app.lernet.ui.controls.SourceChange(current, name)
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

/** Groups the alternative profiles by folder. */
@Composable
private fun ConfigChoiceMenu(open: Boolean, saved: StoredState, exclude: String?, onDismiss: () -> Unit,
    onFolder: ((String) -> Unit)? = null, onPick: (String) -> Unit) {
    InstrumentMenu(open, onDismissRequest = onDismiss) {
        if (onFolder != null) saved.groups.filter { group -> group.id != saved.selectedFolderId && saved.profiles.any { it.groupId == group.id } }
            .forEach { group -> InstrumentMenuItem(text = { Text(group.name) }, leadingIcon = { FolderGlyph() },
                onClick = { onDismiss(); onFolder(group.id) }) }
        val folders = saved.groups.map { g -> g.name to saved.profiles.filter { it.groupId == g.id && it.id != exclude } } +
            listOf("без папки" to saved.profiles.filter { p -> p.id != exclude && saved.groups.none { it.id == p.groupId } })
        folders.filter { it.second.isNotEmpty() }.forEach { (folder, profiles) ->
            Text(folder, color = muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
            profiles.forEach { profile ->
                InstrumentMenuItem(text = { Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { onDismiss(); onPick(profile.id) })
            }
        }
    }
}

/** The phone's error card: what failed, «Подробнее» with the technical line, «Повторить», «Другой конфиг», the journal. */
@Composable
private fun HomeFailedCard(error: ConnectionError?, technical: String, saved: StoredState, selected: StoredProfile,
    controller: DesktopController, onOpenRules: (String) -> Unit) {
    // As on the phone the card names what failed; «Не удалось подключиться» is already the headline above it.
    val title = (error?.message ?: technical.takeIf { it.isNotBlank() && it !in plainStates })
        ?.let { app.lernet.engine.text.UserText.clean(it, it) }?.takeIf { it.isNotBlank() } ?: HomeWords.FAILED
    val detail = technical.takeIf { it.isNotBlank() && it != title && it !in plainStates }
    var expanded by remember { mutableStateOf(false) }
    var other by remember { mutableStateOf(false) }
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
                Box(Modifier.weight(1f)) {
                    InstrumentKey(onClick = { other = true }, modifier = Modifier.fillMaxWidth()) { Text(HomeWords.OTHER_CONFIG) }
                    ConfigChoiceMenu(other, saved, exclude = selected.id, onDismiss = { other = false }) {
                        controller.dismissConnectionError(); controller.select(it)
                    }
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
private fun HomeLinkPanel(selected: StoredProfile, endpoint: app.lernet.engine.compile.OwnedOutbound?, tunnel: TunnelSnapshot, vpn: VpnStatus,
    probe: ProbeResult?, tunnelLatencyMs: Long?, diagnostics: CoreDiagnostics, trace: TraceSnapshot, controller: DesktopController) {
    var pathOpen by remember { mutableStateOf(false) }
    var fullConfirm by remember { mutableStateOf(false) }
    val running = tunnel.status == TunnelStatus.RUNNING
    val checking = probe?.checking == true
    // The same rows, words and rules as the phone's LinkCard (shared HomeWords); no tooltip with protocol names.
    Panel(Modifier.fillMaxWidth().testTag("home_link_card"), compact = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(HomeWords.LINK_TITLE, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            LightGuideKey(
                if (checking) HomeWords.CHECKING_BUTTON else app.lernet.engine.policy.LinkCheck.GENTLE_LABEL,
                { controller.probe(listOf(selected.id)) }, Modifier.testTag("home_link_check"), enabled = !checking,
            )
            InstrumentAuxKey(
                onClick = { fullConfirm = true }, enabled = !checking && !running,
                modifier = Modifier.testTag("home_link_check_full"),
            ) { Text(app.lernet.engine.policy.LinkCheck.FULL_LABEL) }
        }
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
        HorizontalDivider(color = desktopColors.outlineVariant)
        val sameTarget = trace.target.equals(endpoint?.server, ignoreCase = true)
        val hops = if (sameTarget) trace.hops else emptyList()
        val country = hops.lastOrNull { !it.country.isNullOrBlank() }?.country?.uppercase()
        HomeLinkRow(HomeWords.PATH, when {
            sameTarget && trace.running -> HomeWords.CHECKING
            hops.isEmpty() -> HomeWords.PATH_CHECK
            else -> HomeWords.pathValue(hopsCount(hops.size), country)
        }, link = true, tag = "home_link_path") { pathOpen = true }
    }
    if (pathOpen) {
        InstrumentDialog(
            onDismissRequest = { pathOpen = false },
            title = { Text("Путь до сервера") },
            text = {
                var detailsRequest by remember { mutableIntStateOf(0) }
                Column(Modifier.widthIn(min = 520.dp, max = 720.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HopJourney(
                        trace = if (trace.target.equals(endpoint?.server, ignoreCase = true)) trace else TraceSnapshot(),
                        server = endpoint?.server.orEmpty(),
                        runningTunnel = tunnel.status in setOf(TunnelStatus.STARTING, TunnelStatus.RUNNING, TunnelStatus.RECONNECTING),
                        onTrace = controller::traceSelected,
                        onDetails = { detailsRequest++ },
                    )
                    if (detailsRequest > 0) TraceView(trace, detailsRequest, onRefresh = controller::traceSelected)
                }
            },
            confirmButton = { InstrumentAuxKey(onClick = { pathOpen = false }) { Text("Закрыть") } },
        )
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
    Surface(color = LightGuide.well, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, desktopColors.outlineVariant)) {
        Row(Modifier.fillMaxWidth().padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            choices.forEach { (value, label) ->
                val isSelected = value == selected
                val fill by animateColorAsState(if (isSelected) desktopColors.primaryContainer else Color.Transparent,
                    animationSpec = tween(180), label = "selection-fill")
                val interactions = remember { MutableInteractionSource() }
                Surface(color = fill, shape = RoundedCornerShape(9.dp), modifier = Modifier.weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .selectable(isSelected, enabled = enabled, role = Role.RadioButton,
                        interactionSource = interactions, indication = null, onClick = { onSelect(value) })) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Box(Modifier.size(7.dp).background(if (isSelected) blue else desktopColors.outline, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(label, fontSize = 12.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) desktopColors.onPrimaryContainer else muted,
                            maxLines = 2, lineHeight = 16.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionPower(vpn: VpnStatus, title: String, reducedMotion: Boolean, onClick: () -> Unit) {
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
        diameter = 148.dp,
        reducedMotion = reducedMotion,
        onClick = onClick,
    )
}

@Composable
private fun Modifier.wholeCardDrag(key: String, onDragStart: (Offset) -> Unit, onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit, onDragCancel: () -> Unit): Modifier {
    val start by rememberUpdatedState(onDragStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onDragEnd)
    val cancel by rememberUpdatedState(onDragCancel)
    return pointerInput(key) {
        detectDragGestures(onDragStart = { start(it) }, onDragEnd = { end() }, onDragCancel = { cancel() }) { change, amount ->
            change.consume()
            drag(amount)
        }
    }
}

@Composable
private fun GroupActionButton(label: String, onClick: () -> Unit,
    icon: @Composable (Color) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val fill by animateColorAsState(
        when {
            pressed -> blue.copy(alpha = .18f)
            hovered -> blue.copy(alpha = .11f)
            else -> Color.Transparent
        },
        label = "folder-action-fill",
    )
    // Audit A3: every small icon action names itself on hover.
    TooltipArea(tooltip = { HoverHint(label) }) {
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(fill)
        .hoverable(interaction)
        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
        .semantics {
            contentDescription = label
        }, contentAlignment = Alignment.Center) {
        icon(if (hovered) blue else muted)
    }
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
internal fun FolderGlyph() {
    Canvas(Modifier.size(24.dp)) {
        drawRoundRect(blue, topLeft = Offset(size.width * .08f, size.height * .32f),
            size = androidx.compose.ui.geometry.Size(size.width * .84f, size.height * .58f),
            cornerRadius = CornerRadius(3.dp.toPx()))
        drawRoundRect(blue, topLeft = Offset(size.width * .08f, size.height * .18f),
            size = androidx.compose.ui.geometry.Size(size.width * .39f, size.height * .3f),
            cornerRadius = CornerRadius(2.dp.toPx()))
    }
}

@Composable
internal fun ProfileGlyph() {
    Canvas(Modifier.size(21.dp)) {
        drawRoundRect(blue, topLeft = Offset(size.width * .12f, size.height * .1f),
            size = androidx.compose.ui.geometry.Size(size.width * .76f, size.height * .62f),
            cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(1.7.dp.toPx()))
        drawLine(blue, Offset(size.width * .5f, size.height * .72f), Offset(size.width * .5f, size.height * .88f), 1.5.dp.toPx())
    }
}

@Composable
private fun ProfileRow(profile: StoredProfile, selected: Boolean, enabled: Boolean, probe: ProbeResult?, onProbe: () -> Unit,
    onMove: (Int) -> Unit, onDuplicate: () -> Unit, onRename: (String) -> Unit, groups: List<StoredGroup>, onSetGroup: (String?) -> Unit,
    dragging: Boolean, dropTarget: Boolean, indent: Boolean, dragOffset: Offset,
    onBounds: (Rect) -> Unit, onDragStart: (Offset) -> Unit, onDrag: (Offset) -> Unit, onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onDelete: () -> Unit, compact: Boolean = false, onEdit: () -> Unit = {}, onRules: () -> Unit = {}, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
    val rowModifier = Modifier.fillMaxWidth().padding(start = if (indent) 24.dp else 0.dp).testTag("library_profile_" + profile.id)
        .onGloballyPositioned { onBounds(it.boundsInWindow()) }
    LibraryRow(
        modifier = rowModifier.wholeCardDrag(profile.id, onDragStart, onDrag, onDragEnd, onDragCancel)
            .graphicsLayer { translationY = if (dragging) dragOffset.y else 0f; shadowElevation = if (dragging) 20f else 0f }
            .clip(RoundedCornerShape(13.dp)).focusRequester(focus).focusable()
            .onPreviewKeyEvent { event ->
                if (owned) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                    onDelete(); true
                } else false
            }
            .clickable(enabled = enabled && !dragging) { focus.requestFocus(); onClick() },
        selected = selected, lifted = dragging, target = dropTarget,
    ) {
        Column(Modifier.padding(start = 12.dp, end = 8.dp, top = if (compact) 6.dp else 10.dp, bottom = if (compact) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProfileGlyph()
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                    if (compact) {
                        // One short line under the name, word for word as the phone's drawer (shared ConfigCheckWords).
                        if (probe == null) Text(profile.selectedOutbound?.type?.uppercase().orEmpty(), fontSize = 11.sp,
                            color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        configCheckLine(probe)?.let { line ->
                            Text(
                                line.text,
                                color = when (line.tone) {
                                    app.lernet.engine.text.ConfigCheckWords.Tone.OK -> green
                                    app.lernet.engine.text.ConfigCheckWords.Tone.BAD -> desktopColors.error
                                    app.lernet.engine.text.ConfigCheckWords.Tone.NEUTRAL -> muted
                                },
                                fontSize = 12.sp,
                                maxLines = if (probe?.budgetWaitMs != null) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Box {
                    InstrumentAuxKey(onClick = { menu = true }, modifier = Modifier.size(32.dp).testTag("library_manage_" + profile.id).semantics { contentDescription = "Действия с конфигом " + profile.name }, contentPadding = PaddingValues(0.dp)) {
                        Text("⋮", fontSize = 19.sp)
                    }
                    if (menu) CassetteBench(profile.name, profile.selectedOutbound?.type?.uppercase() ?: "Конфиг",
                        groups.firstOrNull { it.id == profile.groupId }?.name ?: if (owned) "Подписка" else "Без папки",
                        probe?.latencyMs?.let { "$it мс" } ?: "Нет измерения", probe?.checking == true,
                        close = { menu = false }, probe = onProbe, copy = { menu = false; onDuplicate() },
                        edit = if (owned) null else ({ menu = false; onEdit() }),
                        rules = if (owned) null else ({ menu = false; onRules() }),
                        rename = onRename.takeUnless { owned },
                        move = if (owned) null else ({ menu = false; folderMenu = true }),
                        remove = if (owned) null else ({ menu = false; onDelete() }),
                        select = { menu = false; onClick() },
                        earlier = if (owned) null else ({ menu = false; onMove(-1) }),
                        later = if (owned) null else ({ menu = false; onMove(1) }))
                    InstrumentMenu(folderMenu, onDismissRequest = { folderMenu = false }) {
                        InstrumentMenuItem(text = { Text("Без папки") }, onClick = { onSetGroup(null); folderMenu = false })
                        groups.forEach { group ->
                            InstrumentMenuItem(text = { Text(group.name) }, onClick = { onSetGroup(group.id); folderMenu = false })
                        }
                    }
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

internal fun configCheckLine(probe: ProbeResult?): app.lernet.engine.text.ConfigCheckWords.Line? = probe?.let {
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

internal enum class JournalRoute { VPN, DIRECT, BLOCK }

internal fun journalRoute(row: LiveConnection): JournalRoute {
    val chain = row.chains.joinToString(" ").lowercase()
    return when {
        "block" in chain || "reject" in chain -> JournalRoute.BLOCK
        "direct" in chain -> JournalRoute.DIRECT
        else -> JournalRoute.VPN
    }
}

/** «Без ответа»: something was sent, nothing came back, and the connection is over. */
internal fun journalSilent(row: LiveConnection): Boolean = !row.active && row.upload > 0 && row.download == 0L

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
) {
    var display by rememberSaveable { mutableStateOf("requests") }
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(JournalKind.ALL) }
    var selectedId by rememberSaveable { mutableStateOf(initialSelectedId) }
    val rows = remember(history, diagnostics.connections) {
        (diagnostics.connections + history).distinctBy { it.id }.sortedByDescending { it.lastSeenAt.takeIf { t -> t > 0 } ?: Long.MAX_VALUE }
    }
    // Pack content under the nav buttons: fill the page, list takes the rest (no fillMaxSize gap at the top).
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // 320 dp broke «Технический журнал» onto two lines inside its segment.
            Box(Modifier.width(400.dp)) {
                SegmentedChoice(listOf("requests" to "Запросы", "log" to "Технический журнал"), display) { display = it }
            }
            Spacer(Modifier.weight(1f))
            if (display == "log") {
                // Secrets (keys, passwords, links) are removed from the journal before it is written.
                InstrumentAuxKey(onClick = {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard
                        .setContents(java.awt.datatransfer.StringSelection(controller.journalForClipboard()), null)
                    controller.showMessage("Последние строки журнала скопированы")
                }) { Text("Скопировать журнал") }
                InstrumentAuxKey(onClick = {
                    val dialog = FileDialog(null as Frame?, "Сохранить журнал", FileDialog.SAVE)
                    dialog.file = "LerNET-журнал-" + java.time.LocalDate.now() + ".txt"
                    dialog.isVisible = true
                    dialog.file?.let { controller.saveJournal(Path.of(dialog.directory, it)) }
                    dialog.dispose()
                }) { Text("Сохранить журнал") }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (diagnostics.error.isNotBlank() && tunnel.status == TunnelStatus.RUNNING) {
            Text(diagnostics.error, color = desktopColors.error, fontSize = 12.sp)
        }
        if (display == "log") {
            InstrumentCard(Modifier.weight(1f).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = panel)) {
                SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(tunnel.logs.reversed()) { line -> Text(line, color = muted, fontSize = 12.sp) }
                    }
                }
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentField(query, { query = it }, singleLine = true, placeholder = { Text(JournalWords.SEARCH) },
                modifier = Modifier.width(300.dp).testTag("journal_search"))
            JournalKind.entries.forEach { option ->
                InstrumentChoice(kind == option, onClick = { kind = option }, label = { Text(option.label) },
                    modifier = Modifier.testTag("journal_filter_${option.name.lowercase()}"))
            }
        }
        Spacer(Modifier.height(8.dp))
        val labels = remember(rows) { rows.associate { it.id to WindowsProcessIdentity.resolve(it.process) } }
        val visible = rows.filter { journalMatches(it, labels[it.id]?.label.orEmpty(), query, kind) }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("journal_list"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (visible.isEmpty()) item {
                    Text(when {
                        rows.isEmpty() && tunnel.status != TunnelStatus.RUNNING -> JournalWords.NEED_VPN
                        rows.isEmpty() -> JournalWords.EMPTY
                        else -> JournalWords.NOTHING_FOUND
                    }, color = muted, modifier = Modifier.padding(12.dp))
                }
                items(visible, key = { it.id }) { row ->
                    val process = labels[row.id] ?: WindowsProcessIdentity.resolve(row.process)
                    val chosen = row.id == selectedId
                    Surface(color = if (chosen) desktopColors.secondaryContainer else panel, shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().clickable { selectedId = if (chosen) null else row.id }) {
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
            val selected = rows.firstOrNull { it.id == selectedId }
            if (selected != null) JournalDetails(selected) { selectedId = null }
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
    }
    Text(label, color = tone, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(tone.copy(alpha = .14f)).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Audit J8: details in a side panel, the same words as the phone's bottom sheet. */
@Composable
private fun JournalDetails(row: LiveConnection, onClose: () -> Unit) {
    val process = remember(row.process) { WindowsProcessIdentity.resolve(row.process) }
    Panel(Modifier.width(360.dp).fillMaxHeight().testTag("journal_details")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(process.label.ifBlank { JournalWords.SYSTEM }, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            InstrumentAuxKey(onClick = onClose) { Text("Закрыть") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            JournalDetail(JournalWords.WHERE, row.destination)
            if (row.host.isNotBlank()) JournalDetail(JournalWords.SITE, row.host)
            JournalDetail(JournalWords.HOW, when (journalRoute(row)) {
                JournalRoute.VPN -> JournalWords.VIA_VPN
                JournalRoute.DIRECT -> JournalWords.VIA_DIRECT
                JournalRoute.BLOCK -> JournalWords.BADGE_BLOCK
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
private fun HopJourney(trace: TraceSnapshot, server: String, runningTunnel: Boolean, onTrace: () -> Unit, onDetails: () -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(trace.hops.size, trace.running) {
        if (trace.running) { delay(100); scroll.animateScrollTo(scroll.maxValue) }
    }
    val reached = trace.message.startsWith("Маршрут до сервера найден") || trace.hops.any { it.ip == server }
    Panel(modifier = Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Путь до сервера", fontWeight = FontWeight.SemiBold)
                Text(server.ifBlank { "Адрес появится после выбора конфига" }, color = muted, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            InstrumentAuxKey(onClick = onTrace, enabled = server.isNotBlank() && !trace.running) {
                Text(if (trace.running) "Проверяем…" else "Проверить путь")
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val requiredWidth = 144.dp + (trace.hops.size * 68).dp + ((trace.hops.size + 1) * 28).dp
            val routeWidth = maxOf(maxWidth, requiredWidth)
            val overflow = requiredWidth > maxWidth
            Column {
                Row(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
                    Row(Modifier.width(routeWidth).padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                        JourneyEndpoint("Устройство", false, blue)
                        JourneyConnector(Modifier.weight(1f), blue)
                        trace.hops.forEach { hop ->
                            key(hop.number) {
                                Column(Modifier.width(68.dp).height(86.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Surface(color = if (hop.ip == null) Color(0xFF1C2533) else Color(0xFF20334B),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, if (hop.ip == null) desktopColors.outlineVariant else Color(0xFF324B68)),
                                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onDetails)) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                            if (hop.country != null) {
                                                CountryFlagIcon(hop.country)
                                                Text(hop.country.uppercase(), color = desktopColors.onSurface, fontSize = 12.sp, lineHeight = 16.sp)
                                            } else Text(if (hop.ip == null) "···" else "${hop.number}",
                                                color = if (hop.ip == null) muted else blue, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                    Text("${hop.number} · ${hop.rttMs?.let { "$it мс" } ?: "—"}", color = muted,
                                        fontSize = 12.sp, maxLines = 1)
                                }
                                JourneyConnector(Modifier.weight(1f), if (hop.ip == null) desktopColors.outline else blue)
                            }
                        }
                        JourneyEndpoint("Сервер", true, if (reached || runningTunnel) green else blue)
                    }
                }
                if (overflow) {
                    HorizontalScrollbar(adapter = rememberScrollbarAdapter(scroll), modifier = Modifier.fillMaxWidth().height(7.dp))
                    Spacer(Modifier.height(7.dp))
                    Text("${trace.hops.size} узлов · прокрутите маршрут по горизонтали", color = muted, fontSize = 12.sp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (trace.running) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp)
            else Box(Modifier.size(6.dp).background(if (reached) green else desktopColors.outline, CircleShape))
            Text(trace.message.ifBlank { "Покажет узлы между устройством и VPN-сервером." }, color = muted, fontSize = 12.sp,
                modifier = Modifier.weight(1f))
        }
        if (trace.hops.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("···  Узел не отвечает на трассировку", color = muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                InstrumentAuxKey(onClick = onDetails) { Text("Все узлы  ↗") }
            }
        }
    }
}

@Composable
private fun JourneyEndpoint(label: String, server: Boolean, tone: Color) {
    Column(Modifier.width(72.dp).height(86.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Surface(color = tone.copy(alpha = .13f), shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, tone.copy(alpha = .20f))) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                if (server) Text("VPN", color = tone, fontSize = 13.sp, fontWeight = FontWeight.Bold) else ProfileGlyph()
            }
        }
        Text(label, color = muted, fontSize = 12.sp)
    }
}

@Composable
private fun JourneyConnector(modifier: Modifier, tone: Color) {
    Canvas(modifier.height(52.dp)) {
        val y = size.height / 2f
        val inset = 3.dp.toPx()
        drawLine(tone.copy(alpha = .42f), Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx())
        drawLine(tone.copy(alpha = .65f), Offset(size.width - inset - 4.dp.toPx(), y - 3.dp.toPx()),
            Offset(size.width - inset, y), 1.3.dp.toPx())
        drawLine(tone.copy(alpha = .65f), Offset(size.width - inset - 4.dp.toPx(), y + 3.dp.toPx()),
            Offset(size.width - inset, y), 1.3.dp.toPx())
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TraceView(trace: TraceSnapshot, detailsRequest: Int, onRefresh: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(detailsRequest) { if (detailsRequest > 0) expanded = true }
    InstrumentCard(colors = CardDefaults.cardColors(containerColor = panel)) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Путь до сервера", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (trace.running) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                InstrumentAuxKey(onClick = onRefresh) { Text("Проверить путь") }
                InstrumentAuxKey(onClick = { expanded = !expanded }, enabled = trace.hops.isNotEmpty()) { Text(if (expanded) "Свернуть" else "Подробности") }
            }
            Text(trace.message.ifBlank { "Путь проверяется только по кнопке «Проверить путь»: проверка идёт мимо VPN. Подключаться для этого не нужно." }, color = muted, fontSize = 12.sp)
            if (trace.hops.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Компьютер", color = desktopColors.onSurface, fontSize = 12.sp)
                    trace.hops.forEach { hop ->
                        Text("→", color = muted, fontSize = 12.sp)
                        Surface(color = if (hop.ip == null) Color(0xFF343845) else Color(0xFF264059), shape = androidx.compose.foundation.shape.RoundedCornerShape(7.dp)) {
                            Row(Modifier.padding(horizontal = 7.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (hop.country != null) CountryFlagIcon(hop.country)
                                Text(if (hop.ip == null) "*" else hop.country?.uppercase() ?: "?", color = desktopColors.onSurface, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (expanded) {
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        trace.hops.forEach { hop ->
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
    LaunchedEffect(value, valid, changed) {
        if (valid && changed) {
            delay(700)
            apply()
        }
    }
}

/** S1/S7 order, the same on the phone: Подключение → Защита от утечек → Помощь → Приложение → Для опытных. */
@Composable
internal fun Settings(saved: StoredState, controller: DesktopController, onRequestElevation: () -> Unit,
    localProxy: LocalProxyAccess? = null, locked: Boolean = false, onOpenNetwork: (() -> Unit)? = null,
    onOpenApps: (() -> Unit)? = null) {
    var page by rememberSaveable { mutableStateOf<SettingPanel?>(null) }
    val current = page
    if (current == SettingPanel.APPS) {
        ProgramsThroughVpn(saved, controller) { page = null }
        return
    }
    androidx.compose.runtime.key(current) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            InstrumentHeading("Настройки")
            SettingsDirectory({ panel -> when (panel) {
                SettingPanel.RUNTIME -> if (saved.mode == "PROXY") "Прокси" else "VPN"
                SettingPanel.DEFAULTS -> saved.directDnsServer
                SettingPanel.APPS -> if (saved.bypassApps.isEmpty()) SettingsWords.APPS_ALL else SettingsWords.appsSome(saved.bypassApps.size)
                SettingPanel.LOGGING -> saved.logLevel
                SettingPanel.APPEARANCE -> "${saved.interfaceScale} %"
                SettingPanel.UPDATES -> APP_VERSION
                else -> ""
            } }, { panel -> if (panel == SettingPanel.APPS && onOpenApps != null) onOpenApps() else page = panel })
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
                SettingPanel.DEFAULTS -> {
                    Panel {
            Text(SettingsWords.DNS, fontWeight = FontWeight.SemiBold)
            SegmentedChoice(listOf("TUNNEL" to SettingsWords.DNS_TUNNEL_SHORT, "UNDERLAY" to SettingsWords.DNS_DIRECT_SHORT,
                "PROFILE" to SettingsWords.DNS_PROFILE_SHORT).map { (key, word) -> key to word.replaceFirstChar(Char::uppercaseChar) },
                saved.defaultDnsPolicy) {
                controller.setDefaultDnsPolicy(DnsPolicy.valueOf(it))
            }
            Text(when (saved.defaultDnsPolicy) {
                "PROFILE" -> SettingsWords.DNS_PROFILE
                "UNDERLAY" -> SettingsWords.DNS_DIRECT
                else -> SettingsWords.DNS_TUNNEL
            } + ". " + SettingsWords.DNS_DEFAULT_HELP, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    EngineSettingsPage(current, saved, controller)
                }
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

/**
 * Audit R3: «Программы через VPN». A checked program goes through the VPN; an unchecked one goes direct
 * (a first route rule `process_name → direct`). The list is the running programs plus the ones already chosen.
 */
@Composable
private fun ProgramsThroughVpn(saved: StoredState, controller: DesktopController, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var added by rememberSaveable { mutableStateOf("") }
    var changed by rememberSaveable { mutableStateOf(false) }
    val running = remember {
        runCatching {
            ProcessHandle.allProcesses().iterator().asSequence().mapNotNull { process ->
                process.info().command().orElse(null)?.let { Path.of(it).fileName?.toString() }
            }.filter { it.endsWith(".exe", ignoreCase = true) }.toList()
        }.getOrDefault(emptyList())
    }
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
            InstrumentField(query, { query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text(SettingsWords.APPS_SEARCH) })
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
    var mtu by remember(saved.tunMtu) { mutableStateOf(saved.tunMtu.toString()) }
    var directDns by remember(saved.directDnsServer) { mutableStateOf(saved.directDnsServer) }
    var healthUrl by remember(saved.healthUrl) { mutableStateOf(saved.healthUrl) }
    var journalMb by remember(saved.journalMaxMb) { mutableStateOf(saved.journalMaxMb.toString()) }
    var confirmJournal by remember { mutableStateOf<Int?>(null) }
    val mtuValid = mtu.toIntOrNull()?.let { it in 1280..9000 } == true
    val dnsValid = EngineDefaults.validIpv4(directDns.trim())
    val healthValid = healthUrl.trim().startsWith("https://") && healthUrl.trim().length > 8
    val journalValid = journalMb.toIntOrNull()?.let { it in 1..500 } == true
    AutoApply(mtu, mtuValid, mtu != saved.tunMtu.toString()) { controller.setDefaults(mtu.toInt(), saved.directDnsServer, saved.logLevel) }
    AutoApply(directDns, dnsValid, directDns.trim() != saved.directDnsServer) { controller.setDefaults(saved.tunMtu, directDns.trim(), saved.logLevel) }
    AutoApply(healthUrl, healthValid, healthUrl.trim() != saved.healthUrl) { controller.setHealthUrl(healthUrl) }
    Column(Modifier.fillMaxWidth().testTag("settings_experts"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (page == SettingPanel.DEFAULTS) {
        Text(SettingsWords.EXPERTS_SCOPE + " " + SettingsWords.AUTO_APPLY, color = muted, fontSize = 12.sp)
        Panel {
            SettingHeading("", SettingsWords.DNS_SECTION, SettingsWords.DNS_EXPLAINED)
            DnsIpv4Field(directDns, { directDns = it }, true)
            Text(SettingsWords.DIRECT_DNS_HELP, color = muted, fontSize = 12.sp)
            Text(SettingsWords.DNS_MULTIPLE_HELP, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Panel {
            SettingHeading("", SettingsWords.XHTTP_TITLE, SettingsWords.XHTTP_EXPLAINED)
            SettingsSwitch(SettingsWords.XHTTP_SINGLE, "",
                saved.xmuxChannels == app.lernet.engine.compile.XhttpMode.SINGLE_CHANNEL, controller::setXmuxSingleChannel)
            Text(SettingsWords.XHTTP_TUNING, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
            Text(SettingsWords.XHTTP_DEFAULT_HELP, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Panel {
            SettingHeading("", SettingsWords.MTU_TITLE, SettingsWords.MTU_HELP)
            InstrumentField(mtu, { mtu = it.filter(Char::isDigit).take(4) }, modifier = Modifier.width(260.dp),
                label = { Text(SettingsWords.MTU) }, suffix = { Text(SettingsWords.BYTES) },
                isError = mtu.isNotEmpty() && !mtuValid, singleLine = true,
                supportingText = { Text(SettingsWords.MTU_RANGE) })
            Text(SettingsWords.MTU_TUNING, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Panel {
            SettingHeading("", SettingsWords.TLS_TITLE, SettingsWords.TLS_HELP)
            SettingsSwitch(SettingsWords.TLS_FRAGMENT, "", saved.tlsRecordFragment) {
                controller.setTlsHandshake(it, app.lernet.engine.compile.RealityKeyShare.fromStorage(saved.realityKeyShare))
            }
            Text(SettingsWords.TLS_FRAGMENT_HELP, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
            Text(SettingsWords.KEY_SHARE, fontWeight = FontWeight.SemiBold)
            SegmentedChoice(listOf("" to SettingsWords.KEY_SHARE_AUTO, "hybrid" to SettingsWords.KEY_SHARE_HYBRID,
                "classical" to SettingsWords.KEY_SHARE_CLASSICAL),
                app.lernet.engine.compile.RealityKeyShare.fromStorage(saved.realityKeyShare).storage) {
                controller.setTlsHandshake(saved.tlsRecordFragment, app.lernet.engine.compile.RealityKeyShare.fromStorage(it))
            }
            Text(SettingsWords.KEY_SHARE_HELP, color = muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
        }
        if (page == SettingPanel.LOGGING) Panel {
            SettingHeading("", SettingsWords.JOURNAL, SettingsWords.JOURNAL_HELP)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InstrumentField(journalMb, { journalMb = it.filter(Char::isDigit).take(3) }, modifier = Modifier.width(260.dp),
                    label = { Text(SettingsWords.JOURNAL_LIMIT) }, suffix = { Text(SettingsWords.MEGABYTES) }, singleLine = true,
                    isError = journalMb.isNotEmpty() && !journalValid, supportingText = { Text("1–500") })
                // As on the phone: the only setting with a button, because a smaller limit deletes old records.
                InstrumentKey(onClick = { confirmJournal = journalMb.toInt() },
                    enabled = journalValid && journalMb != saved.journalMaxMb.toString()) { Text(SettingsWords.APPLY) }
            }
            Text(SettingsWords.LOG_LEVEL, fontWeight = FontWeight.SemiBold)
            // Same three levels and words as on Android (audit-fixes); «Предупреждения» by default on both.
            SegmentedChoice(listOf("warn" to SettingsWords.LOG_WARN, "info" to SettingsWords.LOG_INFO, "debug" to SettingsWords.LOG_DEBUG),
                saved.logLevel) {
                controller.setDefaults(saved.tunMtu, saved.directDnsServer, it)
            }
            Text(if (saved.logLevel == "error") "Сейчас записываются только ошибки (настройка из прошлой версии). Выберите уровень, чтобы сменить."
                else SettingsWords.logHelp(saved.logLevel), color = muted, fontSize = 12.sp)
            Text(SettingsWords.LOG_REDACT, color = muted, fontSize = 12.sp)
        }
        if (page == SettingPanel.RECOVERY) Panel {
            SettingHeading("", "Адрес проверки связи",
                "Через него проверяется интернет через выбранный конфиг: после подключения, после смены сети и когда ответов нет.")
            InstrumentField(healthUrl, { healthUrl = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Адрес проверки") },
                singleLine = true, isError = !healthValid,
                supportingText = { Text(if (healthValid) "Небольшой HTTPS-ресурс, доступный через VPN" else "Адрес должен начинаться с https://") })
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
    Surface(color = desktopColors.background, shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, desktopColors.outline), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SelectionContainer(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ProxyLine(SecurityTexts.PROXY_ADDRESS, access.address)
                    ProxyLine(SecurityTexts.PROXY_LOGIN, access.username)
                    ProxyLine(SecurityTexts.PROXY_PASSWORD, access.password)
                }
            }
            InstrumentKey(onClick = { copyToClipboard(access.url()) }) { Text(SecurityTexts.COPY) }
        }
    }
}

@Composable
private fun ProxyLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = muted, fontSize = 13.sp, modifier = Modifier.width(110.dp))
        Text(value, fontSize = 13.sp)
    }
}

@Composable
private fun ProxyPasswordSettings(saved: StoredState, controller: DesktopController) {
    var user by remember(saved.proxyUsername) { mutableStateOf(saved.proxyUsername) }
    var password by remember(saved.proxyPassword) { mutableStateOf(saved.proxyPassword) }
    val clearing = user.isBlank() && password.isEmpty()
    val valid = clearing || (LocalProxyAccess.valid(user.trim()) && LocalProxyAccess.valid(password))
    val changed = user.trim() != saved.proxyUsername || password != saved.proxyPassword
    // S5, as on the phone: applied by itself once both fields are valid, no «Сохранить».
    AutoApply(user + "\u0000" + password, valid, changed) { controller.setProxyCredentials(user, password) }
    SettingHeading("", SettingsWords.PROXY_ACCESS, SettingsWords.PROXY_HELP)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        InstrumentField(user, { user = it.take(64) }, modifier = Modifier.width(220.dp), singleLine = true,
            label = { Text(SettingsWords.LOGIN) }, isError = user.isNotEmpty() && !LocalProxyAccess.valid(user.trim()))
        InstrumentField(password, { password = it.take(64) }, modifier = Modifier.width(220.dp), singleLine = true,
            label = { Text(SettingsWords.PASSWORD) }, isError = password.isNotEmpty() && !LocalProxyAccess.valid(password),
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
    }
    Text(SettingsWords.PROXY_RULES, color = muted, fontSize = 12.sp)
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
                InstrumentField(value, { value = it }, modifier = Modifier.fillMaxWidth().height(170.dp),
                    placeholder = { Text(ImportWords.INPUT_EXAMPLE) })
                if (error.isNotBlank()) Text(error, color = desktopColors.error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            InstrumentAuxKey(
                onClick = { onImport(value.trim(), displayName.trim().ifBlank { null }, forced) },
                enabled = value.isNotBlank(),
            ) { Text(ImportWords.ACTION) }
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
