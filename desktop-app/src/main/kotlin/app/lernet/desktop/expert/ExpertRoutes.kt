package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.desktop.InspectorDismissal
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyChannel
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
import app.lernet.ui.controls.SchemeTarget
import app.lernet.ui.controls.SchemeVisit
import app.lernet.ui.controls.childScheme
import app.lernet.ui.controls.rememberSchemeFiles
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun ExpertRoutes(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier,
    highlightedNodeIds: Set<String> = emptySet(),
    requestedDeviceRule: String? = null,
    onRuleOpened: () -> Unit = {},
) {
    val scheme = expertScheme(state, onIntent)
    scheme.DeviceRule(requestedDeviceRule, onRuleOpened)
    scheme.Transfer()
    scheme.Workspace(modifier, highlightedNodeIds)
    scheme.Editors()
}

@Composable
private fun ExpertScheme.DeviceRule(requestedDeviceRule: String?, onRuleOpened: () -> Unit) {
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
}

@Composable
private fun ExpertScheme.Transfer() {
    if (transferOpen) {
        RouteSchemeDialog(
            SchemeTarget(
                tree.scope,
                title = owners.name(tree.scope),
                sources = owners.choices,
                expert = true,
            ),
            read = { id ->
                RouteScheme.expert(owners.name(id), ExpertPolicyEditing.tree(state.draft, id), state.draft)
            },
            apply = { scheme ->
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
            },
            close = { transferOpen = false },
        ) { rememberSchemeFiles(it) }
    }
}

@Composable
private fun ExpertScheme.Workspace(modifier: Modifier, highlightedNodeIds: Set<String>) {
    val version = remember(state.profiles, state.folders) { PcbLibraryRevision() }
    val catalog = remember(tree, state.draft, version, state.selectedTemplateId) {
        PcbProbeCatalog(
            tree, state.draft, version,
            state.profiles.associate { it.id to it.name }, state.folders.associate { it.id to it.name }, state.selectedTemplateId
        )
    }
    DesktopBranchWorkspace(
        BranchBoard(
            tree,
            branches = branches,
            targetName = { ExpertPolicyEditing.targetName(it.target, state) },
            inactiveReason = { ExpertPolicyEditing.inactiveReason(it, tree, state) },
            highlighted = highlightedNodeIds,
            initialFocus = returning?.level?.takeIf { level ->
                branches.path(selectedId).dropLast(1).any { it.id == level }
            },
        ),
        BranchSelection(
            selectedId,
            onSelect = { selectedId = it?.id },
            channels = state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.map { channel ->
                BoardChannel(
                    channel.id, channel.name, ExpertPolicyEditing.targetName(channel.target, state),
                    tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.map { it.id },
                    (channel.target as? PolicyTarget.Channel)?.id
                )
            },
            openChannel = { id -> editingChannel = state.draft.channels.firstOrNull { it.id == id } },
        ),
        commands = commands(),
        chrome = chrome(),
        options = BranchOptions(
            layoutEnabled = !state.busy,
            overlayOpen = editingOpen || transferOpen,
            compilePacket = {
                BoardPacketPreview.expert(
                    state.draft, tree.scope, state.inventory, RoutePlatform.WINDOWS,
                )
            },
            catalog = catalog,
        ),
        modifier = modifier,
    )
}

private fun ExpertScheme.commands() = BranchCommands(
    canAdd = { !state.busy && (it == null || canAddPolicyChild(it)) },
    add = { newNode(it) },
    move = { key, point -> onIntent(ExpertIntent.UpdateLayout(tree.scope, mapOf(key to point))) },
    arrange = { onIntent(ExpertIntent.UpdateLayout(tree.scope, emptyMap(), true)) },
    edit = { node -> editing = node ?: rootOtherwise },
    delete = { requestRemoval(it) },
    canDelete = { !state.busy && !PolicyOtherwise.isOtherwise(it) },
    reorder = if (state.busy) {
        null
    } else {
        { node, delta ->
            editPolicy(ExpertPolicyEditing.moveNode(state.draft, tree.scope, node.id, delta))
        }
    },
)

private fun ExpertScheme.chrome() = BranchChrome(
    menuItems = { close -> Menu(close) },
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
    listExtras = {
        state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.forEach { channel ->
            item(key = PolicyCanvasKeys.channel(channel.id)) {
                val sources = tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }
                    .joinToString { policyNodeTitle(it) }
                BranchListChannel(channel.name, sources, ExpertPolicyEditing.targetName(channel.target, state)) {
                    editingChannel = channel
                }
            }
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
    inspector = { panel, dismissal, actualFocus, changeFocus ->
        Inspector(panel, dismissal, actualFocus, changeFocus)
    }
)

@Composable
private fun ExpertScheme.Menu(close: () -> Unit) {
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
}

@Composable
private fun ExpertScheme.Inspector(
    panelModifier: Modifier,
    dismissal: InspectorDismissal,
    actualFocus: String?,
    changeFocus: (String?) -> Unit,
) {
    val node = selected
    BranchRuleInspector(
        InspectedRule(
            node,
            branches = branches,
            status = node?.let { ExpertPolicyEditing.inactiveReason(it, tree, state) },
            destination = ExpertPolicyEditing.targetName(node?.target ?: rootOtherwise.target, state),
        ),
        panelModifier,
        dismissal,
        controls = RuleInspectorActions(
            focusId = actualFocus,
            go = changeFocus,
            onEdit = { editing = node ?: rootOtherwise },
            onAdd = if (node == null || canAddPolicyChild(node)) ({ newNode(node) }) else null,
        ),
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
            NodeActions(node, dismissal)
        }
    }
}

@Composable
private fun ExpertScheme.NodeActions(node: PolicyNode, dismissal: InspectorDismissal) {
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
                    Actions(node, dismissal) { more = false }
                }
            }
        }
    }
}

@Composable
private fun ExpertScheme.Actions(node: PolicyNode, dismissal: InspectorDismissal, close: () -> Unit) {
    listOf(-1 to "Выше", 1 to "Ниже").forEach { (delta, label) ->
        InstrumentMenuItem(
            text = { Text(label) },
            enabled = !state.busy &&
                canMovePolicyNode(tree, node, delta),
            onClick = {
                close()
                editPolicy(ExpertPolicyEditing.moveNode(state.draft, tree.scope, node.id, delta))
            }
        )
    }
    InstrumentMenuItem(
        enabled = !state.busy,
        text = { Text(if (node.enabled) "Выключить ветку" else "Включить ветку") },
        onClick = {
            close()
            editPolicy(
                ExpertPolicyEditing.putNode(state.draft, tree.scope, node.copy(enabled = !node.enabled))
            )
        }
    )
    InstrumentMenuItem(
        enabled = !state.busy, text = { Text("Удалить", color = ExpertColors.red) },
        onClick = {
            close()
            requestRemoval(node)
            dismissal.drawer?.invoke()
        }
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
