package app.lernet.ui.expert

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.R
import app.lernet.config.model.FolderRemoval
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.outputReading
import app.lernet.engine.policy.tunnelHealth
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.TrafficUnits
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.DirectFamilyPanel
import app.lernet.ui.controls.ExpertActionJournal
import app.lernet.ui.controls.ExpertConnectionConsole
import app.lernet.ui.controls.ExpertConsoleSource
import app.lernet.ui.controls.ExpertFrameSpec
import app.lernet.ui.controls.ExpertFramedBox
import app.lernet.ui.controls.ExpertTemplatePicker
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCheckLine
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.ReadingKey
import app.lernet.ui.controls.TemplateAction
import app.lernet.ui.controls.WorkspaceExportDialog
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.launchSystemActivity
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.nav.LocalAppSnackbar
import app.lernet.ui.nav.LocalOpenInspector
import app.lernet.ui.nav.WorkspaceToolbar
import app.lernet.ui.routes.branchRuleCondition
import app.lernet.ui.routes.branchRuleTitle
import app.lernet.vpn.expert.AndroidVpnUse
import kotlinx.coroutines.launch

internal enum class ExpertSection(val label: Int, val short: Int = label) {
    OVERVIEW(R.string.expert_section_overview),
    SCHEMA(R.string.expert_section_schema, R.string.expert_section_schema_short),
    SIMULATION(R.string.expert_section_simulation, R.string.expert_section_simulation_short),
    EXITS(R.string.expert_section_exits),
    JOURNAL(R.string.expert_section_journal),
    SAFETY(R.string.expert_section_safety),
}

@Composable
internal fun ExpertStartDialog(
    request: ExpertStartRequest,
    visible: ExpertUiState,
    simpleActive: Boolean,
    keepVpn: Boolean,
    chooseVpn: (Boolean) -> Unit,
    dismiss: () -> Unit,
    start: () -> Unit,
    openSettings: () -> Boolean,
    retry: () -> Unit,
) {
    val handover = request.handover
    val current = request.matches(visible)
    val vpn = visible.environment?.vpn
    val occupied = vpn == AndroidVpnUse.OTHER
    var unavailable by remember(request, occupied) { mutableStateOf(false) }
    InstrumentDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (occupied) R.string.expert_vpn_settings_action else R.string.expert_start_confirm_title)) },
        scroll = rememberScrollState(), viewport = Modifier.testTag("expert_start_body"),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!current) {
                    Text(stringResource(R.string.expert_start_changed), color = MaterialTheme.colorScheme.error)
                } else if (vpn?.startBlock != null) {
                    Text(stringResource(vpn.startBlock))
                    if (unavailable) Text(stringResource(R.string.expert_settings_missing), color = MaterialTheme.colorScheme.error)
                } else {
                    request.templateName?.let {
                        Text(
                            stringResource(R.string.expert_start_template, it),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(stringResource(R.string.expert_start_confirm_body))
                    handover?.let { selected ->
                        InstrumentCheckLine(
                            stringResource(R.string.expert_keep_vpn_option, selected.name), keepVpn,
                            modifier = Modifier.testTag("expert_start_keep"), change = chooseVpn,
                        )
                        Text(stringResource(if (keepVpn) R.string.expert_keep_vpn_body else R.string.expert_direct_switch_body))
                    }
                    if (simpleActive && handover == null) Text(stringResource(R.string.expert_switch_body))
                }
                if (current && vpn?.startBlock == null) ExpertHint(R.string.expert_start_environment_limit)
            }
        },
        confirmButton = {
            if (current && vpn == AndroidVpnUse.UNKNOWN) {
                InstrumentCommand(retry, Modifier.testTag("expert_start_retry")) {
                    Text(stringResource(R.string.expert_vpn_retry))
                }
            } else if (current && occupied) {
                InstrumentCommand({ unavailable = !openSettings() }, Modifier.testTag("expert_start_settings")) {
                    Text(stringResource(R.string.expert_vpn_settings_action))
                }
            } else {
                InstrumentCommand(start, Modifier.testTag("expert_start_accept"), enabled = current) {
                    Text(stringResource(if (handover != null && keepVpn) R.string.expert_start_with_vpn else R.string.expert_start_action))
                }
            }
        },
        dismissButton = {
            InstrumentAuxKey(dismiss, Modifier.testTag("expert_start_cancel")) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun ExpertRoute(
    onVpn: () -> Unit,
    simpleActive: Boolean,
    reviewArchive: (Uri) -> Unit,
    section: ExpertSection,
    onSectionChange: (ExpertSection) -> Unit,
    onOpenDrawer: () -> Unit,
    onSettings: () -> Unit = {},
    onOpenDiag: () -> Unit = {},
    onNetwork: () -> Unit = {},
) {
    val viewModel: ExpertViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val visible = state
    val templateId = visible.selectedTemplateId
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val appSnackbar = LocalAppSnackbar.current
    val snackbar = remember(appSnackbar) { appSnackbar ?: SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun message(id: Int) {
        scope.launch { snackbar.showSnackbar(resources.getString(id)) }
    }
    fun openVpnSettings() = launchSystemActivity { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
    val formMemory = viewModel.formMemory(templateId)
    var switchPrompt by formMemory.rememberField<ExpertStartRequest?> { null }
    var keepVpn by formMemory.rememberField { false }
    var pendingStart by formMemory.rememberField<ExpertStartRequest.Approval?> { null }
    fun completeStart(granted: Boolean) {
        val approval = pendingStart
        pendingStart = null
        if (granted) viewModel.start(approval)
    }
    var exportPrompt by formMemory.rememberField<ExpertExportOffer?> { null }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        permissionDenied = result.resultCode != Activity.RESULT_OK
        completeStart(!permissionDenied)
    }
    val prepareStart: (ExpertStartRequest) -> Unit = { request ->
        val approval = request.confirm(keepVpn)
        if (approval == null || pendingStart != null) {
            viewModel.start(null)
        } else {
            pendingStart = approval
            permissionDenied = false
            try {
                if (viewModel.refreshEnvironment().vpn.startBlock != null) {
                    permissionDenied = true
                } else {
                    val prepare = VpnService.prepare(context)
                    if (prepare == null) completeStart(true) else permission.launch(prepare)
                }
            } catch (_: ActivityNotFoundException) {
                permissionDenied = true
            } catch (_: SecurityException) {
                permissionDenied = true
            }
            if (permissionDenied) completeStart(false)
        }
    }
    val export = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        viewModel.finishExport(uri)
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(reviewArchive)
    }
    LaunchedEffect(viewModel) { viewModel.messages.collect { snackbar.showSnackbar(it) } }
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshEnvironment()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    switchPrompt?.let { request ->
        ExpertStartDialog(
            request, visible, simpleActive, keepVpn, { keepVpn = it },
            dismiss = {
                request.dismiss()
                switchPrompt = null
            },
            start = {
                switchPrompt = null
                prepareStart(request)
            },
            openSettings = ::openVpnSettings,
            retry = { viewModel.refreshEnvironment() },
        )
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

    ExpertScreen(
        visible, snackbar, onVpn, onIntent = { viewModel.onIntent(it, visible) },
        onStart = {
            if (pendingStart == null && switchPrompt == null) {
                viewModel.refreshEnvironment()
                keepVpn = false
                switchPrompt = viewModel.captureStart(state)
            }
        },
        onExport = { exportPrompt = ExpertExportOffer(visible) },
        onAndroidSettings = { if (!openVpnSettings()) message(R.string.expert_settings_missing) },
        permissionDenied = permissionDenied,
        onImport = {
            if (!launchSystemActivity { import.launch(arrayOf("*/*")) }) message(R.string.expert_picker_missing)
        },
        onSaveExternal = viewModel::saveExternalExit,
        onSaveHealth = { before, after -> viewModel.saveHealthSettings(templateId, before, after) },
        onSaveDns = { before, after -> viewModel.saveDnsSettings(templateId, before, after) },
        onSaveDraft = { before, after -> viewModel.saveDraft(templateId, before, after) },
        onTemplateChange = { viewModel.changeTemplate(visible, it) },
        onCopyProfile = viewModel::copyProfile,
        onRenameFolder = viewModel::renameFolder,
        onDeleteFolder = viewModel::deleteFolder,
        onRefreshSubscription = viewModel::refreshSubscription,
        formMemory = formMemory,
        selectedSection = section, onSectionChange = onSectionChange, onOpenDrawer = onOpenDrawer,
        onSettings = onSettings,
        onOpenDiag = onOpenDiag,
        onNetwork = onNetwork,
        frameAnimateIn = true,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpertScreen(
    state: ExpertUiState,
    snackbar: SnackbarHostState,
    onVpn: () -> Unit,
    onIntent: (ExpertIntent) -> Unit,
    onStart: () -> Unit,
    onExport: () -> Unit,
    onAndroidSettings: () -> Unit,
    permissionDenied: Boolean,
    onImport: () -> Unit = {},
    onSaveExternal: (suspend (ExternalExitRequest, TransferProfile?) -> String?)? = null,
    onSaveHealth: (suspend (PolicyHealthSettings, PolicyHealthSettings) -> String?)? = null,
    onSaveDns: (suspend (PolicyDnsSettings, PolicyDnsSettings) -> String?)? = null,
    onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)? = null,
    onCopyProfile: (suspend (String) -> String)? = null,
    onRenameFolder: (suspend (String, String) -> Unit)? = null,
    onDeleteFolder: (suspend (FolderRemoval) -> String?)? = null,
    onRefreshSubscription: (suspend (String) -> String)? = null,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    selectedSection: ExpertSection? = null,
    onSectionChange: ((ExpertSection) -> Unit)? = null,
    onOpenDrawer: () -> Unit = {},
    onSettings: () -> Unit = {},
    onOpenDiag: () -> Unit = {},
    onNetwork: () -> Unit = {},
    frameAnimateIn: Boolean = false,
    onTemplateChange: (suspend (TemplateAction) -> String?)? = null,
) {
    var localSection by rememberSaveable { mutableStateOf(ExpertSection.OVERVIEW) }
    val section = selectedSection ?: localSection
    val denial = state.environment?.vpn?.startBlock ?: R.string.expert_permission_denied
    fun selectSection(value: ExpertSection) {
        if (onSectionChange != null) onSectionChange(value) else localSection = value
    }
    var requestedDeviceRule by rememberSaveable(state.selectedTemplateId) { mutableStateOf<String?>(null) }
    var archiveMenu by remember { mutableStateOf(false) }
    var simulationConnection by formMemory.rememberField<ExpertConnectionObservation?>(
        state.selectedTemplateId,
        state.runtime?.historyChange
    ) { null }
    var simulationRequest by formMemory.rememberField(state.selectedTemplateId) { 0L }
    var historicalPath by formMemory.rememberField(state.selectedTemplateId) { false }
    fun inspectConnection(connection: ExpertConnectionObservation?, historical: Boolean) {
        simulationConnection = connection?.copy(inspection = null)
        historicalPath = historical
        simulationRequest++
        selectSection(ExpertSection.SIMULATION)
    }
    val sectionStates = key(state.selectedTemplateId) { rememberSaveableStateHolder() }
    var dnsEditor by formMemory.rememberField<PolicyDnsSettings?>(state.selectedTemplateId) { null }
    var healthEditor by formMemory.rememberField<PolicyHealthSettings?>(state.selectedTemplateId) { null }
    val reduced = rememberReduceMotion()
    // «Защита и DNS» opens from ⋮ and is not in the bottom menu: Back returns to the pult.
    BackHandler(enabled = section == ExpertSection.SAFETY) { selectSection(ExpertSection.OVERVIEW) }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            WorkspaceToolbar(true, onOpenDrawer, onOpenDiag, onSettings, onVpn, {}) { compactInspector ->
                val inspector = LocalOpenInspector.current
                Box {
                    InstrumentIconKey(onClick = { archiveMenu = true }, Modifier.size(44.dp).testTag("expert_more")) {
                        Icon(LerNetSymbols.more(), contentDescription = stringResource(R.string.expert_more))
                    }
                    InstrumentMenu(archiveMenu, onDismissRequest = { archiveMenu = false }) {
                        if (compactInspector && inspector != null) {
                            InstrumentMenuItem(
                                text = { Text("Сведения о сеансе") },
                                onClick = {
                                    archiveMenu = false
                                    inspector()
                                },
                            )
                        }
                        InstrumentMenuItem(
                            text = { Text(stringResource(R.string.cd_diag)) },
                            onClick = {
                                archiveMenu = false
                                onOpenDiag()
                            },
                            modifier = Modifier.testTag("expert_diag"),
                        )
                        InstrumentMenuItem(
                            text = { Text(stringResource(R.string.expert_section_safety)) },
                            onClick = {
                                archiveMenu = false
                                selectSection(ExpertSection.SAFETY)
                            },
                            modifier = Modifier.testTag("expert_menu_safety"),
                        )
                        InstrumentMenuItem(
                            text = { Text(stringResource(R.string.expert_menu_network)) },
                            onClick = {
                                archiveMenu = false
                                onNetwork()
                            },
                            modifier = Modifier.testTag("expert_menu_network"),
                        )
                        HorizontalDivider()
                        InstrumentMenuItem(
                            text = { Text(stringResource(R.string.expert_import)) },
                            enabled = state.inventory != null && state.storageError == null,
                            modifier = Modifier.testTag("expert_menu_import"),
                            onClick = {
                                archiveMenu = false
                                onImport()
                            },
                        )
                        InstrumentMenuItem(
                            text = { Text(stringResource(R.string.expert_export)) },
                            enabled = state.inventory != null && state.storageError == null && state.runtime != null,
                            modifier = Modifier.testTag("expert_menu_export"),
                            onClick = {
                                archiveMenu = false
                                onExport()
                            },
                        )
                    }
                }
            }
        },
        snackbarHost = { InstrumentMessages(snackbar) },
        bottomBar = { ExpertBottomMenu(section, ::selectSection) },
    ) { padding ->
        val runtime = state.runtime
        val bundle = state.inventory
        if (runtime == null || bundle == null) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.storageError == null) CircularProgressIndicator()
                Text(state.storageError ?: stringResource(R.string.expert_loading))
            }
        } else {
            val content: @Composable (ExpertSection) -> Unit = { visible ->
                if (visible == ExpertSection.SCHEMA) {
                    Column(
                        Modifier.fillMaxSize().padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.storageError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
                        }
                        if (permissionDenied) {
                            Text(
                                stringResource(denial),
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                        key(state.selectedTemplateId) {
                            ExpertSchema(
                                state, onIntent, Modifier.weight(1f), onSaveDraft, requestedDeviceRule, formMemory,
                                onPathCheck = { selectSection(ExpertSection.SIMULATION) },
                                onRuleOpened = { requestedDeviceRule = null },
                            )
                        }
                    }
                } else if (visible == ExpertSection.OVERVIEW) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (permissionDenied) {
                            Text(stringResource(denial), color = MaterialTheme.colorScheme.error)
                        }
                        ExpertTemplatePicker(
                            choices = remember(state.templates) { state.templates.map { it.id to it.name } },
                            selectedId = state.selectedTemplateId,
                            enabled = onTemplateChange != null &&
                                state.storageError == null &&
                                !runtime.applying &&
                                runtime.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING),
                            onChange = { action -> onTemplateChange?.invoke(action) },
                            protectedId = state.appliedTemplateId, catalog = state.templates,
                        )
                        ExpertTemplateState(state, onIntent) { selectSection(ExpertSection.SCHEMA) }
                        ExpertStatus(state, onIntent, onStart, reduced) {
                            sectionStates.removeState(ExpertSection.EXITS)
                            selectSection(ExpertSection.EXITS)
                        }
                        ExpertTiles(runtime, state, bundle.profiles.size) { next ->
                            if (next == ExpertSection.EXITS) sectionStates.removeState(ExpertSection.EXITS)
                            selectSection(next)
                        }
                        DeviceRuleOverview(
                            runtime.draft, bundle, runtime.hasDraftChanges,
                            runtime.appliedPolicy != null && runtime.appliedPolicy != runtime.saved
                        ) { id ->
                            requestedDeviceRule = id
                            selectSection(ExpertSection.SCHEMA)
                        }
                        ExpertPultSettings(
                            policy = runtime.draft,
                            onOpenDns = { dnsEditor = runtime.draft.dns },
                            onOpenHealth = { healthEditor = runtime.draft.health },
                            dnsEnabled = onSaveDns != null,
                            healthEnabled = onSaveHealth != null,
                        )
                    }
                } else if (visible == ExpertSection.EXITS) {
                    ExpertExits(
                        runtime, bundle, onIntent, onSaveExternal, onSaveDraft, formMemory,
                        onCopyProfile, onRenameFolder, onDeleteFolder, onRefreshSubscription,
                        openLibrary = onOpenDrawer, onSimulate = ::inspectConnection,
                    ) {
                        state.storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (permissionDenied) {
                            Text(
                                stringResource(denial),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                } else if (visible == ExpertSection.JOURNAL) {
                    // Audit X2 (mockup m6): one switch «Соединения · N | Действия LerNET · N», each list in full.
                    var actions by rememberSaveable { mutableStateOf(false) }
                    Column(Modifier.fillMaxSize()) {
                        ExpertEventsSwitch(runtime, actions) { actions = it }
                        Box(Modifier.weight(1f)) {
                            if (actions) {
                                ExpertActionJournal(runtime.reasons, Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                                    actions = false
                                }
                            } else {
                                ExpertActivity(
                                    runtime, bundle, onSimulate = ::inspectConnection,
                                    onClear = { onIntent(ExpertIntent.ClearConnectionHistory) },
                                    openPreview = { inspectConnection(null, false) }
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (state.storageError != null) {
                            item {
                                Text(state.storageError, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (permissionDenied) {
                            item {
                                Text(
                                    stringResource(denial),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        when (visible) {
                            ExpertSection.OVERVIEW -> Unit
                            ExpertSection.SCHEMA -> Unit
                            ExpertSection.EXITS -> Unit
                            ExpertSection.SIMULATION -> item {
                                ExpertSimulation(runtime, bundle, simulationConnection, historicalPath, simulationRequest, formMemory)
                            }
                            ExpertSection.SAFETY -> item {
                                // Audit X7: one page «Защита и DNS» — rows that open the editors, then the protection facts.
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(stringResource(R.string.expert_section_safety), style = MaterialTheme.typography.titleLarge)
                                    PanelCard {
                                        ExpertLinkRow(
                                            stringResource(R.string.expert_dns_row), stringResource(R.string.expert_dns_row_hint),
                                            enabled = onSaveDns != null, tag = "expert_dns_row"
                                        ) { dnsEditor = runtime.draft.dns }
                                        HorizontalDivider()
                                        ExpertLinkRow(
                                            stringResource(R.string.expert_health_row),
                                            stringResource(R.string.expert_health_row_hint),
                                            enabled = onSaveHealth != null, tag = "expert_health_row"
                                        ) { healthEditor = runtime.draft.health }
                                    }
                                    PanelCard {
                                        Text(
                                            stringResource(R.string.expert_safety_title),
                                            style = MaterialTheme.typography.titleLarge,
                                        )
                                        Text(
                                            stringResource(
                                                R.string.expert_protected_count,
                                                (runtime.draft.device.nodes + runtime.draft.trees.flatMap { it.nodes })
                                                    .count { it.protected },
                                            )
                                        )
                                        Text(stringResource(R.string.expert_inactive_count, runtime.inactiveNodeIds.size))
                                        ExpertInactiveProtections(state)
                                        ExpertHint(R.string.expert_safety_body)
                                        ExpertHint(R.string.expert_domain_identity_limit)
                                        Text(
                                            stringResource(
                                                if (state.environment?.crashProtectionVerified == true) {
                                                    R.string.expert_lockdown_verified
                                                } else {
                                                    R.string.expert_lockdown_unverified
                                                }
                                            ),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        if (state.environment?.packageAttributionAvailable == false) {
                                            ExpertHint(R.string.expert_package_limit)
                                        }
                                        InstrumentCommand(onAndroidSettings, Modifier.fillMaxWidth()) {
                                            Text(stringResource(R.string.expert_android_settings))
                                        }
                                    }
                                }
                            }
                            ExpertSection.JOURNAL -> Unit
                        }
                    }
                }
            }
            ExpertFramedBox(
                ExpertFrameSpec.Phone,
                Modifier.padding(padding).fillMaxSize(),
                lit = if (runtime.phase == ExpertSessionPhase.RUNNING) 1f else 0.35f,
                animateIn = frameAnimateIn && !reduced,
            ) {
                Column(Modifier.fillMaxSize()) {
                    if (reduced) {
                        sectionStates.SaveableStateProvider(section) { content(section) }
                    } else {
                        AnimatedContent(section, label = "expert-section") {
                            sectionStates.SaveableStateProvider(it) { content(it) }
                        }
                    }
                }
            }
            if (dnsEditor != null && onSaveDns != null) {
                val initialDns = requireNotNull(dnsEditor)
                ExpertDnsEditor(
                    initialDns,
                    formMemory = formMemory,
                    onDismiss = { dnsEditor = null },
                    onCommit = { onSaveDns(initialDns, it) }
                )
            }
            if (healthEditor != null && onSaveHealth != null) {
                val initialHealth = requireNotNull(healthEditor)
                ExpertHealthEditor(
                    initialHealth,
                    onDismiss = { healthEditor = null },
                    onCommit = { onSaveHealth(initialHealth, it) },
                )
            }
        }
    }
}

@Composable
private fun ExpertTemplateState(state: ExpertUiState, onIntent: (ExpertIntent) -> Unit, openSchema: () -> Unit) {
    val runtime = requireNotNull(state.runtime)
    val running = runtime.phase == ExpertSessionPhase.RUNNING
    val pending = running && runtime.hasPendingPolicy()
    if (!pending && !runtime.hasDraftChanges) return
    val active = state.templates.find { it.id == state.appliedTemplateId }?.name
    val capabilities = runtime.capabilities
    val live = capabilities.preservesTun && capabilities.atomicRules && capabilities.independentExits
    Column(Modifier.fillMaxWidth().testTag("expert_pult_schema")) {
        if (pending) {
            Text(
                when {
                    active != null && state.appliedTemplateId != state.selectedTemplateId ->
                        stringResource(R.string.expert_template_active, active)
                    else -> stringResource(R.string.expert_template_previous)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            state.inventory?.let { ExpertReviewKey(runtime, it) }
            when {
                runtime.hasDraftChanges -> InstrumentAuxKey(openSchema) { Text(stringResource(R.string.expert_template_open_draft)) }
                pending && live -> InstrumentCommand({ onIntent(ExpertIntent.ApplySaved) }, enabled = !runtime.applying) {
                    Text(stringResource(if (runtime.applying) R.string.expert_applying else R.string.expert_template_apply))
                }
                pending -> ExpertHint(R.string.expert_hot_unavailable)
            }
        }
    }
}

@Composable
private fun ExpertStatus(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    onStart: () -> Unit,
    reducedMotion: Boolean,
    openExits: () -> Unit,
) {
    val runtime = requireNotNull(state.runtime)
    val inventory = requireNotNull(state.inventory)
    val health = runtime.tunnelHealth
    val pult = ExpertPult.status(runtime)
    val enabled = !runtime.applying && runtime.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
    val running = ExpertPult.running(pult)
    val policy = runtime.appliedPolicy?.takeIf { running } ?: runtime.saved
    val observation = runtime.outputReading.takeIf { running }
    val target = observation?.target ?: policy.device.defaultTarget
    val templateId = if (runtime.appliedPolicy != null && running) state.appliedTemplateId else state.selectedTemplateId
    val template = state.templates.firstOrNull { it.id == templateId }?.name
    val label = template?.let { "Схема «$it»" }.orEmpty()
    val sourceName = when (target) {
        is PolicyTarget.Profile -> inventory.profiles.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Folder -> inventory.groups.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Channel -> policy.channels.firstOrNull { it.id == target.id }?.name
        else -> null
    } ?: targetTitle(target, inventory, policy)
    val physicalName = observation?.physical?.let { key ->
        inventory.profiles.firstOrNull { it.id == key.profileId }?.name ?: "Кассета из сеанса"
    }
    val problem = runtime.networkReason ?: runtime.errors.firstOrNull() ?: stringResource(R.string.expert_lamp_error)
    val headline = if (pult == PultStatus.PROBLEM) {
        problem
    } else {
        ExpertPult.headline(pult, runtime.networkRecovering && runtime.networkReason != null)
    }
    val hint = runtime.networkReason?.takeUnless { it == headline || (runtime.networkRecovering && pult == PultStatus.CHECKING) } ?: label
    ExpertConnectionConsole(
        pult, health, runtime.desiredEnabled, enabled,
        onCheckedChange = { if (it) onStart() else onIntent(ExpertIntent.Stop) },
        runningSinceEpochMs = runtime.runningSinceEpochMs,
        source = ExpertConsoleSource(
            target, sourceName, phase = observation?.phase, latencyMs = observation?.latencyMs,
            physicalName = physicalName, coveredFailures = observation?.coveredFailures ?: 0,
        ),
        onOpenExits = openExits,
        reducedMotion = reducedMotion, statusText = headline, statusHint = hint
    )
    runtime.directNetwork?.takeIf { running }?.let { DirectFamilyPanel(it) }
    runtime.errors.filterNot { it == headline }.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
    state.restoreWarning?.let {
        Text(it, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
    }
    ExpertInactiveProtections(state)
    if (runtime.phase == ExpertSessionPhase.STARTING) {
        InstrumentKey({ onIntent(ExpertIntent.Stop) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.expert_cancel_start)) }
    }
    if (runtime.phase == ExpertSessionPhase.FAILED) {
        InstrumentCommand({ onIntent(ExpertIntent.Stop) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.expert_stop)) }
    }
}

@Composable
private fun ExpertInactiveProtections(state: ExpertUiState) {
    val runtime = state.runtime ?: return
    val bundle = state.inventory ?: return
    val names = (listOf(runtime.draft.device) + runtime.draft.trees).flatMap { it.nodes }
        .associateBy { it.id }
    runtime.inactiveProtections.forEach { inactive ->
        Text(
            stringResource(
                R.string.expert_inactive_protection,
                names[inactive.nodeId]?.title?.ifBlank {
                    stringResource(R.string.expert_rule_unnamed)
                } ?: inactive.nodeId,
                scopeTitle(inactive.scope, bundle)
            ),
            color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun DeviceRuleOverview(
    policy: NetworkPolicy,
    bundle: TransferBundle,
    draft: Boolean,
    pending: Boolean,
    open: (String?) -> Unit,
) {
    val roots = remember(policy.device) {
        PolicyBranchEditing.displayTree(policy.device).nodes
            .filter { it.parentId == null && !it.detached }.sortedWith(compareBy({ it.sortIndex }, { it.id }))
    }
    InstrumentPlate(Modifier.testTag("pult_device_rules")) {
        Text("Правила устройства", style = MaterialTheme.typography.titleMedium)
        if (draft || pending) {
            Text(
                if (draft) "Черновик" else "Сохранено · ждёт применения",
                style = MaterialTheme.typography.labelMedium, color = LightGuide.hold
            )
        }
        roots.take(3).forEach { node ->
            InstrumentJackRow(
                branchRuleTitle(node),
                branchRuleCondition(node), targetTitle(node.target, bundle, policy),
                { open(node.id) }, Modifier.testTag("pult_rule_" + node.id)
            )
        }
        InstrumentAuxKey({ open(null) }, Modifier.fillMaxWidth()) { Text("Вся схема") }
    }
}

@Composable
private fun ExpertPultSettings(
    policy: NetworkPolicy,
    onOpenDns: () -> Unit,
    onOpenHealth: () -> Unit,
    dnsEnabled: Boolean,
    healthEnabled: Boolean,
) {
    Column(Modifier.fillMaxWidth().testTag("expert_pult_settings")) {
        ExpertLinkRow(
            stringResource(R.string.expert_dns_row),
            if (policy.dns.mode == PolicyDnsMode.SYSTEM) {
                stringResource(
                    R.string.expert_dns_system
                )
            } else {
                policy.dns.server
            },
            enabled = dnsEnabled, tag = "expert_pult_dns", onClick = onOpenDns,
        )
        HorizontalDivider()
        ExpertLinkRow(
            stringResource(R.string.expert_health_row),
            stringResource(
                R.string.expert_template_health_interval,
                expertSecondsInput(policy.health.minimumIntervalMs), expertSecondsInput(policy.health.maximumIntervalMs)
            ),
            enabled = healthEnabled, tag = "expert_pult_health", onClick = onOpenHealth,
        )
    }
}

/** Audit X1 (mockup m4): three tiles that lead to Конфиги, События and Защита instead of a long text link. */
@Composable
private fun ExpertTiles(
    runtime: ExpertRuntimeState,
    state: ExpertUiState,
    profileCount: Int,
    open: (ExpertSection) -> Unit
) {
    val active = runtime.connections.count { it.active == true }
    // Одна логика с Windows (ExpertWords.protectionOk): нет тихих веток + защита при отказе.
    val failureGuard = state.environment?.crashProtectionVerified == true
    val dnsGuard = true // на Android DNS схемы всегда следует политике VpnService
    val protectionOk = ExpertWords.protectionOk(
        runtime.inactiveNodeIds.size, failureGuard, dnsGuard,
    )
    val words = ExpertWords
    val exitsReady = runtime.exits.takeIf { it.isNotEmpty() }?.let { exits ->
        stringResource(R.string.expert_panel_ready_exits, exits.count { it.phase == ExitPhase.READY }, exits.size)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val asRows = maxWidth < 280.dp || maxWidth / LocalDensity.current.fontScale < 280.dp
        val tiles: @Composable (Modifier) -> Unit = { tile ->
            ExpertTile(
                stringResource(R.string.expert_tile_exits), stringResource(R.string.expert_library_total, profileCount),
                tile.testTag("expert_tile_exits"), asRows, detail = exitsReady
            ) { open(ExpertSection.EXITS) }
            ExpertTile(
                stringResource(R.string.expert_tile_connections), words.connectionsValue(active),
                tile.testTag("expert_open_events"), asRows
            ) { open(ExpertSection.JOURNAL) }
            ExpertTile(
                stringResource(R.string.expert_tile_protection),
                if (state.environment == null) "Нет данных" else words.protectionValue(protectionOk),
                tile.testTag("expert_tile_safety"), asRows, warn = !protectionOk
            ) { open(ExpertSection.SAFETY) }
        }
        if (asRows) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tiles(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) { tiles(Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

@Composable
private fun ExpertTile(
    title: String,
    value: String,
    modifier: Modifier,
    asRow: Boolean,
    warn: Boolean = false,
    detail: String? = null,
    onClick: () -> Unit
) {
    ReadingKey(
        title, value, modifier, asRow,
        ink = if (warn) LightGuide.warning else LightGuide.ink,
        detail = detail, onClick = onClick
    )
}

/** A list row that opens a page or editor: title, one-line hint, chevron. 56 dp, the whole row is the target. */
@Composable
internal fun ExpertLinkRow(title: String, hint: String, enabled: Boolean = true, tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Top of «События»: the two lists side by side as one segmented switch, with their sizes. */
@Composable
private fun ExpertEventsSwitch(runtime: ExpertRuntimeState, actions: Boolean, onChange: (Boolean) -> Unit) {
    val connections = stringResource(R.string.expert_events_connections, runtime.connections.size)
    val activities = stringResource(R.string.expert_events_actions, runtime.reasons.size)
    InstrumentTabs(
        listOf(false, true), actions, { if (it) activities else connections }, onChange,
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
        tag = { if (it) "expert_events_actions" else "expert_events_connections" }, scrollWhenNarrow = false
    )
}
internal fun humanBytes(bytes: Long): String = TrafficUnits.bytes(bytes)
