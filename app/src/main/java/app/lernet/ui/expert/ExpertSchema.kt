package app.lernet.ui.expert

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.PcbLibraryRevision
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PolicyChannelInputs
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.PolicyReviewKey
import app.lernet.ui.controls.PolicyScopePicker
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.SchemeBackKey
import app.lernet.ui.controls.SchemeVisit
import app.lernet.ui.controls.childScheme
import app.lernet.ui.controls.rememberSchemeTrail
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.routes.BranchView
import app.lernet.ui.routes.RuleBranchHelp
import app.lernet.ui.routes.RuleBranchIndex
import app.lernet.ui.routes.RuleBranchWorkspace
import app.lernet.ui.routes.branchRuleTitle
import app.lernet.ui.routes.rememberBranchNavigation
import app.lernet.ui.routes.rememberSchemeFiles
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Never recreate destructive approval across a rotation or a different template. */
private class BranchRemoval(
    val node: PolicyNode,
    val scope: PolicyScope,
    val base: NetworkPolicy,
    val inventory: TransferBundle,
) {
    val result = ExpertEdits.removeNode(base, scope, node.id)
    val descendants = (ExpertEdits.tree(base, scope).nodes.size - ExpertEdits.tree(result, scope).nodes.size - 1).coerceAtLeast(0)
}

@Composable
internal fun ExpertSchema(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier = Modifier,
    onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)? = null,
    requestedDeviceRule: String? = null,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    onPathCheck: () -> Unit = {},
    onRuleOpened: () -> Unit = {},
) {
    val runtime = requireNotNull(state.runtime)
    val bundle = requireNotNull(state.inventory)
    val version = ExpertBoardVersion(state)
    var scope by rememberSaveable(stateSaver = ExpertScopeSaver) { mutableStateOf<PolicyScope>(PolicyScope.Device) }
    var chooseScope by remember { mutableStateOf(false) }
    val trail = rememberSchemeTrail()
    val origin = trail.parent(scope)
    val returning = trail.returning?.takeIf { it.source == scope }
    var changes by remember(version.hasActions) { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var editing by formMemory.rememberField<PolicyNode?> { null }
    val policy = runtime.draft
    var deleting by remember(scope) { mutableStateOf<BranchRemoval?>(null) }
    var channelTrail by remember(scope, policy.channels) { mutableStateOf(emptyList<String>()) }
    val channelDetail = channelTrail.lastOrNull()
    fun openChannel(id: String) {
        val existing = channelTrail.indexOf(id)
        channelTrail = if (existing < 0) channelTrail + id else channelTrail.take(existing + 1)
    }
    LaunchedEffect(requestedDeviceRule) {
        val id = requestedDeviceRule ?: return@LaunchedEffect
        trail.clear()
        scope = PolicyScope.Device
        editing = PolicyBranchEditing.displayTree(policy.device).nodes.firstOrNull { it.id == id }
        onRuleOpened()
    }
    val scopedTrees = remember(policy.trees) { policy.trees.map { it.scope } }
    val owners = remember(bundle.groups, bundle.profiles, bundle.rules, scopedTrees) { PolicyOwners.library(bundle, scopedTrees) }
    val scopes = owners.scopes
    LaunchedEffect(scopes) {
        if (scope !in scopes) {
            trail.clear()
            scope = PolicyScope.Device
            editing = null
            deleting = null
            channelTrail = emptyList()
        }
    }
    val tree = remember(policy, scope) { PolicyBranchEditing.displayTree(ExpertEdits.tree(policy, scope)) }
    var transferOpen by rememberSaveable(scope) { mutableStateOf(false) }
    if (transferOpen) {
        val choices = owners.choices
        RouteSchemeDialog(scope, owners.name(scope), choices, true, read = { id ->
            RouteScheme.expert(owners.name(id), ExpertEdits.tree(policy, id), policy)
        }, apply = { document ->
            val owner = scope
            val next = withContext(Dispatchers.Default) {
                document.forExpertScope(policy, owner, PolicyMigration.inventory(bundle))
            }
            if (onSaveDraft != null) {
                onSaveDraft(policy, next)?.let {
                    throw InvalidScheme(SchemeIssue.WRITE)
                }
            } else {
                onIntent(ExpertIntent.EditChecked(policy, next))
            }
        }, close = { transferOpen = false }) { rememberSchemeFiles(it) }
    }
    val index = remember(tree.nodes) { RuleBranchIndex(tree.nodes) }
    val navigation = rememberBranchNavigation(
        scope,
        if ((returning ?: origin)?.list == true) BranchView.LIST else BranchView.default
    ) {
        // Restore the actual level before the branch workspace reads it. A nested row
        // can also be opened from the unfolded root, without entering its parent.
        returning?.branch?.takeIf { it in index.byId }?.let { id ->
            val level = returning.level?.takeIf { key -> index.path(id).dropLast(1).any { it.id == key } }
            reveal(level, id)
        }
    }
    LaunchedEffect(navigation) { trail.arrived(scope) }
    fun backToSource() {
        if (origin != null && scope == origin.child && trail.back(origin)) scope = origin.source
    }
    BackHandler(
        enabled = origin != null &&
            !transferOpen &&
            !help &&
            !changes &&
            !chooseScope &&
            editing == null &&
            deleting == null &&
            channelDetail == null
    ) { backToSource() }
    val libraryVersion = remember(bundle.groups, bundle.profiles) { PcbLibraryRevision() }
    val catalog = remember(tree, policy, libraryVersion) {
        PcbProbeCatalog(
            tree, policy, libraryVersion, bundle.profiles.associate { it.id to it.name },
            bundle.groups.associate { it.id to it.name }
        )
    }
    val rootOtherwise = tree.nodes.first { it.parentId == null && !it.detached && PolicyOtherwise.isOtherwise(it) }
    fun add(parent: PolicyNode?) {
        editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent?.id,
            sortIndex = tree.nodes.count { it.parentId == parent?.id },
            target = PolicyBranchEditing.initialChildTarget(tree, parent?.id)
        )
    }
    fun addOtherwise(parent: PolicyNode) {
        editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent.id,
            sortIndex = tree.nodes.count { it.parentId == parent.id }, title = "ИНАЧЕ",
            target = if (PolicyBranchEditing.initialChildTarget(tree, parent.id) == PolicyTarget.Block) {
                PolicyTarget.Block
            } else {
                tree.defaultTarget
            },
            otherwise = true,
        )
    }
    fun move(node: PolicyNode, direction: Int) {
        onIntent(ExpertIntent.EditChecked(policy, ExpertEdits.move(policy, scope, node.id, direction)))
    }
    val nodeMenu: @Composable (PolicyNode?, close: () -> Unit) -> Unit = { node, close ->
        val channel = node?.target as? PolicyTarget.Channel
        val child = owners.childScheme(policy, tree, node)
        ExpertNodeActions(
            node, tree, onAdd = { add(node) }, onOtherwise = { node?.let(::addOtherwise) },
            onMove = { direction -> node?.let { move(it, direction) } },
            onDelete = { node?.let { deleting = BranchRemoval(it, scope, policy, bundle) } },
            onEdit = { editing = node ?: rootOtherwise }, onChannel = channel?.let { { openChannel(it.id) } },
            onChild = if (node == null || child == null) {
                null
            } else {
                (
                    {
                        if (scope == tree.scope) {
                            trail.follow(SchemeVisit(tree.scope, node.id, child, navigation.view == BranchView.LIST, navigation.parentId))
                            scope = child
                        }
                    }
                    )
            },
            close = close
        )
    }
    Column(modifier) {
        ExpertBoardHeader(version, { changes = true }, onPathCheck)
        RuleBranchWorkspace(
            scope, owners.name(scope), index, navigation, runtime.inactiveNodeIds,
            targetLabel = { targetTitle(it.target, bundle, policy) },
            canAdd = { it == null || ExpertEdits.canAddChild(it) }, onAdd = { add(it) },
            onEdit = { editing = it ?: rootOtherwise }, nodeMenu = nodeMenu,
            overlayOpen = editing != null || deleting != null || channelDetail != null || chooseScope || help || changes || transferOpen,
            modifier = Modifier.weight(1f), onReorder = { node, direction -> move(node, direction) },
            compilePacket = {
                BoardPacketPreview.expert(
                    policy, tree.scope, PolicyMigration.inventory(bundle), RoutePlatform.ANDROID,
                )
            },
            catalog = catalog,
            onHelp = { help = true },
            onTransfer = { transferOpen = true },
            header = { branch, up, actions ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    if (up != null) {
                        InstrumentIconKey(up, Modifier.testTag("branch-list-back")) {
                            Icon(LerNetSymbols.arrowBack(), stringResource(R.string.expert_branch_parent))
                        }
                    } else if (origin != null) {
                        SchemeBackKey(owners.name(origin.source)) { backToSource() }
                    }
                    InstrumentAuxKey({ chooseScope = true }, Modifier.weight(1f).testTag("expert_schema_scope")) {
                        Column(Modifier.weight(1f, false)) {
                            if (branch != null) {
                                Text(
                                    owners.name(scope), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Text(
                                branch ?: owners.name(scope),
                                maxLines = if (branch == null && scope != PolicyScope.Device) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(LerNetSymbols.expandMore(), null, Modifier.size(18.dp))
                    }
                    actions()
                }
            },
            board = { packet, workspace ->
                ExpertGraph(
                    tree, bundle, policy, runtime.inactiveNodeIds,
                    onEdit = { editing = it }, onChannel = { openChannel(it) }, onRoot = { editing = rootOtherwise },
                    onPosition = { canvasKey, point -> onIntent(ExpertIntent.UpdateLayout(tree.scope, mapOf(canvasKey to point))) },
                    onAlign = { onIntent(ExpertIntent.UpdateLayout(tree.scope, clear = true)) },
                    modifier = Modifier.fillMaxSize(),
                    focusBranch = navigation.parentId,
                    highlightedNodes = packet?.preview?.nodeIds?.toSet().orEmpty(),
                    highlightedChannels = packet?.preview?.target?.channelPath?.toSet().orEmpty(),
                    highlightRoot = packet?.preview?.selected != null,
                    playbackRun = packet?.run,
                    packetExit = packet?.preview?.target,
                    selectedKey = navigation.selectedId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT,
                    onSelect = { canvasKey ->
                        navigation.selectedId = index.byId.values.firstOrNull { PolicyCanvasKeys.node(it.id) == canvasKey }?.id
                    },
                    workspace = workspace,
                )
            },
        )
    }
    if (changes) {
        InstrumentDialog(
            onDismissRequest = { changes = false },
            title = {
                Text(
                    when {
                        version.errorCount > 0 -> stringResource(R.string.expert_branch_changes_errors, version.errorCount)
                        version.hasActions -> stringResource(R.string.expert_branch_changes)
                        else -> "О схеме"
                    }
                )
            },
            scroll = rememberScrollState(),
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    version.selected?.let { Text("На плате · $it", style = MaterialTheme.typography.titleMedium) }
                    version.details?.let { Text(it) }
                    if (version.hasActions) {
                        ExpertDraftActions(runtime, onIntent, bundle)
                    } else {
                        Text("Выбрать другой шаблон можно на пульте.")
                    }
                }
            },
            confirmButton = {
                InstrumentAuxKey({ changes = false }, Modifier.testTag("expert_schema_done")) {
                    Text(stringResource(R.string.expert_node_accept))
                }
            }
        )
    }
    if (help) RuleBranchHelp(navigation.view) { help = false }

    if (chooseScope) {
        PolicyScopePicker(stringResource(R.string.expert_choose_scope), owners, scope, { chooseScope = false }) {
            if (scope != it) trail.clear()
            scope = it
            chooseScope = false
        }
    }
    editing?.takeIf { scope in scopes }?.let { node ->
        val base by formMemory.rememberField(scope, node.id) { policy }
        ExpertRuleEditor(node, scope, bundle, base, onCommit = { next, candidate ->
            if (onSaveDraft == null) return@ExpertRuleEditor "Сохранение недоступно"
            val old = index.byId[next.id]
            val error = onSaveDraft(base, candidate)
            if (error == null &&
                (old == null || old.parentId != next.parentId || old.detached != next.detached) &&
                navigation.view == BranchView.LIST &&
                !next.detached
            ) {
                navigation.reveal(next.parentId, next.id)
            }
            error
        }, onDismiss = { editing = null }, formMemory = formMemory)
    }
    deleting?.let { offer ->
        val id = offer.node.id
        val current = offer.scope == scope && offer.base == policy && offer.inventory == bundle && offer.result != policy
        var busy by remember(offer) { mutableStateOf(false) }
        var error by remember(offer) { mutableStateOf<String?>(null) }
        val jobs = rememberCoroutineScope()
        val failure = stringResource(R.string.expert_storage_error)
        val blocked = runtime.applying || runtime.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
        InstrumentDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text(stringResource(R.string.expert_branch_delete_title)) },
            scroll = rememberScrollState(), text = {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        branchRuleTitle(offer.node), Modifier.testTag("expert_delete_name"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(scopeTitle(offer.scope, offer.inventory))
                    if (offer.descendants > 0) Text(stringResource(R.string.expert_delete_children, offer.descendants))
                    Text(stringResource(R.string.expert_remove_body))
                    if (!current && !busy) {
                        Text(stringResource(R.string.expert_edit_conflict), color = MaterialTheme.colorScheme.error)
                    } else if (blocked) {
                        Text(stringResource(R.string.expert_external_busy))
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                InstrumentAuxKey(
                    {
                        if (!busy && current && !blocked && deleting === offer && onSaveDraft != null) {
                            busy = true
                            error = null
                            val parent = index.parentId(id)
                            jobs.launch {
                                try {
                                    error = onSaveDraft(offer.base, offer.result)
                                    if (error == null && deleting === offer) {
                                        if (navigation.parentId == id) navigation.level(parent, index)
                                        deleting = null
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    error = failure
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }, modifier = Modifier.testTag("expert_delete_confirm"),
                    enabled = !busy && current && !blocked && onSaveDraft != null
                ) { Text(stringResource(R.string.expert_remove)) }
            },
            dismissButton = {
                InstrumentAuxKey(
                    { if (!busy) deleting = null }, modifier = Modifier.testTag("expert_delete_cancel"),
                    enabled = !busy
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    channelDetail?.let { id ->
        policy.channels.firstOrNull { it.id == id }?.let { channel ->
            val links = remember(policy, id) { PolicyChannelLinks(policy, id) }
            val back = { channelTrail = channelTrail.dropLast(1) }
            InstrumentDialog(
                onDismissRequest = back, title = { Text(stringResource(R.string.expert_channel_incoming)) },
                text = {
                    key(id) {
                        Column(
                            Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                stringResource(R.string.expert_channel, channel.name), Modifier.testTag("expert_channel_title"),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(targetTitle(channel.target, bundle, policy), style = MaterialTheme.typography.titleSmall)
                            PolicyChannelInputs(links, owners) { input ->
                                val source = input.channel
                                if (source != null) {
                                    openChannel(source.id)
                                } else {
                                    val ownerTree = PolicyBranchEditing.displayTree(ExpertEdits.tree(policy, input.owner))
                                    if (scope != input.owner) trail.clear()
                                    scope = input.owner
                                    editing = ownerTree.nodes.firstOrNull { candidate ->
                                        if (input.branch != null) {
                                            candidate.id == input.branch?.id
                                        } else {
                                            candidate.otherwise && candidate.parentId == null && !candidate.detached
                                        }
                                    }
                                    channelTrail = emptyList()
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    InstrumentAuxKey(back, Modifier.testTag("expert_channel_up")) {
                        Text(stringResource(if (channelTrail.size > 1) R.string.expert_channel_previous else R.string.expert_close))
                    }
                },
            )
        }
    }
}

internal fun canAddMissingOtherwise(tree: PolicyTree, parent: PolicyNode): Boolean {
    val children = tree.nodes.filter { it.parentId == parent.id && !it.detached }
    return children.isNotEmpty() && children.none { PolicyOtherwise.isOtherwise(it) }
}

internal fun ExpertRuntimeState.hasPendingPolicy() = appliedRevision != saved.revision ||
    (appliedPolicy != null && appliedPolicy != saved)

@Composable
internal fun ExpertReviewKey(runtime: ExpertRuntimeState, bundle: TransferBundle, modifier: Modifier = Modifier) {
    PolicyReviewKey(
        runtime.appliedPolicy, runtime.saved, runtime.draft,
        profiles = remember(bundle.profiles) { bundle.profiles.associate { it.id to it.name } },
        folders = remember(bundle.groups) { bundle.groups.associate { it.id to it.name } },
        modifier = modifier
    )
}

@Composable
internal fun ExpertDraftActions(runtime: ExpertRuntimeState, onIntent: (ExpertIntent) -> Unit, bundle: TransferBundle) {
    var replacement by remember(runtime.saved, runtime.draft, runtime.appliedPolicy, runtime.tun, bundle) {
        mutableStateOf<ExpertIntent?>(null)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val editingBusy = runtime.applying || runtime.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
        if (runtime.hasDraftChanges || runtime.appliedPolicy != null && runtime.hasPendingPolicy()) {
            ExpertReviewKey(runtime, bundle, Modifier.fillMaxWidth())
        }
        if (runtime.hasDraftChanges) {
            ExpertHint(R.string.expert_draft_hint)
            InstrumentCommand(
                { onIntent(ExpertIntent.SaveDraft) },
                Modifier.fillMaxWidth(),
                enabled = !editingBusy && runtime.draftErrors.isEmpty()
            ) {
                Text(stringResource(R.string.expert_save))
            }
            InstrumentKey(
                { replacement = ExpertIntent.DiscardDraft },
                Modifier.fillMaxWidth().testTag("expert_discard"),
                enabled = !editingBusy
            ) {
                Text(stringResource(R.string.expert_discard))
            }
        }
        val running = runtime.phase == ExpertSessionPhase.RUNNING
        val capabilities = runtime.capabilities
        val live = capabilities.preservesTun && capabilities.atomicRules && capabilities.independentExits
        if (running && runtime.hasPendingPolicy()) {
            InstrumentCommand(
                { onIntent(ExpertIntent.ApplySaved) }, Modifier.fillMaxWidth(),
                enabled = live && !runtime.applying && !runtime.hasDraftChanges,
            ) {
                Text(stringResource(if (runtime.applying) R.string.expert_applying else R.string.expert_apply))
            }
            if (!live) ExpertHint(R.string.expert_hot_unavailable)
        }
        if (runtime.appliedPolicy != null && runtime.draft != runtime.appliedPolicy) {
            InstrumentKey(
                { replacement = ExpertIntent.RestoreAppliedToDraft },
                Modifier.fillMaxWidth().testTag("expert_restore"), enabled = !editingBusy
            ) {
                Text(stringResource(R.string.expert_restore_applied))
            }
        }
        (runtime.errors + runtime.draftErrors).distinct().forEach {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    replacement?.let { action ->
        val discard = action == ExpertIntent.DiscardDraft
        InstrumentDialog(
            onDismissRequest = { replacement = null },
            title = { Text(stringResource(if (discard) R.string.expert_discard_title else R.string.expert_restore_applied)) },
            scroll = rememberScrollState(),
            text = { Text(stringResource(if (discard) R.string.expert_discard_body else R.string.expert_restore_applied_body)) },
            confirmButton = {
                InstrumentCommand(
                    {
                        replacement = null
                        onIntent(action)
                    }, Modifier.testTag("expert_replace_draft"),
                    enabled = !runtime.applying && runtime.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
                ) {
                    Text(stringResource(if (discard) R.string.expert_discard else R.string.expert_restore_applied))
                }
            },
            dismissButton = { InstrumentAuxKey({ replacement = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
