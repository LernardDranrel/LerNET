package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.edgeLink

@Composable
internal fun ApplicationScope.DesktopTray(frame: DesktopAppFrame, icon: TrayPainter) {
    with(frame.session) {
        val ui = frame.ui
        val chrome = frame.chrome
        val expertOwns = frame.expertOwns
        val tray = frame.tray
        val expertUi = frame.expertUi
        val link = when (tray.phase) {
            null, ExpertPhase.STOPPED -> ui.vpnStatus(frame.tunnel).edgeLink
            ExpertPhase.STOPPING -> EdgeLink.INACTIVE
            ExpertPhase.STARTING -> EdgeLink.CHECKING
            ExpertPhase.FAILED -> EdgeLink.LOST
            else -> requireNotNull(expertUi).let { it.tunnelHealth.edgeLink(it.networkReason != null) }
        }
        DesktopQuickAccess(
            ui,
            controller,
            DesktopQuickReading(chrome.tooltip, expert = expertOwns, link = link),
            quick,
            { quick = true },
            { quick = false },
            showExits,
        )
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
                        executeTrayAction(frame)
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
}

private fun DesktopWindowSession.executeTrayAction(frame: DesktopAppFrame) {
    val tray = frame.tray
    val action = tray.action
    val expertOwns = frame.expertOwns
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
