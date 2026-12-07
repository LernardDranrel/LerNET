package app.lernet.ui.routes

import app.lernet.config.transfer.RouteScheme
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.components.InstrumentPageBar

import app.lernet.ui.components.InstrumentSheet

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.lernet.engine.toRuleNode
import app.lernet.ui.controls.boardNetworks
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.vpnOwnerScope
import app.lernet.routing.policy.vpnRuleBranch
import app.lernet.ui.expert.ExpertNodeActions
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberThumbZoneBottomPadding
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton
import app.lernet.ui.theme.lernetPrimaryAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteEditorScreen(
    state: RouteEditorUiState,
    onIntent: (RouteEditorIntent) -> Unit,
    onBack: () -> Unit,
    owners: List<RouteOwnerChoice> = emptyList(),
    onOwner: (String) -> Unit = {},
    readScheme: (suspend (String) -> RouteScheme)? = null,
    importScheme: ((String, RouteScheme) -> Unit)? = null,
) {
    var transferOpen by rememberSaveable(state.ownerId) { mutableStateOf(false) }
    if (transferOpen && readScheme != null && importScheme != null) {
        val choices = owners.filter { it.routingOwner == it.id }.map { it.id to (if (it.folder) "Папка · " else "Конфиг · ") + it.name }
        RouteSchemeDialog(state.ownerId, state.profileName, choices, false, readScheme,
            { importScheme(state.ownerId, it) }, { transferOpen = false }) { rememberSchemeFiles(it) }
    }
    var confirmLeave by remember { mutableStateOf(false) }
    // Where to go after «Выйти» in the unsaved-changes dialog: back, or another owner's rules (R4).
    var leaveTo by remember { mutableStateOf<String?>(null) }
    val leave: () -> Unit = { leaveTo?.let(onOwner) ?: onBack() }
    val requestLeave: (String?) -> Unit = { target ->
        leaveTo = target
        when {
            state.saving -> Unit
            !state.loading && !state.routesLocked && !state.saved -> confirmLeave = true
            else -> leave()
        }
    }
    val requestBack: () -> Unit = { requestLeave(null) }
    BackHandler(enabled = state.saving || (!state.loading && !state.routesLocked && !state.saved)) { requestBack() }
    if (confirmLeave) {
        InstrumentDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.routes_unsaved_title)) },
            text = { Text(stringResource(R.string.routes_unsaved_body)) },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    confirmLeave = false
                    leave()
                }) {
                    Text(stringResource(R.string.routes_leave))
                }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { confirmLeave = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    val capture = remember(state.ownerId) { LayoutCapture() }
    val navigation = rememberBranchNavigation(state.ownerId)
    val byId = remember(state.nodes) { state.nodes.associateBy { it.id } }
    val tree = remember(state.ownerId, state.nodes) {
        val attached = RouteFolders.attached(state.nodes)
        PolicyTree(vpnOwnerScope(state.ownerId), attached.map { it.asBranch() })
    }
    val index = remember(tree.nodes) { RuleBranchIndex(tree.nodes) }
    val hasMisplaced = remember(state.nodes) { RouteFolders.hasNested(state.nodes) }
    val inactive = remember(state.nodes) { androidInactiveRuleIds(state.nodes) }
    var helpOpen by rememberSaveable(state.ownerId) { mutableStateOf(false) }
    var openChannel by rememberSaveable(state.ownerId) { mutableStateOf<String?>(null) }
    var revealAfterEdit by rememberSaveable(state.ownerId) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.editingId) {
        val editing = state.editingId
        if (editing != null) revealAfterEdit = editing else {
            val rule = byId[revealAfterEdit]
            if (rule != null && rule.id in index.byId && navigation.view == BranchView.LIST) {
                navigation.reveal(rule.parentId, rule.id)
            }
            revealAfterEdit = null
        }
    }
    fun edit(node: PolicyNode?) {
        val id = node?.id ?: index.children(null).firstOrNull { it.otherwise }?.id
        if (id == null) onIntent(RouteEditorIntent.AddChild(null, elseRule = true))
        else onIntent(RouteEditorIntent.Edit(id))
    }
    val transfer: (() -> Unit)? = if (
        readScheme != null && importScheme != null && !state.routesLocked && !state.saving && !state.loading
    ) ({ transferOpen = true }) else null
    val header: @Composable (String?, (() -> Unit)?, @Composable RowScope.() -> Unit) -> Unit = { branch, up, actions ->
        RouteTopBar(state.profileName, owners, state.ownerId, { requestLeave(it) },
            onBack = up ?: requestBack, backEnabled = !state.saving, branch = branch, actions = actions)
    }
    RouteDialogs(state, onIntent)
    if (helpOpen) {
        if (navigation.view == BranchView.MAP || state.routesLocked || state.loading) SchemaHelpSheet { helpOpen = false }
        else RuleBranchHelp(navigation.view) { helpOpen = false }
    }
    openChannel?.let { name -> ChannelDetailsDialog(name, state.nodes) { openChannel = null } }
    Scaffold(modifier = Modifier.instrumentDesk(), containerColor = androidx.compose.ui.graphics.Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground,
        bottomBar = {
            if (!state.routesLocked && !state.loading && !state.saved) {
                RouteSaveBar(capture, state.saving, onIntent)
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.routesLocked || state.loading) {
                header(null, null) {
                    InstrumentIconKey({ helpOpen = true }) {
                        Icon(LerNetSymbols.help(), stringResource(R.string.canvas_help))
                    }
                }
                if (state.routesLocked) RoutesLockedCard(state, onIntent)
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                val adoptParent = RouteFolders.selectedParent(state.nodes, navigation.view != BranchView.MAP,
                    navigation.parentId, state.canvasSelection)
                OrphanHotbar(state, adoptParent, onIntent, Modifier.fillMaxSize()) {
                    RuleBranchWorkspace(
                        state.ownerId, state.profileName, index, navigation, inactive,
                        targetLabel = { node -> byId.getValue(node.id).let { outcomeCaption(it.action, it.pipeName) } },
                        canAdd = { !state.saving }, onAdd = { onIntent(RouteEditorIntent.AddChild(it?.id)) },
                        onEdit = ::edit, overlayOpen = state.editingId != null || state.confirmDeleteId != null ||
                            state.confirmEdge != null || state.applyPrompt || state.pendingOutcome != null ||
                            confirmLeave || helpOpen || openChannel != null || state.orphansOpen || transferOpen,
                        modifier = Modifier.fillMaxSize(),
                        onReorder = { node, delta -> onIntent(RouteEditorIntent.Move(node.id, delta)) },
                        compilePacket = { app.lernet.routing.policy.BoardPacketPreview.vpn(
                            state.nodes.map { it.toRuleNode() }, tree.scope, app.lernet.routing.RoutePlatform.ANDROID,
                        ) },
                        packetNetworks = remember(tree) { tree.boardNetworks() },
                        onHelp = { helpOpen = true },
                        onTransfer = transfer,
                        onLeave = requestBack,
                        header = { title, up, tools ->
                            header(title, up, tools)
                            ElseRepairNotice(state.fieldErrors, onIntent, Modifier.padding(horizontal = 16.dp))
                            if (state.terminalRejected || hasMisplaced) {
                                Text(stringResource(R.string.route_terminal), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
                            }
                        },
                        nodeMenu = { node, close ->
                            val rule = byId[node?.id]
                            val pipe = rule?.pipeName?.takeIf { it.isNotBlank() }
                            ExpertNodeActions(node, tree, onAdd = { onIntent(RouteEditorIntent.AddChild(node?.id)) },
                                onOtherwise = { onIntent(RouteEditorIntent.AddChild(node?.id, elseRule = true)) },
                                onMove = { delta -> node?.let { onIntent(RouteEditorIntent.Move(it.id, delta)) } },
                                onDelete = { node?.let { onIntent(RouteEditorIntent.RequestDelete(it.id)) } },
                                onEdit = { edit(node) }, onChannel = pipe?.let { { openChannel = it } },
                                canAdd = !state.saving,
                                showOtherwise = index.children(node?.id).none { it.otherwise },
                                close = close,
                            ) { close ->
                                if (rule != null && !rule.isElseRule()) {
                                    InstrumentMenuItem(text = { Text(stringResource(if (rule.enabled) R.string.vpn_disable_rule else R.string.vpn_enable_rule)) },
                                        enabled = rule.id !in inactive, onClick = { close(); onIntent(RouteEditorIntent.Toggle(rule.id)) })
                                    InstrumentMenuItem(text = { Text(stringResource(R.string.duplicate)) },
                                        onClick = { close(); onIntent(RouteEditorIntent.Duplicate(rule.id)) })
                                    InstrumentMenuItem(text = { Text(stringResource(R.string.route_detach)) },
                                        onClick = { close(); onIntent(RouteEditorIntent.Detach(rule.id)) })
                                }
                            }
                        },
                        board = { packet, workspace ->
                            RouteCanvas(state, capture, { intent ->
                                if (intent is RouteEditorIntent.SelectCanvas) {
                                    navigation.selectedId = intent.id?.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)
                                }
                                onIntent(intent)
                            }, Modifier.fillMaxSize(), focusBranch = navigation.parentId,
                                initialSelection = navigation.selectedId, packet = packet, workspace = workspace)
                        },
                    )
                }
            }
        }
    }
}

internal fun RuleNodeRecord.asBranch() = vpnRuleBranch(id, parentId, sortIndex, title, enabled,
    shownConditions(), isElseRule(), action, pipeName)

@Composable
private fun RouteSaveBar(capture: LayoutCapture, saving: Boolean, onIntent: (RouteEditorIntent) -> Unit) {
    val saveLabel = stringResource(if (saving) R.string.saving else R.string.save)
    val bottomGap = rememberThumbZoneBottomPadding()
    InstrumentCommand(
        onClick = {
            if (capture.latest.isNotEmpty()) {
                onIntent(RouteEditorIntent.SetLayout(capture.latest))
            }
            onIntent(RouteEditorIntent.Save)
        },
        enabled = !saving,
        modifier = Modifier
            .padding(start = LerNetDimens.screenPadding, end = LerNetDimens.screenPadding, top = LerNetDimens.screenPadding)
            .padding(bottom = bottomGap)
            .lernetPrimaryAction()
            .semantics { contentDescription = saveLabel },
    ) {
        Text(saveLabel)
    }
}

@Composable
private fun RoutesLockedCard(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val groupName = state.routingOwnerGroupName.orEmpty()
    Column(
        Modifier.padding(LerNetDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
    ) {
        Text(stringResource(R.string.routes_locked_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.routes_owned_by_group, groupName))
        InstrumentCommand(
            onClick = { onIntent(RouteEditorIntent.OpenOwnerGroup) },
            modifier = Modifier.fillMaxWidth().lernetButton(),
        ) {
            Text(stringResource(R.string.routes_open_group))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchemaHelpSheet(onDismiss: () -> Unit) {
    InstrumentSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .padding(horizontal = LerNetDimens.contentPadding)
                .padding(bottom = LerNetDimens.sectionGap * 2)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
        ) {
            Text(stringResource(R.string.canvas_help), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.canvas_help_root))
            Text(stringResource(R.string.canvas_help_rule))
            Text(stringResource(R.string.canvas_help_priority))
            Text(stringResource(R.string.canvas_help_pipe))
            Text(stringResource(R.string.canvas_help_edge))
            Text(stringResource(R.string.canvas_help_read))
            Text(stringResource(R.string.canvas_help_else))
            InstrumentAuxKey(onClick = onDismiss, modifier = Modifier.align(Alignment.End).lernetButton()) {
                Text(stringResource(R.string.done))
            }
        }
    }
}

@Composable
private fun RouteDialogs(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val editing = state.nodes.firstOrNull { it.id == state.editingId }
    if (editing != null) {
        RuleEditorSheet(
            node = editing,
            nodes = state.nodes,
            namingNodeId = state.namingNodeId,
            fieldErrors = state.fieldErrors,
            rank = RouteFolders.priorityRank(state.nodes, editing),
            isNewDraft = editing.id in state.draftNodeIds,
            locked = state.routesLocked,
            onIntent = onIntent,
        )
    }
    if (state.applyPrompt) {
        InstrumentDialog(
            onDismissRequest = { onIntent(RouteEditorIntent.DismissApply) },
            title = { Text(stringResource(R.string.apply_routes_title)) },
            text = { Text(stringResource(R.string.apply_routes_body)) },
            confirmButton = {
                InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.ConfirmApply) }) {
                    Text(stringResource(R.string.apply))
                }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.DismissApply) }) {
                    Text(stringResource(R.string.later))
                }
            },
        )
    }
    val pending = state.pendingOutcome
    if (pending != null) {
        InstrumentDialog(
            onDismissRequest = { onIntent(RouteEditorIntent.DismissOutcome) },
            title = { Text(stringResource(R.string.mode_change_title)) },
            text = { Text(pending.message) },
            confirmButton = {
                InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.ConfirmOutcome) }) {
                    Text(stringResource(R.string.mode_change_confirm))
                }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.DismissOutcome) }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    if (state.confirmDeleteId != null) {
        DeleteNodeDialog(state, onIntent)
    }
    if (state.confirmEdge != null) {
        EdgeBreakDialog(state, onIntent)
    }
}

@Composable
private fun DeleteNodeDialog(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val id = state.confirmDeleteId ?: return
    val hasChildren = state.nodes.any { it.parentId == id }
    InstrumentDialog(
        onDismissRequest = { onIntent(RouteEditorIntent.DismissDelete) },
        title = {
            Text(stringResource(if (hasChildren) R.string.delete_rule_title else R.string.delete_else_title))
        },
        text = {
            Text(stringResource(if (hasChildren) R.string.delete_rule_body else R.string.delete_else_body))
        },
        confirmButton = {
            InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.ConfirmDelete) }) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.DismissDelete) }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun EdgeBreakDialog(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val edge = state.confirmEdge ?: return
    val pipeName = pipeNameOf(state.nodes, edge)
    val elseEdge = edge.kind == SchemaEdgeKind.TREE
    InstrumentDialog(
        onDismissRequest = { onIntent(RouteEditorIntent.DismissBreakEdge) },
        title = {
            Text(stringResource(if (elseEdge) R.string.edge_else_title else R.string.edge_pipe_title))
        },
        text = {
            Text(
                if (elseEdge) {
                    stringResource(R.string.edge_else_body)
                } else {
                    stringResource(R.string.edge_pipe_body, pipeName)
                },
            )
        },
        confirmButton = {
            InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.ConfirmBreakEdge) }) {
                Text(stringResource(R.string.edge_break))
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = { onIntent(RouteEditorIntent.DismissBreakEdge) }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private fun pipeNameOf(nodes: List<RuleNodeRecord>, edge: SchemaEdge): String {
    val id = edge.fromId.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey) ?: return ""
    return nodes.firstOrNull { it.id == id }?.pipeName.orEmpty()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteTopBar(
    title: String,
    owners: List<RouteOwnerChoice>,
    currentOwner: String,
    onOwner: (String) -> Unit,
    onBack: () -> Unit,
    backEnabled: Boolean, branch: String?,
    actions: @Composable RowScope.() -> Unit,
) {
    var pick by remember { mutableStateOf(false) }
    InstrumentPageBar(
        title = {
            Column(
                Modifier.clickable(enabled = owners.size > 1 && backEnabled, onClickLabel = stringResource(R.string.routes_owner_pick)) { pick = true }
                    .testTag("routes_owner"),
            ) {
                Text(if (branch == null) stringResource(R.string.routes_owner_label) else title,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        branch ?: title.ifBlank { stringResource(R.string.routes_title) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (owners.size > 1) Text(" ▾", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                InstrumentMenu(pick, onDismissRequest = { pick = false }) {
                    owners.forEach { owner ->
                        InstrumentMenuItem(
                            text = {
                                Text(if (owner.folder) stringResource(R.string.routes_owner_folder, owner.name) else owner.name,
                                    fontWeight = if (owner.id == currentOwner) FontWeight.SemiBold else null)
                            },
                            onClick = { pick = false; onOwner(owner.id) },
                        )
                    }
                }
            }
        },
        navigationIcon = {
            InstrumentIconKey(onClick = onBack, enabled = backEnabled,
                modifier = if (branch == null) Modifier else Modifier.testTag("branch-list-back")) {
                Icon(LerNetSymbols.arrowBack(),
                    contentDescription = stringResource(if (branch == null) R.string.back else R.string.expert_branch_parent))
            }
        },
        actions = actions,
        minimumTitleWidth = 88.dp,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleEditorSheet(
    node: RuleNodeRecord,
    nodes: List<RuleNodeRecord>,
    namingNodeId: String?,
    fieldErrors: List<String>,
    rank: Int,
    isNewDraft: Boolean,
    locked: Boolean,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    var confirmDiscard by remember(node.id) { mutableStateOf(false) }
    val requestClose: () -> Unit = {
        if (RuleSheetDismiss.shouldDiscardDraft(node.shownConditions(), isNewDraft)) {
            confirmDiscard = true
        } else {
            onIntent(RouteEditorIntent.CloseEditor)
        }
    }
    RuleEditorDialog(stringResource(if (node.isElseRule()) R.string.expert_otherwise_title else R.string.expert_editor_heading),
        onDismiss = requestClose,
        errors = { SheetFieldErrors(fieldErrors) },
        actions = {
            InstrumentAuxKey(onClick = requestClose) { Text(stringResource(R.string.close)) }
            InstrumentIconKey(onClick = { onIntent(RouteEditorIntent.RequestDelete(node.id)) }) {
                Icon(LerNetSymbols.delete(), contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
            }
            InstrumentCommand(onClick = { onIntent(RouteEditorIntent.DoneEditor) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.done))
            }
        },
    ) {
        RuleTitleField(node, onIntent)
        if (!node.isElseRule()) {
            app.lernet.ui.expert.ExpertCheckRow(R.string.expert_rule_enabled, node.enabled, enabled = !locked && node.id !in androidInactiveRuleIds(nodes)) {
                onIntent(RouteEditorIntent.Toggle(node.id))
            }
        }
        if (node.id in androidInactiveRuleIds(nodes)) {
            Text(
                stringResource(R.string.route_windows_only_explanation),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        PriorityControls(
            rank = rank,
            maxRank = nodes.count { it.parentId == node.parentId && !it.isElseRule() },
            nodeId = node.id,
            onIntent = onIntent,
            locked = locked || node.isElseRule(),
        )
        if (node.isElseRule()) {
            Text(stringResource(R.string.rule_else_locked))
        } else {
            RuleComposer(node, nodes.any { it.parentId == node.id }, onIntent)
        }
        androidx.compose.material3.HorizontalDivider()
        Text(stringResource(R.string.expert_path), style = MaterialTheme.typography.titleMedium)
        ActionChips(node, nodes, namingNodeId, onIntent)
        RouteRuleExtras(node, nodes, namingNodeId, onIntent)
    }
    if (confirmDiscard) {
        InstrumentDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.rule_discard_title)) },
            text = { Text(stringResource(R.string.rule_discard_body)) },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    confirmDiscard = false
                    onIntent(RouteEditorIntent.CloseEditor)
                }) { Text(stringResource(R.string.rule_discard)) }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun SheetFieldErrors(errors: List<String>) {
    errors.forEach { raw ->
        Text(
            routeFieldErrorText(raw),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun RuleTitleField(node: RuleNodeRecord, onIntent: (RouteEditorIntent) -> Unit) {
    if (node.isElseRule()) {
        Text(stringResource(R.string.rule_else_name), style = MaterialTheme.typography.titleMedium)
        InstrumentField(
            value = node.title,
            onValueChange = { onIntent(RouteEditorIntent.Update(node.copy(title = it))) },
            label = { Text(stringResource(R.string.field_rule_subtitle)) },
            supportingText = { Text(stringResource(R.string.field_rule_subtitle_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }
    InstrumentField(
        value = node.title,
        onValueChange = { onIntent(RouteEditorIntent.Update(node.copy(title = it))) },
        label = { Text(stringResource(R.string.field_rule_title)) },
        supportingText = { Text(stringResource(R.string.field_rule_title_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Audit R4: a config or a folder whose rules can be opened from the editor header. */
data class RouteOwnerChoice(val id: String, val name: String, val folder: Boolean = false, val routingOwner: String = id)
