package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowState
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.text.UserText

internal class WindowNavigation(
    val visible: MutableState<Boolean>,
    val networkWindowOpen: MutableState<Boolean>,
    val windowRequest: MutableState<Int>,
    val expertTab: MutableState<Boolean>,
    val homeRequest: MutableState<Int>,
    val expertHomeRequested: MutableState<Boolean>,
    val expertExitsRequested: MutableState<Boolean>,
    val quick: MutableState<Boolean>,
    val expertStartRequest: MutableState<WindowsExpertRequest?>,
)

@Composable
internal fun rememberWindowSession(
    controller: DesktopController,
    expert: DesktopExpertController?,
    startupCheck: (() -> Unit)?,
    autostart: Boolean,
    startupFallbackMessage: String?,
    closeController: DesktopSessionClose,
    exitApplication: () -> Unit,
): DesktopWindowSession {
    val navigation = WindowNavigation(
        visible = remember {
            mutableStateOf(!autostart || startupFallbackMessage != null || controller.state.value.resumeWarning != null)
        },
        networkWindowOpen = remember { mutableStateOf(false) },
        windowRequest = remember { mutableIntStateOf(0) },
        expertTab = rememberSaveable { mutableStateOf(false) },
        homeRequest = remember { mutableIntStateOf(0) },
        expertHomeRequested = remember { mutableStateOf(false) },
        expertExitsRequested = remember { mutableStateOf(false) },
        quick = remember { mutableStateOf(false) },
        expertStartRequest = remember { mutableStateOf<WindowsExpertRequest?>(null) },
    )
    return DesktopWindowSession(
        controller, expert, startupCheck, closeController, exitApplication,
        DesktopWindowSize.MAIN.rememberState(), navigation, remember { DesktopShelfView() },
    )
}

internal class DesktopWindowSession(
    val controller: DesktopController,
    val expert: DesktopExpertController?,
    val startupCheck: (() -> Unit)?,
    val closeController: DesktopSessionClose,
    val exitApplication: () -> Unit,
    val windowState: WindowState,
    navigation: WindowNavigation,
    val shelfView: DesktopShelfView,
) {
    var visible by navigation.visible
    var networkWindowOpen by navigation.networkWindowOpen
    var windowRequest by navigation.windowRequest
    var expertTab by navigation.expertTab
    var homeRequest by navigation.homeRequest
    var expertHomeRequested by navigation.expertHomeRequested
    var expertExitsRequested by navigation.expertExitsRequested
    var quick by navigation.quick
    var expertStartRequest by navigation.expertStartRequest

    val openMainWindow = {
        visible = true
        windowState.isMinimized = false
        windowRequest++
        Unit
    }
    val showExits = {
        quick = false
        openMainWindow()
        expertTab = true
        expertExitsRequested = true
    }

    fun elevate(report: (String) -> Unit = controller::showMessage) {
        WindowsElevation.relaunchAsAdministrator()
            .onSuccess {
                closeController()
                exitApplication()
            }
            .onFailure { report(UserText.of(it, "Не удалось запросить права администратора")) }
    }
}

internal class DesktopAppFrame(
    val session: DesktopWindowSession,
    val ui: DesktopUiState,
    val tunnel: TunnelSnapshot,
    val expertUi: ExpertUiState?,
    val reserved: Boolean,
    val startOffer: WindowsSelection?,
) {
    val tray = TrayCommand(expertUi, reserved, ui, tunnel)
    val chrome = trayChrome(
        tray.phase,
        expertUi?.tunnelHealth,
        ui.vpnStatus(tunnel),
        waitingForNetwork = expertUi?.waitingForNetwork == true,
    )
    val expertOwns = tray.control != null
    val reducedMotion = ui.saved.reduceMotion || expertUi?.reducedMotion == true
}
