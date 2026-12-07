package app.lernet.desktop.expert

import app.lernet.config.transfer.RouteScheme
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.rememberSchemeFiles
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import app.lernet.desktop.routeEditorStateSaver
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import java.util.UUID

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
    var transferOpen by remember(tree.scope) { mutableStateOf(false) }
    if (transferOpen) {
        val scopes = listOf(PolicyScope.Device) + state.folders.map { PolicyScope.Folder(it.id) } + state.profiles.map { PolicyScope.Profile(it.id) }
        val choices = scopes.map { it to ExpertPolicyEditing.scopeName(it, state) }
        RouteSchemeDialog(tree.scope, ExpertPolicyEditing.scopeName(tree.scope, state), choices, true, read = { id ->
            RouteScheme.expert(ExpertPolicyEditing.scopeName(id, state), ExpertPolicyEditing.tree(state.draft, id), state.draft)
        }, apply = { scheme ->
            onIntent(ExpertIntent.EditPolicy(scheme.forExpertScope(state.draft, tree.scope, state.inventory)))
        }, close = { transferOpen = false }) { rememberSchemeFiles(it) }
    }
    val rootOtherwise = tree.nodes.first { it.parentId == null && !it.detached && PolicyOtherwise.isOtherwise(it) }
    val branches = remember(tree.nodes) { DesktopRuleBranches(tree) }
    var selectedId by rememberSaveable(state.selectedScope) { mutableStateOf(branches.children[null]?.firstOrNull()?.id) }
    var editing by rememberSaveable(state.selectedScope, stateSaver = routeEditorStateSaver<PolicyNode?>()) {
        mutableStateOf<PolicyNode?>(null)
    }
    var deleting by remember(state.selectedScope) { mutableStateOf<PolicyNode?>(null) }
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
    fun editPolicy(updated: app.lernet.routing.policy.NetworkPolicy) = onIntent(ExpertIntent.EditPolicy(updated))
    fun commitEditor(updated: app.lernet.routing.policy.NetworkPolicy, onComplete: () -> Unit) {
        if (updated == state.draft && state.error == null) {
            onComplete()
            return
        }
        pendingPolicy = ExpertDraftSubmission.capture(updated, state)
        pendingCompletion = onComplete
        editPolicy(updated)
    }
    LaunchedEffect(state.draft, state.error, state.events.lastOrNull()?.id, pendingPolicy) {
        when (pendingPolicy?.response(state)) {
            ExpertDraftResponse.CONFIRMED -> {
                pendingCompletion?.invoke()
                pendingPolicy = null
                pendingCompletion = null
            }
            ExpertDraftResponse.FAILED -> {
                pendingPolicy = null
                pendingCompletion = null
            }
            ExpertDraftResponse.WAITING, null -> Unit
        }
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
    DesktopBranchWorkspace(
        tree, branches, selectedId, { selectedId = it?.id },
        targetName = { ExpertPolicyEditing.targetName(it.target, state) },
        inactiveReason = { ExpertPolicyEditing.inactiveReason(it, tree, state) },
        canAdd = { !state.busy && (it == null || canAddPolicyChild(it)) }, add = ::newNode,
        move = { key, point -> onIntent(ExpertIntent.UpdateLayout(tree.scope, mapOf(key to point))) },
        arrange = { onIntent(ExpertIntent.UpdateLayout(tree.scope, emptyMap(), true)) }, modifier = modifier,
        layoutEnabled = !state.busy, overlayOpen = editing != null || deleting != null || editingChannel != null || folderSettings || profileSettings || transferOpen,
        edit = { node -> editing = node ?: rootOtherwise },
        delete = { deleting = it },
        canDelete = { !state.busy && !PolicyOtherwise.isOtherwise(it) },
        menuItems = { close ->
            InstrumentMenuItem(text = { Text("Перенос схемы…") }, enabled = !state.busy, onClick = { close(); transferOpen = true })
            InstrumentMenuItem(text = { Text("Новый канал") }, enabled = !state.busy, onClick = {
                close()
                editingChannel = PolicyChannel(UUID.randomUUID().toString(), "", tree.scope,
                    target = if (tree.scope == PolicyScope.Device) PolicyTarget.Direct else PolicyTarget.CurrentExit)
            })
            if (state.selectedScope is PolicyScope.Folder) InstrumentMenuItem(text = { Text("Политика папки") }, onClick = { close(); folderSettings = true })
            if (state.selectedScope is PolicyScope.Profile) InstrumentMenuItem(text = { Text("Холодный старт") }, onClick = { close(); profileSettings = true })
        },
        scopePicker = { ScopePicker(state) { onIntent(ExpertIntent.SelectScope(it)) } },
        reorder = { node, delta -> editPolicy(ExpertPolicyEditing.moveNode(state.draft, tree.scope, node.id, delta)) },
        listBadges = { node ->
            if (node.protected || ExpertPolicyEditing.inheritedProtection(tree, node.parentId)) {
                val inactive = ExpertPolicyEditing.inactiveReason(node, tree, state) != null
                ExpertTag(if (inactive) "Защита здесь не действует" else "Только туннель",
                    if (inactive) ExpertColors.muted else ExpertColors.green)
            }
        },
        listExtras = {
            state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.forEach { channel ->
                item(key = PolicyCanvasKeys.channel(channel.id)) {
                    val sources = tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.joinToString { policyNodeTitle(it) }
                    BranchListChannel(channel.name, sources, ExpertPolicyEditing.targetName(channel.target, state)) { editingChannel = channel }
                }
            }
        },
        channels = state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.map { channel ->
            BoardChannel(channel.id, channel.name, ExpertPolicyEditing.targetName(channel.target, state),
                tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.map { it.id },
                (channel.target as? PolicyTarget.Channel)?.id)
        },
        openChannel = { id -> editingChannel = state.draft.channels.firstOrNull { it.id == id } },
        highlighted = highlightedNodeIds,
        compilePacket = { app.lernet.routing.policy.BoardPacketPreview.expert(
            state.draft, tree.scope, state.inventory, app.lernet.routing.RoutePlatform.WINDOWS,
        ) },
        inspector = { panelModifier, dismissal, actualFocus, changeFocus ->
            val node = selected
            BranchRuleInspector(node, branches, panelModifier, dismissal, actualFocus, changeFocus,
                status = node?.let { ExpertPolicyEditing.inactiveReason(it, tree, state) },
                destination = ExpertPolicyEditing.targetName(node?.target ?: rootOtherwise.target, state),
                onEdit = { editing = node ?: rootOtherwise },
                onAdd = if (node == null || canAddPolicyChild(node)) ({ newNode(node) }) else null,
            ) {
                if (node != null) {
                    val referencedScope = when (val target = node.target) {
                        is PolicyTarget.Profile -> target.routeScope
                        is PolicyTarget.Folder -> target.routeScope
                        else -> null
                    }
                    if (referencedScope != null) MapButton("Открыть дочернюю схему", { onIntent(ExpertIntent.SelectScope(referencedScope)) })
                    var more by remember(node.id) { mutableStateOf(false) }
                    if (!PolicyOtherwise.isOtherwise(node) || canAddMissingOtherwise(tree, node)) Box {
                        MapButton("Действия ▾", { more = true })
                        InstrumentMenu(more, { more = false }) {
                            if (canAddMissingOtherwise(tree, node)) InstrumentMenuItem(text = { Text("Добавить ИНАЧЕ") },
                                onClick = { more = false; newOtherwise(node); dismissal.drawer?.invoke() })
                            if (!PolicyOtherwise.isOtherwise(node)) {
                                listOf(-1 to "Выше", 1 to "Ниже").forEach { (delta, label) ->
                                    InstrumentMenuItem(text = { Text(label) }, enabled = canMovePolicyNode(tree, node, delta),
                                        onClick = { more = false; editPolicy(ExpertPolicyEditing.moveNode(state.draft, tree.scope, node.id, delta)) })
                                }
                                InstrumentMenuItem(text = { Text(if (node.enabled) "Выключить ветку" else "Включить ветку") },
                                    onClick = { more = false; editPolicy(ExpertPolicyEditing.putNode(state.draft, tree.scope, node.copy(enabled = !node.enabled))) })
                                InstrumentMenuItem(text = { Text("Удалить", color = ExpertColors.red) },
                                    onClick = { more = false; deleting = node; dismissal.drawer?.invoke() })
                            }
                        }
                    }
                }

            }
        },
    )
    editing?.let { node ->
        ExpertRuleEditor(node, tree, state, onIntent, { editing = null }, pendingPolicy != null) { updated ->
            val policy = ExpertPolicyEditing.ensureTargetTree(ExpertPolicyEditing.putNode(state.draft, tree.scope, updated), updated.target)
            commitEditor(policy) { selectedId = updated.id; editing = null }
        }
    }
    deleting?.let { node ->
        val descendants = ExpertPolicyEditing.descendants(tree, node.id).size - 1
        ExpertConfirm(
            "Удалить «${node.title.ifBlank { "Правило" }}»?",
            if (descendants > 0) {
                "Будут удалены и дочерние правила: $descendants. Изменение останется в черновике до сохранения."
            } else {
                "Изменение останется в черновике. Если это последний ребёнок, родитель снова станет конечным правилом."
            },
            "Удалить", {
                editPolicy(ExpertPolicyEditing.deleteNode(state.draft, tree.scope, node.id))
                selectedId = null
                deleting = null
            }, { deleting = null }
        )
    }
    editingChannel?.let { channel ->
        ExpertChannelEditor(channel, state, { editingChannel = null }, { changed ->
            commitEditor(ExpertPolicyEditing.putChannel(state.draft, changed)) {
                editingChannel = null
            }
        }, {
            if (ExpertPolicyEditing.channelReferenceCount(state.draft, channel.id) == 0) {
                editPolicy(ExpertPolicyEditing.deleteChannel(state.draft, channel.id))
                editingChannel = null
            }
        }, pendingPolicy != null)
    }
    if (folderSettings) {
        (state.selectedScope as? PolicyScope.Folder)?.let { scope ->
            ExpertFolderEditor(scope.id, state, { folderSettings = false }, pendingPolicy != null) { changed ->
                commitEditor(
                    state.draft.copy(
                        folderPolicies = state.draft.folderPolicies.filterNot {
                            it.folderId == changed.folderId
                        } + changed
                    )
                ) {
                    folderSettings = false
                }
            }
        }
    }
    if (profileSettings) {
        (state.selectedScope as? PolicyScope.Profile)?.let { scope ->
            ExpertProfileLifecycleEditor(scope.id, state, { profileSettings = false }, pendingPolicy != null) { changed ->
                commitEditor(
                    state.draft.copy(
                        profilePolicies = state.draft.profilePolicies.filterNot {
                            it.profileId == changed.profileId
                        } + changed
                    )
                ) {
                    profileSettings = false
                }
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
        BoardChannel(channel.id, channel.name, ExpertPolicyEditing.targetName(channel.target, state),
            tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.map(PolicyNode::id),
            (channel.target as? PolicyTarget.Channel)?.id)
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
