package app.lernet.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.expert.ExpertSection
import app.lernet.ui.expert.ExpertViewModel
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.HomeViewModel
import app.lernet.vpn.expert.ExpertVpnSession

/** The page that is visible now. A visit belongs to this back-stack entry and still has to pass its draft check. */
internal class AppWorkspace(
    val homeViewModel: HomeViewModel,
    val homeState: HomeUiState,
    val navController: NavHostController,
    val entry: NavBackStackEntry?,
    val visits: WorkspaceVisits,
    val expert: ExpertPane,
    val drawer: WorkspaceDrawer,
) {
    val route = entry?.destination?.route
    val secondary = route != null && route != Dest.Home.route && route != Dest.Expert.route
    val showSections = !expert.mode && homeState.profiles.isNotEmpty()

    fun openAppPage(route: String) {
        drawer.close()
        visits.open(route)
    }

    fun addConfig() {
        val destination = homeState.groups.firstOrNull {
            it.id == homeState.settings.selectedFolderId && it.subscriptionUrl == null
        }?.id
            ?: homeState.groups.singleOrNull { it.subscriptionUrl == null }?.id
        navController.navigate(Dest.Import.of(destination))
    }
}

internal class ExpertPane(
    val mode: Boolean,
    val runtime: ExpertRuntimeState?,
    val reserved: Boolean,
    val control: ExpertControl?,
    private val currentMode: State<Boolean>,
    section: MutableState<ExpertSection>,
) {
    var section by section
    fun isExpert() = currentMode.value
}

@Composable
internal fun rememberExpertPane(
    entry: NavBackStackEntry?,
    visits: WorkspaceVisits,
    openExits: Boolean,
    handled: () -> Unit,
): ExpertPane {
    var expertContext by rememberSaveable { mutableStateOf(false) }
    val expertMode = when (entry?.destination?.route) {
        Dest.Expert.route -> true
        Dest.Home.route -> false
        else -> expertContext
    }
    // Secondary pages retain their originating mode. Switching tabs preserves the last expert section.
    val section = rememberSaveable { mutableStateOf(ExpertSection.OVERVIEW) }
    val expertViewModel: ExpertViewModel = hiltViewModel()
    val expertState by expertViewModel.state.collectAsStateWithLifecycle()
    val reserved by ExpertVpnSession.ownership.collectAsStateWithLifecycle()
    val runtime = expertState.runtime
    val control = ExpertPult.controlStatus(runtime, reserved)?.let { status ->
        ExpertControl(status, runtime?.networkRecovering == true && runtime.networkReason != null, runtime?.appliedRevision) {
            visits.open(Dest.Expert.route) { section.value = ExpertSection.OVERVIEW }
        }
    }
    LaunchedEffect(openExits, entry != null) {
        if (openExits && entry != null) {
            visits.open(Dest.Expert.route) { section.value = ExpertSection.EXITS }
            handled()
        }
    }
    LaunchedEffect(expertMode) { expertContext = expertMode }
    return ExpertPane(expertMode, runtime, reserved, control, rememberUpdatedState(expertMode), section)
}
