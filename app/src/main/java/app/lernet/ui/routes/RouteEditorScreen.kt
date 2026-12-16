package app.lernet.ui.routes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.R
import app.lernet.config.repo.RouteOwners
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.transfer.RouteScheme
import app.lernet.engine.RunMode
import app.lernet.engine.text.SchemaWords
import app.lernet.engine.toRuleNode
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.VpnEntryRules
import app.lernet.routing.policy.vpnBranchTarget
import app.lernet.routing.policy.vpnOwnerScope
import app.lernet.ui.components.InstrumentPageBar
import app.lernet.ui.components.InstrumentSheet
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.RouteHistoryKeys
import app.lernet.ui.controls.RouteOutcomeDialog
import app.lernet.ui.controls.RouteOwnerChoice as SharedRouteOwnerChoice
import app.lernet.ui.controls.RouteOwnerDirectory
import app.lernet.ui.controls.RouteOwnerPicker
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.routeHistoryShortcuts
import app.lernet.ui.expert.ExpertCheckRow
import app.lernet.ui.expert.ExpertNodeActions
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberThumbZoneBottomPadding
import app.lernet.ui.nav.LocalWorkspaceSpace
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
    vpnExceptions: List<String> = emptyList(),
    importScheme: (suspend (String, RouteScheme) -> Unit)? = null,
) {
    val directory = remember(owners) { RouteOwnerDirectory(owners) }
    val owner = directory[state.ownerId]
    val heading = owner?.let(directory::name) ?: state.profileName
    var picker by rememberSaveable(state.ownerId) { mutableStateOf(false) }
    var transferOpen by rememberSaveable(state.ownerId) { mutableStateOf(false) }
    if (transferOpen && readScheme != null && importScheme != null) {
        RouteSchemeDialog(
            state.ownerId, heading, directory.sources(), false, readScheme,
            { importScheme(state.ownerId, it) }, { transferOpen = false }
        ) { rememberSchemeFiles(it) }
    }
    val capture = remember(state.ownerId, state.linkEpoch) { LayoutCapture() }
    fun save(open: String? = null) {
        if (state.saving || state.loading || state.routesLocked || state.question != null) return
        if (capture.latest.isNotEmpty()) onIntent(RouteEditorIntent.SetLayout(capture.latest))
        onIntent(if (open == null) RouteEditorIntent.Save else RouteEditorIntent.SaveAndOpen(open))
    }
    var confirmLeave by rememberSaveable(state.ownerId) { mutableStateOf(false) }
    var leaveTo by rememberSaveable(state.ownerId) { mutableStateOf<String?>(null) }
    val destination = leaveTo?.let { id -> directory.primary.firstOrNull { it.id == id } }
    val canLeave = !state.saving && state.question == null && (leaveTo == null || destination != null)
    val prompt = remember(confirmLeave, state, leaveTo, destination) { Any() }
    val latestPrompt by rememberUpdatedState(prompt)
    val requestLeave: (String?) -> Unit = { target ->
        if (prompt === latestPrompt && !confirmLeave && target != state.ownerId && !state.saving && state.question == null) {
            when {
                !state.loading && !state.routesLocked && !state.saved -> {
                    leaveTo = target
                    confirmLeave = true
                }
                target != null -> onOwner(target)
                else -> onBack()
            }
        }
    }
    val requestBack: () -> Unit = { requestLeave(null) }
    BackHandler(enabled = state.saving || (!state.loading && !state.routesLocked && !state.saved)) { requestBack() }
    if (picker) {
        RouteOwnerPicker(directory, state.ownerId, select = { id ->
            picker = false
            requestLeave(id)
        }, close = { picker = false })
    }
    if (confirmLeave) {
        val target = leaveTo
        val stay = { if (prompt === latestPrompt) confirmLeave = false }
        fun accept(): Boolean {
            if (prompt !== latestPrompt || !confirmLeave || !canLeave || target != leaveTo) return false
            confirmLeave = false
            return true
        }
        InstrumentDialog(
            onDismissRequest = stay,
            title = { Text(stringResource(R.string.routes_unsaved_title)) },
            scroll = rememberScrollState(), text = {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        when {
                            destination != null -> stringResource(R.string.routes_target, directory.name(destination))
                            leaveTo != null -> stringResource(R.string.routes_target_missing)
                            else -> stringResource(R.string.routes_unsaved_body)
                        }
                    )
                    if (canLeave) {
                        InstrumentAuxKey({
                            if (accept()) target?.let(onOwner) ?: onBack()
                        }, Modifier.fillMaxWidth().heightIn(min = 42.dp).testTag("routes_discard")) {
                            Text(
                                stringResource(if (leaveTo != null) R.string.routes_discard_open else R.string.routes_leave),
                                color = LightGuide.problem
                            )
                        }
                    }
                }
            },
            confirmButton = {
                InstrumentCommand(
                    { if (accept()) save(target) },
                    Modifier.testTag("routes_save_and_leave"), enabled = canLeave
                ) {
                    Text(stringResource(if (leaveTo != null) R.string.routes_save_open else R.string.save))
                }
            },
            dismissButton = {
                InstrumentKey(stay, Modifier.testTag("routes_stay")) { Text(stringResource(R.string.stay)) }
            },
        )
    }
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
        if (editing != null) {
            revealAfterEdit = editing
        } else {
            val rule = byId[revealAfterEdit]
            if (rule != null && rule.id in index.byId && navigation.view == BranchView.LIST) {
                navigation.reveal(rule.parentId, rule.id)
            }
            revealAfterEdit = null
        }
    }
    fun edit(node: PolicyNode?) {
        val id = node?.id ?: index.children(null).firstOrNull { it.otherwise }?.id
        if (id == null) {
            onIntent(RouteEditorIntent.AddChild(null, elseRule = true))
        } else {
            onIntent(RouteEditorIntent.Edit(id))
        }
    }
    val transfer: (() -> Unit)? = if (
        readScheme != null && importScheme != null && !state.routesLocked && !state.saving && !state.loading
    ) {
        ({ transferOpen = true })
    } else {
        null
    }
    val space = LocalWorkspaceSpace.current
    val needsSave = !state.routesLocked && !state.loading && !state.saved
    val header: @Composable (String?, (() -> Unit)?, @Composable RowScope.() -> Unit) -> Unit = { branch, up, actions ->
        RouteTopBar(
            heading, if (directory.primary.isNotEmpty()) ({ picker = true }) else null,
            onBack = up ?: requestBack, backEnabled = !state.saving, branch = branch
        ) {
            if (space.short && needsSave) RouteSaveKey(state.saving, { save() }, Modifier.heightIn(min = 44.dp))
            actions()
        }
    }
    RouteDialogs(state, onIntent)
    if (helpOpen) {
        if (navigation.view == BranchView.MAP || state.routesLocked || state.loading) {
            SchemaHelpSheet { helpOpen = false }
        } else {
            RuleBranchHelp(navigation.view) { helpOpen = false }
        }
    }
    openChannel?.let { name ->
        ChannelDetailsDialog(name, state.nodes, { onIntent(RouteEditorIntent.Edit(it)) }) { openChannel = null }
    }
    val blocked = state.editingId != null ||
        state.question != null ||
        state.saving ||
        state.loading ||
        picker ||
        confirmLeave ||
        helpOpen ||
        openChannel != null ||
        state.orphansOpen ||
        transferOpen
    val change: (RouteStep) -> Unit = { if (!blocked) onIntent(RouteEditorIntent.History(it)) }
    Scaffold(
        modifier = Modifier.instrumentDesk().routeHistoryShortcuts(state.steps, !blocked, change),
        containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground,
        bottomBar = {
            if ((needsSave || state.steps.available) && !space.short) {
                val gap = if (space.footer) 6.dp else rememberThumbZoneBottomPadding()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = LerNetDimens.screenPadding)
                        .padding(top = 6.dp, bottom = gap),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.steps.available) RouteHistoryKeys(state.steps, !blocked, change = change)
                    if (needsSave) {
                        RouteSaveKey(state.saving, { save() }, Modifier.weight(1f).lernetPrimaryAction())
                    } else {
                        Text(
                            stringResource(R.string.routes_history_saved), Modifier.weight(1f), color = LightGuide.muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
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
                if (state.routesLocked) {
                    RoutesLockedCard(state, onIntent)
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            } else {
                val adoptParent = RouteFolders.selectedParent(
                    state.nodes, navigation.view != BranchView.MAP,
                    navigation.parentId, state.canvasSelection
                )
                OrphanHotbar(state, adoptParent, onIntent, Modifier.fillMaxSize()) {
                    RuleBranchWorkspace(
                        state.ownerId, state.profileName, index, navigation, inactive,
                        targetLabel = { node -> byId.getValue(node.id).let { outcomeCaption(it.action, it.pipeName) } },
                        canAdd = { !state.saving }, onAdd = { onIntent(RouteEditorIntent.AddChild(it?.id)) },
                        onEdit = { edit(it) }, overlayOpen = blocked,
                        modifier = Modifier.fillMaxSize(),
                        onReorder = { node, delta -> onIntent(RouteEditorIntent.Move(node.id, delta)) },
                        compilePacket = {
                            BoardPacketPreview.vpn(
                                state.nodes.map { it.toRuleNode() }, tree.scope, RoutePlatform.ANDROID,
                            )
                        },
                        catalog = remember(tree, vpnExceptions) {
                            PcbProbeCatalog(
                                tree,
                                vpn = VpnEntryRules(
                                    RoutePlatform.ANDROID, vpnExceptions,
                                )
                            )
                        },
                        onHelp = { helpOpen = true },
                        onTransfer = transfer,
                        onLeave = requestBack,
                        history = { close ->
                            if (space.short && state.steps.available) {
                                InstrumentMenuItem(
                                    { Text(stringResource(R.string.routes_history_undo)) },
                                    {
                                        close()
                                        change(RouteStep.UNDO)
                                    }, Modifier.testTag("routes_undo"), enabled = state.steps.undo > 0
                                )
                                InstrumentMenuItem(
                                    { Text(stringResource(R.string.routes_history_redo)) },
                                    {
                                        close()
                                        change(RouteStep.REDO)
                                    }, Modifier.testTag("routes_redo"), enabled = state.steps.redo > 0
                                )
                            }
                        },
                        header = { title, up, tools ->
                            header(title, up, tools)
                            ElseRepairNotice(state.fieldErrors, onIntent, Modifier.padding(horizontal = 16.dp))
                            state.saveNote?.takeIf { state.saved }?.let { note ->
                                val message = if (note == RouteSaveNote.NETWORK_UNAVAILABLE) {
                                    R.string.apply_routes_offline
                                } else {
                                    R.string.apply_routes_changed
                                }
                                Text(
                                    stringResource(message),
                                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                                        .testTag("routes_saved_later"),
                                    color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            if (state.terminalRejected || hasMisplaced) {
                                Text(
                                    stringResource(R.string.route_terminal),
                                    Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        nodeMenu = { node, close ->
                            val rule = byId[node?.id]
                            val pipe = rule?.pipeName?.takeIf { it.isNotBlank() }
                            ExpertNodeActions(
                                node, tree, onAdd = { onIntent(RouteEditorIntent.AddChild(node?.id)) },
                                onOtherwise = { onIntent(RouteEditorIntent.AddChild(node?.id, elseRule = true)) },
                                onMove = { delta -> node?.let { onIntent(RouteEditorIntent.Move(it.id, delta)) } },
                                onDelete = { node?.let { onIntent(RouteEditorIntent.RequestDelete(it.id)) } },
                                onEdit = { edit(node) }, onChannel = pipe?.let { { openChannel = it } },
                                canAdd = !state.saving,
                                showOtherwise = index.children(node?.id).none { it.otherwise },
                                close = close,
                            ) { close ->
                                if (rule != null && !rule.isElseRule()) {
                                    InstrumentMenuItem(
                                        text = {
                                            Text(stringResource(if (rule.enabled) R.string.vpn_disable_rule else R.string.vpn_enable_rule))
                                        },
                                        enabled = rule.id !in inactive, onClick = {
                                            close()
                                            onIntent(RouteEditorIntent.Toggle(rule.id))
                                        }
                                    )
                                    InstrumentMenuItem(
                                        text = { Text(stringResource(R.string.duplicate)) },
                                        onClick = {
                                            close()
                                            onIntent(RouteEditorIntent.Duplicate(rule.id))
                                        }
                                    )
                                    InstrumentMenuItem(
                                        text = { Text(stringResource(R.string.route_detach)) },
                                        modifier = Modifier.testTag("route_detach"),
                                        onClick = {
                                            close()
                                            onIntent(RouteEditorIntent.Detach(rule.id))
                                        }
                                    )
                                }
                            }
                        },
                        board = { packet, workspace ->
                            RouteCanvas(
                                state, capture, { intent ->
                                    if (intent is RouteEditorIntent.SelectCanvas) {
                                        navigation.selectedId = intent.id?.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)
                                    }
                                    onIntent(intent)
                                }, Modifier.fillMaxSize(), focusBranch = navigation.parentId,
                                initialSelection = navigation.selectedId, packet = packet, workspace = workspace
                            )
                        },
                    )
                }
            }
        }
    }
}

internal fun RuleNodeRecord.asBranch() = PolicyNode(
    id = id, parentId = parentId, sortIndex = sortIndex, title = title, enabled = enabled,
    conditions = shownConditions(), otherwise = isElseRule(), detached = parentId == RouteTree.ORPHAN,
    target = vpnBranchTarget(action, pipeName),
)

@Composable
private fun RouteSaveKey(saving: Boolean, save: () -> Unit, modifier: Modifier) {
    val saveLabel = stringResource(if (saving) R.string.saving else R.string.save)
    InstrumentCommand(
        onClick = save, enabled = !saving,
        modifier = modifier.testTag("routes_save").semantics { contentDescription = saveLabel },
    ) {
        Text(saveLabel)
    }
}

@Composable
private fun RoutesLockedCard(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val groupName = state.routingOwnerGroupName.orEmpty()
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(LerNetDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
    ) {
        if (state.routingOwnerGroupId == null && state.fieldErrors.isNotEmpty()) {
            Text(state.fieldErrors.first(), color = MaterialTheme.colorScheme.error)
            InstrumentCommand(
                onClick = { onIntent(RouteEditorIntent.RetryOpen) },
                modifier = Modifier.fillMaxWidth().lernetButton()
            ) { Text(stringResource(R.string.retry)) }
            return@Column
        }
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
            Text(stringResource(R.string.wire_help))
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
        key(editing.id) {
            RuleEditorSheet(
                node = editing,
                nodes = state.nodes,
                namingNodeId = state.namingNodeId,
                fieldErrors = state.fieldErrors,
                rank = RouteFolders.priorityRank(state.nodes, editing),
                isNewDraft = editing.id in state.draftNodeIds,
                changed = state.editorChanged,
                pipes = state.extraPipes,
                locked = state.routesLocked,
                onIntent = onIntent,
            )
        }
    }
    when (val question = state.question) {
        is RouteQuestion.Apply -> {
            val target = question.target
            InstrumentDialog(
                onDismissRequest = { onIntent(question.dismiss()) },
                title = { Text(stringResource(R.string.apply_routes_title)) },
                scroll = rememberScrollState(), text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val mode = stringResource(
                            if (target.mode == RunMode.PROXY) R.string.mode_proxy else R.string.mode_vpn
                        )
                        Text(stringResource(R.string.apply_routes_target, mode, target.name), style = MaterialTheme.typography.titleMedium)
                        if (RouteOwners.isGroup(state.ownerId)) {
                            Text(stringResource(R.string.apply_routes_folder, state.profileName))
                        }
                        Text(stringResource(R.string.apply_routes_body))
                    }
                },
                confirmButton = {
                    InstrumentCommand(onClick = { onIntent(question.accept()) }) {
                        Text(stringResource(R.string.apply_routes_now))
                    }
                },
                dismissButton = {
                    InstrumentAuxKey(onClick = { onIntent(question.dismiss()) }) {
                        Text(stringResource(R.string.apply_routes_later))
                    }
                },
            )
        }
        is RouteQuestion.Join -> {
            val wire = question.wire
            val before = wire.before
            val source = wireSourcePath(before, state.nodes)
            InstrumentDialog(
                onDismissRequest = { onIntent(question.dismiss()) },
                title = { Text(stringResource(R.string.wire_title)) },
                scroll = rememberScrollState(), text = {
                    Text(
                        stringResource(
                            R.string.wire_detail, source,
                            outcomeCaption(before.action, before.pipeName), wire.channel
                        ),
                        Modifier.testTag("wire_confirmation")
                    )
                },
                dismissButton = {
                    InstrumentAuxKey({ onIntent(question.dismiss()) }, Modifier.testTag("wire_stay")) {
                        Text(stringResource(R.string.cancel))
                    }
                },
                confirmButton = {
                    InstrumentCommand({ onIntent(question.accept()) }, Modifier.testTag("wire_place")) {
                        Text(stringResource(R.string.wire_place))
                    }
                }
            )
        }
        is RouteQuestion.Outcome -> {
            val pending = question.change
            val rule = state.nodes.firstOrNull { it.id == pending.nodeId }
            if (rule != null) {
                val destination = when (pending.choice) {
                    OutcomeChoice.AUTO -> stringResource(R.string.action_proxy)
                    OutcomeChoice.DIRECT -> stringResource(R.string.action_direct)
                    OutcomeChoice.BLOCK -> stringResource(R.string.action_block)
                    OutcomeChoice.NAMED -> stringResource(R.string.mode_named)
                    OutcomeChoice.FORK -> stringResource(R.string.route_branch)
                }
                RouteOutcomeDialog(
                    ruleHeadline(rule), destination, pending.children, pending.channel,
                    dismiss = { onIntent(question.dismiss()) }
                ) { keep ->
                    onIntent(if (keep) question.keepBranch() else question.accept())
                }
            }
        }
        is RouteQuestion.Delete -> DeleteNodeDialog(state, question, onIntent)
        is RouteQuestion.Unplug -> EdgeBreakDialog(state, question, onIntent)
        null -> Unit
    }
}

@Composable
private fun DeleteNodeDialog(
    state: RouteEditorUiState,
    question: RouteQuestion.Delete,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val id = question.id
    val item = state.nodes.firstOrNull { it.id == id } ?: return
    val count = descendants(state.nodes, id).size
    InstrumentDialog(
        onDismissRequest = { onIntent(question.dismiss()) },
        title = {
            Text(stringResource(if (item.isElseRule()) R.string.delete_else_title else R.string.delete_rule_title))
        },
        text = {
            val name = ruleHeadline(item)
            Text(
                when {
                    count > 0 -> stringResource(R.string.rule_remove_subtree, name, count)
                    !item.isElseRule() || item.parentId == RouteFolders.ORPHAN -> stringResource(R.string.rule_remove_leaf, name)
                    !RouteFolders.deleteNeedsConfirm(state.nodes, id) -> stringResource(R.string.rule_remove_last_else)
                    else -> stringResource(R.string.delete_else_body)
                },
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            InstrumentAuxKey(onClick = { onIntent(question.accept()) }, Modifier.testTag("route_delete_confirm")) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = { onIntent(question.dismiss()) }, Modifier.testTag("route_delete_stay")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun EdgeBreakDialog(
    state: RouteEditorUiState,
    question: RouteQuestion.Unplug,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val edge = question.edge
    val sourceId = edge.fromId.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)
    val source = state.nodes.firstOrNull { it.id == sourceId }
    val label = source?.let { wireSourcePath(it, state.nodes) }
        ?: SchemaWords.ROOT_TITLE
    val elseEdge = edge.kind == SchemaEdgeKind.TREE
    InstrumentDialog(
        onDismissRequest = { onIntent(question.dismiss()) },
        title = {
            Text(stringResource(if (elseEdge) R.string.edge_else_title else R.string.edge_pipe_title))
        },
        text = {
            val explanation = if (elseEdge) {
                val next = outcomeCaption(source?.action ?: "proxy", "")
                stringResource(R.string.edge_else_body, next)
            } else {
                stringResource(R.string.edge_pipe_body, source?.pipeName.orEmpty())
            }
            Text("$label\n\n$explanation", Modifier.testTag("edge_explanation").verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            InstrumentAuxKey({ onIntent(question.accept()) }, Modifier.testTag("edge_confirm")) {
                Text(stringResource(R.string.edge_break))
            }
        },
        dismissButton = {
            InstrumentAuxKey({ onIntent(question.dismiss()) }, Modifier.testTag("edge_stay")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteTopBar(
    title: String,
    pick: (() -> Unit)?,
    onBack: () -> Unit,
    backEnabled: Boolean,
    branch: String?,
    actions: @Composable RowScope.() -> Unit,
) {
    InstrumentPageBar(
        title = {
            Column(
                Modifier.heightIn(min = 44.dp)
                    .then(
                        if (pick != null) {
                            Modifier.clickable(
                                enabled = backEnabled,
                                onClickLabel = stringResource(R.string.routes_owner_pick), onClick = pick
                            )
                        } else {
                            Modifier
                        }
                    )
                    .testTag("routes_owner"),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    if (branch == null) stringResource(R.string.routes_owner_label) else title,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val name = branch ?: title.ifBlank { stringResource(R.string.routes_title) }
                    BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                        val density = LocalDensity.current
                        val measure = rememberTextMeasurer()
                        val base = MaterialTheme.typography.titleMedium
                        val size = remember(name, density, maxWidth, base) {
                            val limit = with(density) { maxWidth.roundToPx() }
                            listOf(20, 18, 16).firstOrNull {
                                measure.measure(name, style = base.copy(fontSize = it.sp), softWrap = false, maxLines = 1)
                                    .size.width <= limit
                            } ?: 14
                        }
                        Text(
                            name, style = base.copy(fontSize = size.sp, lineHeight = (size + 4).sp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (pick != null) {
                        Text(
                            " ▾", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        navigationIcon = {
            InstrumentIconKey(
                onClick = onBack, enabled = backEnabled,
                modifier = if (branch == null) Modifier else Modifier.testTag("branch-list-back")
            ) {
                Icon(
                    LerNetSymbols.arrowBack(),
                    contentDescription = stringResource(if (branch == null) R.string.back else R.string.expert_branch_parent)
                )
            }
        },
        actions = actions,
        minimumTitleWidth = 104.dp,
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
    changed: Boolean,
    pipes: List<String>,
    locked: Boolean,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    var confirmDiscard by rememberSaveable(node.id) { mutableStateOf(false) }
    val incomplete = !node.isElseRule() && RuleSheetDismiss.shouldDiscardDraft(node.shownConditions(), isNewDraft)
    val requestClose: () -> Unit = {
        if (changed || incomplete) confirmDiscard = true else onIntent(RouteEditorIntent.CloseEditor)
    }
    RuleEditorDialog(
        stringResource(if (node.isElseRule()) R.string.expert_otherwise_title else R.string.expert_editor_heading),
        onDismiss = requestClose,
        errors = { SheetFieldErrors(fieldErrors) },
        actions = {
            InstrumentAuxKey(onClick = requestClose, modifier = Modifier.weight(1f).testTag("route_cancel")) {
                Text(stringResource(if (changed || isNewDraft) R.string.cancel else R.string.close))
            }
            if (!isNewDraft) {
                InstrumentIconKey(
                    onClick = { onIntent(RouteEditorIntent.RequestDelete(node.id)) },
                    modifier = Modifier.testTag("route_delete"),
                ) {
                    Icon(
                        LerNetSymbols.delete(),
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            InstrumentCommand(
                onClick = { onIntent(RouteEditorIntent.DoneEditor) },
                modifier = Modifier.weight(1f).testTag("route_done")
            ) {
                Text(stringResource(R.string.done))
            }
        },
    ) {
        RuleTitleField(node, onIntent)
        if (!node.isElseRule()) {
            ExpertCheckRow(
                R.string.expert_rule_enabled,
                node.enabled,
                enabled = !locked && node.id !in androidInactiveRuleIds(nodes)
            ) {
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
        HorizontalDivider()
        Text(stringResource(R.string.expert_path), style = MaterialTheme.typography.titleMedium)
        ActionChips(node, nodes, namingNodeId, onIntent)
        RouteRuleExtras(node, nodes, namingNodeId, pipes, onIntent)
    }
    if (confirmDiscard) {
        InstrumentDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(if (incomplete) R.string.rule_discard_title else R.string.rule_undo_title)) },
            scroll = rememberScrollState(), text = {
                Text(
                    stringResource(
                        when {
                            incomplete -> R.string.rule_discard_body
                            isNewDraft -> R.string.rule_undo_new
                            else -> R.string.rule_undo_hint
                        }
                    )
                )
            },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    confirmDiscard = false
                    onIntent(RouteEditorIntent.CancelEditor)
                }, modifier = Modifier.testTag("route_undo_confirm")) {
                    Text(stringResource(if (isNewDraft) R.string.rule_discard else R.string.rule_undo_accept))
                }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { confirmDiscard = false }, modifier = Modifier.testTag("route_undo_stay")) {
                    Text(stringResource(R.string.rule_stay))
                }
            },
        )
    }
}

@Composable
private fun SheetFieldErrors(errors: List<String>) {
    if (errors.isEmpty()) return
    val more = if (errors.size > 1) " · " + stringResource(R.string.rule_more_errors, errors.size - 1) else ""
    Text(
        routeFieldErrorText(errors.first()) + more,
        modifier = Modifier.fillMaxWidth().testTag("route_editor_error").semantics {
            liveRegion = LiveRegionMode.Polite
        },
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
    )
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
            modifier = Modifier.fillMaxWidth().testTag("route_title"),
        )
        return
    }
    InstrumentField(
        value = node.title,
        onValueChange = { onIntent(RouteEditorIntent.Update(node.copy(title = it))) },
        label = { Text(stringResource(R.string.field_rule_title)) },
        supportingText = { Text(stringResource(R.string.field_rule_title_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("route_title"),
    )
}

typealias RouteOwnerChoice = SharedRouteOwnerChoice
