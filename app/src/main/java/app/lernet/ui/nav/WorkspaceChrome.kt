package app.lernet.ui.nav

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.expert.ExpertBottomMenu
import app.lernet.ui.home.selectedPathEvidence

@Composable
internal fun AppWorkspace.WorkspaceChrome(
    archives: WorkspaceArchives,
    shareLogs: () -> Unit,
    showCrashBanner: Boolean,
) {
    val snapshot = homeState.snapshot
    val control = expert.control
    val showExpert = control != null || expert.mode && snapshot.vpnStatus == VpnStatus.OFF
    val readings = inspectorReadings(showExpert)
    SessionInspectorDrawer(
        if (showExpert) "Эксперт" else "Проверка пути", readings,
        if (showExpert) ({ openAppPage(Dest.Network.route) }) else null,
        onJournal = { openAppPage(Dest.Diag.route) },
        onTrace = if (!showExpert && homeState.activeProfile != null) ({ openAppPage(Dest.Trace.route) }) else null
    ) {
        val status = stripStatus(snapshot, homeState.activeProfile?.name, expert.runtime, expert.reserved)
        CompositionLocalProvider(LocalWorkspaceStatus provides status) {
            WorkspaceFrame(
                secondary, showSections || (secondary && expert.mode),
                header = { PageHeader() },
                footer = { PageFooter() },
            ) {
                CompositionLocalProvider(LocalAppSnackbar provides drawer.snackbar) {
                    AppNavHost(archives, shareLogs, showCrashBanner)
                }
                // Expert presents the same queue above its own bottom menu.
                if (route != Dest.Expert.route) {
                    InstrumentMessages(
                        hostState = drawer.snackbar,
                        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppWorkspace.PageHeader() {
    WorkspaceToolbar(
        expert.mode,
        drawer::openLibrary,
        if (expert.mode || !showSections) ({ openAppPage(Dest.Diag.route) }) else null,
        { openAppPage(Dest.Settings.route) },
        { openAppPage(Dest.Home.route) },
        { openAppPage(Dest.Expert.route) },
    )
}

@Composable
private fun AppWorkspace.PageFooter() {
    if (showSections) entry?.let { VpnSections(navController, it, homeState, visits) }
    if (secondary && expert.mode) {
        ExpertBottomMenu(expert.section) { section ->
            visits.open(Dest.Expert.route) { expert.section = section }
        }
    }
}

private fun AppWorkspace.inspectorReadings(showExpert: Boolean): List<InspectorReading> {
    if (!showExpert) return homeState.selectedPathEvidence().readings(homeState.snapshot.waitingForNetwork)
    return buildList {
        val control = expert.control
        if (control == null) add(InspectorReading("Сеанс", "Эксперт выключен")) else addAll(control.readings())
        add(InspectorReading("Библиотека", "${homeState.profiles.size} конфигов"))
    }
}
