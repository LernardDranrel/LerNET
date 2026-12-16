package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.type
import app.lernet.engine.RunMode
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.pathReadings

@Composable
internal fun DesktopPage.Inspector(panes: DesktopPaneWidths, dockInspector: Boolean) {
    with(state) {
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
            if (profile == null) contextTitle() else "Свойства профиля",
            profileReadings ?: contextReadings(),
            InspectionActions(
                null,
                onJournal = if (tab == Tab.PROFILES && profile == null) ({ navigate { tab = Tab.DIAGNOSTICS } }) else null,
                onTrace = if (expertControl == null && profile == null && tab != Tab.TRACE) state::openTrace else null,
            ),
            panels.inspectorOpen && !panes.canDockInspector,
            { panels.inspectorOpen = false },
            dockInspector,
            panes.inspector,
        )
    }
}

private fun DesktopPage.contextTitle(): String =
    when (state.tab) {
        Tab.PROFILES -> if (expertControl == null) "Проверка пути" else "Эксперт"
        Tab.ROUTES -> "Область правил"
        Tab.DIAGNOSTICS -> "Текущий сеанс"
        Tab.NETWORK -> "Источник наблюдений"
        Tab.TRACE -> "Проверка пути"
        Tab.SITE -> "Текущий сеанс"
        Tab.SETTINGS -> state.settingContext?.title ?: "Настройки клиента"
    }

private fun DesktopPage.contextReadings(): List<InspectorReading> {
    val vpn = ui.vpnStatus(tunnel)
    return when (state.tab) {
        Tab.ROUTES -> state.shownRoutes
        Tab.SETTINGS -> if (state.settingContext == null) {
            ui.saved.settingEffects(
                ui.localProxy.takeIf { tunnel.status == TunnelStatus.RUNNING }
            ).readings(null)
        } else {
            settingsReadings(vpn)
        }
        Tab.NETWORK -> listOf(
            InspectorReading("Система", "Windows"),
            InspectorReading("Сеанс", expertControl?.title ?: vpn.text)
        )
        else -> pathDetails()
    }
}

private fun DesktopPage.pathDetails(): List<InspectorReading> =
    expertControl?.readings() ?: buildList {
        val runningMember = runningId
        val chosen = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }
        val mode = controller.liveSession.runningMode() ?: controller.modes.effectiveMode(chosen)
        addAll(
            pathReadings(
                ui.waitingForNetwork, null, ui.reachability, ui.tunnelLatencyMs,
                lastEndpoint = ui.inspectorEndpoint(runningMember), proxyMode = mode == RunMode.PROXY
            )
        )
        ui.connectionError?.let { add(InspectorReading("Причина", it.message, LightGuide.problem)) }
    }

private fun DesktopPage.settingsReadings(vpn: VpnStatus) = buildList {
    val chosen = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }
    val full = controller.modes.effectiveMode(chosen) == RunMode.FULL_VPN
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
    addAll(panelDetails())
}

private fun DesktopPage.panelDetails(): List<InspectorReading> = buildList {
    val chosen = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }
    when (state.settingContext) {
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
