package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.desktop.routeEditorStateSaver
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.PcbLibraryRevision
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.SchemeBackKey
import app.lernet.ui.controls.SchemeVisit
import app.lernet.ui.controls.childScheme
import app.lernet.ui.controls.rememberSchemeFiles
import app.lernet.ui.controls.rememberSchemeTrail
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private data class BranchRemoval(
    val node: PolicyNode,
    val scope: PolicyScope,
    val template: String,
    val revision: Long,
    val inventoryRevision: Long,
    val tree: PolicyTree,
) {
    fun matches(state: ExpertUiState): Boolean {
        if (state.selectedScope != scope ||
            state.selectedTemplateId != template ||
            state.saved.revision != revision ||
            state.inventoryRevision != inventoryRevision
        ) {
            return false
        }
        val current = ExpertPolicyEditing.tree(state.draft, scope)
        return current.nodes == tree.nodes && current.defaultTarget == tree.defaultTarget
    }
}

@Composable
internal fun ExpertRoutes(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier,
    highlightedNodeIds: Set<String> = emptySet(),
    requestedDeviceRule: String? = null,
    onRuleOpened: () -> Unit = {},
) {
    val tree = remember(state.draft, state.selectedScope) {
        PolicyBranchEditing.displayTree(ExpertPolicyEditing.tree(state.draft, state.selectedScope))
    }
    val latestState by rememberUpdatedState(state)
    val owners = rememberPolicyOwners(state)
    val trail = rememberSchemeTrail(state.selectedTemplateId)
    val origin = trail.parent(tree.scope)
    val returning = trail.returning?.takeIf { it.source == tree.scope }
    LaunchedEffect(tree.scope) { trail.arrived(tree.scope) }
    var transferOpen by remember(tree.scope, state.selectedTemplateId) { mutableStateOf(false) }
    if (transferOpen) {
        RouteSchemeDialog(tree.scope, owners.name(tree.scope), owners.choices, true, read = { id ->
            RouteScheme.expert(owners.name(id), ExpertPolicyEditing.tree(state.draft, id), state.draft)
        }, apply = { scheme ->
            val next = withContext(Dispatchers.Default) {
                scheme.forExpertScope(state.draft, tree.scope, state.inventory)
            }
            if (latestState.draft != state.draft || latestState.selectedTemplateId != state.selectedTemplateId) {
                throw InvalidScheme(SchemeIssue.CHANGED)
            }
            val submission = ExpertDraftSubmission.capture(next, state)
            if (next != state.draft || state.error != null) {
                onIntent(submission.intent())
                val response = withTimeoutOrNull(12_000) {
                    snapshotFlow { submission.response(latestState) }
                        .first { it != ExpertDraftResponse.WAITING }
                }
                if (response != ExpertDraftResponse.CONFIRMED) {
                    throw InvalidScheme(SchemeIssue.WRITE)
                }
            }
        }, close = { transferOpen = false }) { rememberSchemeFiles(it) }
    }
    val rootOtherwise = tree.nodes.first { it.parentId == null && !it.detached && PolicyOtherwise.isOtherwise(it) }
    val branches = remember(tree.nodes) { DesktopRuleBranches(tree) }
    var selectedId by rememberSaveable(state.selectedScope, state.selectedTemplateId) {
        mutableStateOf(returning?.branch?.takeIf { it in branches.byId } ?: branches.children[null]?.firstOrNull()?.id)
    }
    var editing by rememberSaveable(state.selectedScope, stateSaver = routeEditorStateSaver<PolicyNode?>()) {
        mutableStateOf<PolicyNode?>(null)
    }
    var deleting by remember(state.selectedScope) { mutableStateOf<BranchRemoval?>(null) }
    fun requestRemoval(node: PolicyNode) {
        if (state.busy || PolicyOtherwise.isOtherwise(node)) return
        deleting = BranchRemoval(
            node, tree.scope, state.selectedTemplateId, state.saved.revision,
            state.inventoryRevision, ExpertPolicyEditing.tree(state.draft, tree.scope)
        )
    }
    var editingChannel by rememberSaveable(state.selectedScope, stateSaver = routeEditorStateSaver<PolicyChannel?>()) {
        mutableStateOf<PolicyChannel?>(null)
    }
    var folderSettings by rememberSaveable(state.selectedScope) { mutableStateOf(false) }
    var profileSettings by rememberSaveable(state.selectedScope) { mutableStateOf(false) }
    var pendingPolicy by remember { mutableStateOf<ExpertDraftSubmission?>(null) }
    var pendingCompletion by remember { mutableStateOf<(() -> Unit)?>(null) }
    val selected = branches.byId[selectedId]
    LaunchedEffect(requestedDeviceRule, state.selectedScope) {
        if (requestedDeviceRule == null) return@LaunchedEffect
        trail.clear()
        if (state.selectedScope != PolicyScope.Device) {
            onIntent(ExpertIntent.SelectScope(PolicyScope.Device))
        } else {
            tree.nodes.find { it.id == requestedDeviceRule }?.let {
                selectedId = it.id
                editing = it
            }
            onRuleOpened()
        }
    }
    fun editPolicy(updated: NetworkPolicy) = onIntent(state.edit(updated))
    val editingOpen = editing != null || deleting != null || editingChannel != null || folderSettings || profileSettings
    var writeError by remember(editingOpen) { mutableStateOf<String?>(null) }
    val visible = writeError?.let { state.copy(error = it) } ?: state
    val editState = if (editingOpen) {
        rememberExpertEditorState(
            visible, tree.scope, editing?.id, deleting?.node?.id,
            editingChannel?.id, folderSettings, profileSettings
        )
    } else {
        state
    }
    val editTree = remember(editState.draft, tree.scope) {
        if (editState.draft == state.draft) {
            tree
        } else {
            PolicyBranchEditing.displayTree(ExpertPolicyEditing.tree(editState.draft, tree.scope))
        }
    }
    fun commitEditor(updated: NetworkPolicy, onComplete: () -> Unit) {
        if (pendingPolicy != null || editState.busy) return
        if ((updated == state.draft || updated == editState.draft) && state.error == null && writeError == null) {
            onComplete()
            return
        }
        writeError = null
        val submission = ExpertDraftSubmission.capture(updated, editState)
        pendingPolicy = submission
        pendingCompletion = onComplete
        onIntent(submission.intent())
    }
    WatchExpertWrite(pendingPolicy, state) { error ->
        writeError = error
        if (error == null) pendingCompletion?.invoke()
        pendingPolicy = null
        pendingCompletion = null
    }
    fun newNode(parent: PolicyNode? = null) {
        editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent?.id,
            sortIndex = tree.nodes.count { it.parentId == parent?.id },
            target = PolicyBranchEditing.initialChildTarget(tree, parent?.id),
        )
    }
    fun newOtherwise(parent: PolicyNode) {
        editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent.id,
            sortIndex = tree.nodes.count { it.parentId == parent.id }, title = "ИНАЧЕ",
            target = if (ExpertPolicyEditing.inheritedProtection(tree, parent.id)) PolicyTarget.Block else tree.defaultTarget,
            otherwise = true,
        )
    }
    val version = remember(state.profiles, state.folders) { PcbLibraryRevision() }
    val catalog = remember(tree, state.draft, version, state.selectedTemplateId) {
        PcbProbeCatalog(
            tree, state.draft, version,
            state.profiles.associate { it.id to it.name }, state.folders.associate { it.id to it.name }, state.selectedTemplateId
        )
    }
    DesktopBranchWorkspace(
        tree, branches, selectedId, { selectedId = it?.id },
        targetName = { ExpertPolicyEditing.targetName(it.target, state) },
        inactiveReason = { ExpertPolicyEditing.inactiveReason(it, tree, state) },
        canAdd = { !state.busy && (it == null || canAddPolicyChild(it)) }, add = { newNode(it) },
        move = { key, point -> onIntent(ExpertIntent.UpdateLayout(tree.scope, mapOf(key to point))) },
        arrange = { onIntent(ExpertIntent.UpdateLayout(tree.scope, emptyMap(), true)) }, modifier = modifier,
        layoutEnabled = !state.busy,
        overlayOpen = editing != null || deleting != null || editingChannel != null || folderSettings || profileSettings || transferOpen,
        edit = { node -> editing = node ?: rootOtherwise },
        delete = { requestRemoval(it) },
        canDelete = { !state.busy && !PolicyOtherwise.isOtherwise(it) },
        menuItems = { close ->
            InstrumentMenuItem(text = { Text("Перенос схемы…") }, enabled = !state.busy, onClick = {
                close()
                transferOpen = true
            })
            InstrumentMenuItem(text = { Text("Новый канал") }, enabled = !state.busy, onClick = {
                close()
                editingChannel = PolicyChannel(
                    UUID.randomUUID().toString(), "", tree.scope,
                    target = if (tree.scope == PolicyScope.Device) PolicyTarget.Block else PolicyTarget.CurrentExit
                )
            })
            if (state.selectedScope is PolicyScope.Folder) {
                InstrumentMenuItem(
                    text = { Text("Политика папки") },
                    enabled = !state.busy,
                    onClick = {
                        close()
                        folderSettings = true
                    }
                )
            }
            if (state.selectedScope is PolicyScope.Profile) {
                InstrumentMenuItem(
                    text = { Text("Холодный старт") },
                    enabled = !state.busy,
                    onClick = {
                        close()
                        profileSettings = true
                    }
                )
            }
        },
        scopePicker = {
            if (origin != null) {
                SchemeBackKey(owners.name(origin.source), enabled = !state.busy) {
                    if (!latestState.busy && latestState.selectedScope == origin.child && trail.back(origin)) {
                        onIntent(ExpertIntent.SelectScope(origin.source))
                    }
                }
            }
            ScopePicker(state, owners) {
                if (it != tree.scope) trail.clear()
                onIntent(ExpertIntent.SelectScope(it))
            }
        },
        reorder = if (state.busy) {
            null
        } else {
            { node, delta ->
                editPolicy(ExpertPolicyEditing.moveNode(state.draft, tree.scope, node.id, delta))
            }
        },
        listBadges = { node ->
            if (node.protected || ExpertPolicyEditing.inheritedProtection(tree, node.parentId)) {
                val inactive = ExpertPolicyEditing.inactiveReason(node, tree, state) != null
                ExpertTag(
                    if (inactive) "Защита здесь не действует" else "Только туннель",
                    if (inactive) ExpertColors.muted else ExpertColors.green
                )
            }
        },
        listExtras = {
            state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.forEach { channel ->
                item(key = PolicyCanvasKeys.channel(channel.id)) {
                    val sources = tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.joinToString { policyNodeTitle(it) }
                    BranchListChannel(channel.name, sources, ExpertPolicyEditing.targetName(channel.target, state)) {
                        editingChannel = channel
                    }
                }
            }
        },
        channels = state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.map { channel ->
            BoardChannel(
                channel.id, channel.name, ExpertPolicyEditing.targetName(channel.target, state),
                tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.map { it.id },
                (channel.target as? PolicyTarget.Channel)?.id
            )
        },
        openChannel = { id -> editingChannel = state.draft.channels.firstOrNull { it.id == id } },
        highlighted = highlightedNodeIds,
        catalog = catalog,
        initialFocus = returning?.level?.takeIf { level ->
            branches.path(selectedId).dropLast(1).any { it.id == level }
        },
        compilePacket = {
            BoardPacketPreview.expert(
                state.draft, tree.scope, state.inventory, RoutePlatform.WINDOWS,
            )
        },
        inspector = { panelModifier, dismissal, actualFocus, changeFocus ->
            val node = selected
            BranchRuleInspector(
                node, branches, panelModifier, dismissal, actualFocus, changeFocus,
                status = node?.let { ExpertPolicyEditing.inactiveReason(it, tree, state) },
                destination = ExpertPolicyEditing.targetName(node?.target ?: rootOtherwise.target, state),
                onEdit = { editing = node ?: rootOtherwise },
                onAdd = if (node == null || canAddPolicyChild(node)) ({ newNode(node) }) else null,
            ) {
                if (node != null) {
                    val child = owners.childScheme(state.draft, tree, node)
                    if (child != null) {
                        MapButton("Открыть дочернюю схему", {
                            if (!latestState.busy && latestState.selectedScope == tree.scope && latestState.draft == state.draft) {
                                trail.follow(SchemeVisit(tree.scope, node.id, child, list = false, level = actualFocus))
                                dismissal.drawer?.invoke()
                                onIntent(ExpertIntent.SelectScope(child))
                            }
                        }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag("branch-scheme-open"))
                    }
                    var more by remember(node.id) { mutableStateOf(false) }
                    if (!PolicyOtherwise.isOtherwise(node) || canAddMissingOtherwise(tree, node)) {
                        Box {
                            MapButton("Действия ▾", { more = true })
                            InstrumentMenu(more, { more = false }) {
                                if (canAddMissingOtherwise(tree, node)) {
                                    InstrumentMenuItem(
                                        enabled = !state.busy, text = { Text("Добавить ИНАЧЕ") },
                                        onClick = {
                                            more = false
                                            newOtherwise(node)
                                            dismissal.drawer?.invoke()
                                        }
                                    )
                                }
                                if (!PolicyOtherwise.isOtherwise(node)) {
                                    listOf(-1 to "Выше", 1 to "Ниже").forEach { (delta, label) ->
                                        InstrumentMenuItem(
                                            text = { Text(label) },
                                            enabled = !state.busy &&
                                                canMovePolicyNode(tree, node, delta),
                                            onClick = {
                                                more = false
                                                editPolicy(ExpertPolicyEditing.moveNode(state.draft, tree.scope, node.id, delta))
                                            }
                                        )
                                    }
                                    InstrumentMenuItem(
                                        enabled = !state.busy,
                                        text = { Text(if (node.enabled) "Выключить ветку" else "Включить ветку") },
                                        onClick = {
                                            more = false
                                            editPolicy(
                                                ExpertPolicyEditing.putNode(state.draft, tree.scope, node.copy(enabled = !node.enabled))
                                            )
                                        }
                                    )
                                    InstrumentMenuItem(
                                        enabled = !state.busy, text = { Text("Удалить", color = ExpertColors.red) },
                                        onClick = {
                                            more = false
                                            requestRemoval(node)
                                            dismissal.drawer?.invoke()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
    editing?.let { node ->
        ExpertRuleEditor(node, editTree, editState, { editing = null }, pendingPolicy != null) { updated ->
            val policy = ExpertPolicyEditing.putNode(editState.draft, tree.scope, updated)
            commitEditor(policy) {
                selectedId = updated.id
                editing = null
            }
        }
    }
    deleting?.let { removal ->
        val node = removal.node
        val descendants = ExpertPolicyEditing.descendants(removal.tree, node.id).size - 1
        val stale = pendingPolicy == null && !removal.matches(state)
        val changed = "Схема изменилась. Отмените удаление и проверьте ветку ещё раз."
        ExpertConfirm(
            "Удалить ветку?",
            policyNodeTitle(node) + "\n\n" + if (stale) {
                changed
            } else {
                (
                    when {
                        descendants > 0 ->
                            "Дочерние правила тоже будут удалены ($descendants). " +
                                "Изменение останется в черновике до сохранения."
                        else -> "Изменение останется в черновике. Если это последнее дочернее правило, родитель снова станет конечным."
                    }
                    ) + editState.error?.let { "\n$it" }.orEmpty()
            },
            if (pendingPolicy != null) "Удаляем…" else "Удалить", {
                if (removal.matches(latestState) && !latestState.busy) {
                    commitEditor(
                        ExpertPolicyEditing.deleteNode(editState.draft, tree.scope, node.id)
                    ) {
                        selectedId = null
                        deleting = null
                    }
                }
            }, { if (pendingPolicy == null) deleting = null }, pending = pendingPolicy != null,
            enabled = !stale && !editState.busy,
        )
    }
    editingChannel?.let { channel ->
        ExpertChannelEditor(channel, editState, { editingChannel = null }, { changed ->
            commitEditor(ExpertPolicyEditing.putChannel(editState.draft, changed)) {
                editingChannel = null
            }
        }, {
            if (ExpertPolicyEditing.channelReferenceCount(editState.draft, channel.id) == 0) {
                commitEditor(ExpertPolicyEditing.deleteChannel(editState.draft, channel.id)) { editingChannel = null }
            }
        }, pendingPolicy != null, current = state.draft)
    }
    if (folderSettings) {
        (state.selectedScope as? PolicyScope.Folder)?.let { scope ->
            ExpertFolderEditor(scope.id, editState, { folderSettings = false }, pendingPolicy != null) { changed ->
                commitEditor(PolicyEditing.putFolder(editState.draft, changed)) { folderSettings = false }
            }
        }
    }
    if (profileSettings) {
        (state.selectedScope as? PolicyScope.Profile)?.let { scope ->
            ExpertProfileLifecycleEditor(scope.id, editState, { profileSettings = false }, pendingPolicy != null) { changed ->
                commitEditor(PolicyEditing.putProfile(editState.draft, changed)) { profileSettings = false }
            }
        }
    }
}

@Composable
internal fun ExpertGraph(
    sourceTree: PolicyTree,
    state: ExpertUiState,
    modifier: Modifier,
    highlightedNodeIds: Set<String>,
    highlightedRoot: Boolean,
    highlightedDefaultTarget: Boolean,
    possiblePath: Boolean,
) {
    val tree = remember(sourceTree) { PolicyBranchEditing.displayTree(sourceTree) }
    val branches = remember(tree) { DesktopRuleBranches(tree) }
    val defaultNode = branches.children[null].orEmpty().firstOrNull(PolicyOtherwise::isOtherwise)
    val highlighted = if (highlightedDefaultTarget && defaultNode != null) highlightedNodeIds + defaultNode.id else highlightedNodeIds
    val channels = state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.map { channel ->
        BoardChannel(
            channel.id, channel.name, ExpertPolicyEditing.targetName(channel.target, state),
            tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.map(PolicyNode::id),
            (channel.target as? PolicyTarget.Channel)?.id
        )
    }
    RuleBranchMap(
        tree = tree, branches = branches,
        targetName = { policyNodeTargetLabel(it, tree, state) },
        inactiveReason = { ExpertPolicyEditing.inactiveReason(it, tree, state) },
        focusId = null, selectedId = null, expanded = branches.children.keys.filterNotNull().toSet(),
        collapsedOrigin = false, cameraRequest = highlighted.hashCode(), select = {}, fold = {}, move = { _, _ -> },
        channels = channels, selectedChannel = null, openChannel = {}, highlighted = highlighted,
        packet = null, layoutEnabled = false, arrange = {}, modifier = modifier,
        highlightInput = highlightedRoot, tentative = possiblePath, foldEnabled = false,
    )
}

private fun canAddPolicyChild(node: PolicyNode): Boolean = PolicyOtherwise.isOtherwise(node) ||
    (node.target !is PolicyTarget.Profile && node.target !is PolicyTarget.Folder && node.target !is PolicyTarget.Channel)

internal fun policyNodeTitle(node: PolicyNode): String = if (PolicyOtherwise.isOtherwise(node)) {
    node.title.takeIf { it.isNotBlank() && !it.trim().equals("ИНАЧЕ", true) }?.let { "ИНАЧЕ · $it" } ?: "ИНАЧЕ"
} else {
    node.title.ifBlank { "Без названия" }
}

internal fun policyNodeTargetLabel(node: PolicyNode, tree: PolicyTree, state: ExpertUiState): String =
    if (tree.nodes.any { it.parentId == node.id && !it.detached }) {
        "Продолжить по дочерним веткам"
    } else {
        ExpertPolicyEditing.targetName(node.target, state)
    }

private fun canMovePolicyNode(tree: PolicyTree, node: PolicyNode, delta: Int): Boolean {
    if (PolicyOtherwise.isOtherwise(node)) return false
    val siblings = tree.nodes.filter { it.parentId == node.parentId }.sortedWith(compareBy<PolicyNode> { it.sortIndex }.thenBy { it.id })
    val destination = siblings.getOrNull(siblings.indexOfFirst { it.id == node.id } + delta)
    return destination != null && !PolicyOtherwise.isOtherwise(destination)
}

private fun canAddMissingOtherwise(tree: PolicyTree, parent: PolicyNode): Boolean {
    val children = tree.nodes.filter { it.parentId == parent.id && !it.detached }
    return children.isNotEmpty() && children.none { PolicyOtherwise.isOtherwise(it) }
}
