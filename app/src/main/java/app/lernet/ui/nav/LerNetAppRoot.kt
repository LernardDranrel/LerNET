package app.lernet.ui.nav

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.lernet.R
import app.lernet.log.rememberJournalExport
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.SubscriptionReviewHost
import app.lernet.ui.expert.ExpertSection
import app.lernet.ui.home.HomeActivationDialogs
import app.lernet.ui.home.HomeIntent
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.home.LibraryOpening
import app.lernet.ui.motion.rememberSystemMotionReduced
import app.lernet.ui.settings.AndroidUpdatePrompt

@Composable
fun LerNetAppRoot(openExits: Boolean = false, handled: () -> Unit = {}) {
    val homeViewModel: HomeViewModel = hiltViewModel()
    val homeState by homeViewModel.state.collectAsStateWithLifecycle()
    ObserveVpnPermission(homeViewModel)
    ReportDrawnWhen { !homeState.loading || homeState.libraryIssue != null }
    if (homeState.loading) {
        InstrumentAppearance(homeState.settings.interfaceScale, true) {
            LibraryOpening(homeState.libraryIssue, homeViewModel::retryLibrary, recovery = homeViewModel.recovery)
        }
        return
    }
    val navController = rememberNavController()
    val entry by navController.currentBackStackEntryAsState()
    val visits = rememberWorkspaceVisits(navController, entry)
    val expert = rememberExpertPane(entry, visits, openExits, handled)
    val drawer = rememberWorkspaceDrawer(expert.control)
    val workspace = AppWorkspace(homeViewModel, homeState, navController, entry, visits, expert, drawer)
    workspace.ObserveMessages()
    val saveJournal = rememberJournalExport { homeViewModel.onIntent(HomeIntent.DismissLastLogs) }
    val systemReduced = rememberSystemMotionReduced()
    InstrumentAppearance(homeState.settings.interfaceScale, homeState.settings.reduceMotion || systemReduced) {
        workspace.UpdatePrompt()
        visits.Confirmation()
        val archives = workspace.rememberArchives()
        val shareLogs: () -> Unit = { saveJournal(false) }
        var crashDeferred by rememberSaveable { mutableStateOf(false) }
        val acknowledgeCrash = { homeViewModel.onIntent(HomeIntent.DismissLastLogs) }
        PendingCrashDialog(
            visible = homeState.offerLastLogs && !crashDeferred,
            onSave = { saveJournal(true) },
            onClose = acknowledgeCrash,
            onDismissRequest = { crashDeferred = true },
        )
        HomeActivationDialogs(homeState, homeViewModel::onIntent)
        SubscriptionReviewHost(homeViewModel.subscriptionApproval)
        workspace.WorkspaceLibrary(archives) {
            workspace.WorkspaceChrome(archives, shareLogs, showCrashBanner = homeState.offerLastLogs && crashDeferred)
        }
        homeState.libraryIssue?.let {
            LibraryOpening(it, homeViewModel::retryLibrary, overlay = true, recovery = homeViewModel.recovery)
        }
    }
}

@Composable
private fun AppWorkspace.UpdatePrompt() {
    val atPanel = route == Dest.Home.route || route == Dest.Expert.route && expert.section == ExpertSection.OVERVIEW
    AndroidUpdatePrompt(
        available = atPanel && drawer.state.isClosed && !drawer.headingToLibrary && LocalWindowInfo.current.isWindowFocused,
    )
}

@Composable
internal fun PendingCrashDialog(
    visible: Boolean,
    onSave: () -> Unit,
    onClose: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    if (!visible) return
    InstrumentDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.crash_title)) },
        scroll = rememberScrollState(),
        text = { Text(stringResource(R.string.crash_body)) },
        confirmButton = {
            InstrumentActions(
                listOf(
                    InstrumentAction(stringResource(R.string.share_last_log), onSave, tag = "crash_save", primary = true),
                    InstrumentAction(stringResource(R.string.dismiss_crash), onClose, tag = "crash_dismiss"),
                )
            )
        },
    )
}
