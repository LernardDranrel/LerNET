package app.lernet.ui.nav

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.LerNetApp
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.settings.SettingField
import app.lernet.ui.settings.SettingsWriteNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class WorkspaceDrawer(
    val state: DrawerState,
    private val scope: CoroutineScope,
    choosingSource: MutableState<Boolean>,
) {
    var choosingSource by choosingSource
    var dragging by mutableStateOf(false)
    val snackbar = SnackbarHostState()
    val librarySnackbar = SnackbarHostState()
    val headingToLibrary get() = state.targetValue == DrawerValue.Open
    val messages get() = if (headingToLibrary) librarySnackbar else snackbar

    fun openLibrary() = open(source = false)
    fun chooseSource() = open(source = true)

    private fun open(source: Boolean) {
        choosingSource = source
        scope.launch { state.open() }
    }

    fun close() {
        scope.launch { state.close() }
    }
}

@Composable
internal fun rememberWorkspaceDrawer(control: ExpertControl?): WorkspaceDrawer {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    DismissInputOnDrawerOpen(drawerState)
    val scope = rememberCoroutineScope()
    val choosingSource = rememberSaveable { mutableStateOf(false) }
    val drawer = remember(drawerState) { WorkspaceDrawer(drawerState, scope, choosingSource) }
    LaunchedEffect(drawerState.currentValue, drawerState.targetValue, control != null) {
        if (control != null || drawerState.isClosed && !drawer.headingToLibrary) drawer.choosingSource = false
    }
    return drawer
}

@Composable
internal fun AppWorkspace.ObserveMessages() {
    val writer = (LocalContext.current.applicationContext as? LerNetApp)?.settingsWriter
    if (writer != null) {
        val writes by writer.status.collectAsStateWithLifecycle()
        val issue = writes.issues.lastOrNull()
        val inline = route == Dest.Settings.route || (route == Dest.Apps.route && issue?.field == SettingField.APPS)
        SettingsWriteNotice(issue, inline && !drawer.headingToLibrary, drawer.messages) { openAppPage(Dest.Settings.route) }
    }
    LaunchedEffect(homeViewModel, drawer) {
        homeViewModel.transferMessages.collect { drawer.messages.showSnackbar(it) }
    }
}
