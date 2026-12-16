package app.lernet.ui.expert

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.R
import app.lernet.ui.controls.WorkspaceExportDialog
import app.lernet.ui.launchSystemActivity
import app.lernet.ui.nav.LocalAppSnackbar
import kotlinx.coroutines.launch

@Composable
internal fun ExpertRoute(
    simpleActive: Boolean,
    reviewArchive: (Uri) -> Unit,
    navigation: ExpertNavigation,
) {
    val viewModel: ExpertViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val visible = state
    val formMemory = viewModel.formMemory(visible.selectedTemplateId)
    val context = LocalContext.current
    val resources = LocalResources.current
    val appSnackbar = LocalAppSnackbar.current
    val snackbar = remember(appSnackbar) { appSnackbar ?: SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun message(id: Int) {
        scope.launch { snackbar.showSnackbar(resources.getString(id)) }
    }
    fun openVpnSettings() = launchSystemActivity { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
    BindExpertEvents(viewModel, snackbar)
    val start = rememberStartFlow(viewModel, visible, formMemory, simpleActive, ::openVpnSettings)
    val files = rememberArchiveFlow(viewModel, visible, formMemory, reviewArchive, ::message)
    ExpertScreen(
        visible,
        snackbar,
        navigation,
        session = ExpertSessionActions(
            onIntent = { viewModel.onIntent(it, visible) },
            onStart = start.request,
            onExport = files.export,
            onAndroidSettings = { if (!openVpnSettings()) message(R.string.expert_settings_missing) },
            permissionDenied = start.denied,
            onImport = files.import,
        ),
        edits = viewModel.actionsFor(visible),
        formMemory = formMemory,
    )
}

@Composable
private fun BindExpertEvents(viewModel: ExpertViewModel, snackbar: SnackbarHostState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel) { viewModel.messages.collect { snackbar.showSnackbar(it) } }
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshEnvironment()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

private class StartAction(val denied: Boolean, val request: () -> Unit)

@Composable
private fun rememberStartFlow(
    viewModel: ExpertViewModel,
    visible: ExpertUiState,
    formMemory: ExpertFormMemory,
    simpleActive: Boolean,
    openVpnSettings: () -> Boolean,
): StartAction {
    val context = LocalContext.current
    var switchPrompt by formMemory.rememberField<ExpertStartRequest?> { null }
    var keepVpn by formMemory.rememberField { false }
    var pendingStart by formMemory.rememberField<ExpertStartRequest.Approval?> { null }
    fun completeStart(granted: Boolean) {
        val approval = pendingStart
        pendingStart = null
        if (granted) viewModel.start(approval)
    }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        permissionDenied = result.resultCode != Activity.RESULT_OK
        completeStart(!permissionDenied)
    }
    fun launchPermission() {
        if (viewModel.refreshEnvironment().vpn.startBlock != null) {
            permissionDenied = true
            return
        }
        try {
            val prepare = VpnService.prepare(context)
            if (prepare == null) completeStart(true) else permission.launch(prepare)
        } catch (_: ActivityNotFoundException) {
            permissionDenied = true
        } catch (_: SecurityException) {
            permissionDenied = true
        }
    }

    val prepareStart: (ExpertStartRequest) -> Unit = { request ->
        val approval = request.confirm(keepVpn)
        if (approval == null || pendingStart != null) {
            viewModel.start(null)
        } else {
            pendingStart = approval
            permissionDenied = false
            launchPermission()
            if (permissionDenied) completeStart(false)
        }
    }
    switchPrompt?.let { request ->
        ExpertStartDialog(
            request,
            visible,
            simpleActive,
            keepVpn,
            { keepVpn = it },
            actions = ExpertStartActions(
                dismiss = {
                    request.dismiss()
                    switchPrompt = null
                },
                start = {
                    switchPrompt = null
                    prepareStart(request)
                },
                openSettings = openVpnSettings,
                retry = { viewModel.refreshEnvironment() },
            ),
        )
    }
    return StartAction(permissionDenied) {
        if (pendingStart == null && switchPrompt == null) {
            viewModel.refreshEnvironment()
            keepVpn = false
            switchPrompt = viewModel.captureStart(visible)
        }
    }
}

private class ArchiveActions(val import: () -> Unit, val export: () -> Unit)

@Composable
private fun rememberArchiveFlow(
    viewModel: ExpertViewModel,
    visible: ExpertUiState,
    formMemory: ExpertFormMemory,
    reviewArchive: (Uri) -> Unit,
    message: (Int) -> Unit,
): ArchiveActions {
    var exportPrompt by formMemory.rememberField<ExpertExportOffer?> { null }
    val export = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        viewModel.finishExport(uri)
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(reviewArchive)
    }
    exportPrompt?.let { offer ->
        WorkspaceExportDialog(offer.contents, { exportPrompt = null }) { options ->
            exportPrompt = null
            if (!offer.matches(visible)) {
                message(R.string.expert_archive_stale)
            } else if (!viewModel.beginExport(ExpertArchiveApproval(offer, options.subscriptions)) {
                    launchSystemActivity { export.launch("LerNET-network-workspace.json") }
                }
            ) {
                message(R.string.expert_picker_missing)
            }
        }
    }
    return ArchiveActions(
        import = { if (!launchSystemActivity { import.launch(arrayOf("*/*")) }) message(R.string.expert_picker_missing) },
        export = { exportPrompt = ExpertExportOffer(visible) },
    )
}

private fun ExpertViewModel.actionsFor(visible: ExpertUiState): ExpertWorkspaceEdits {
    val templateId = visible.selectedTemplateId
    return ExpertWorkspaceEdits(
        onSaveExternal = this::saveExternalExit,
        onSaveHealth = { before, after -> saveHealthSettings(templateId, before, after) },
        onSaveDns = { before, after -> saveDnsSettings(templateId, before, after) },
        onSaveDraft = { before, after -> saveDraft(templateId, before, after) },
        onTemplateChange = { changeTemplate(visible, it) },
        onCopyProfile = this::copyProfile,
        onRenameFolder = this::renameFolder,
        onDeleteFolder = this::deleteFolder,
        onRefreshSubscription = this::refreshSubscription,
    )
}
