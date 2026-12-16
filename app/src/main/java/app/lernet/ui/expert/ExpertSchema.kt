package app.lernet.ui.expert

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.lernet.engine.policy.ExpertIntent
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.PcbLibraryRevision
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.SchemeBackKey
import app.lernet.ui.controls.rememberSchemeTrail
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.routes.BranchCommands
import app.lernet.ui.routes.BranchDocument
import app.lernet.ui.routes.BranchTools
import app.lernet.ui.routes.BranchView
import app.lernet.ui.routes.BranchViews
import app.lernet.ui.routes.PcbWorkspaceActions
import app.lernet.ui.routes.RuleBranchIndex
import app.lernet.ui.routes.RuleBranchWorkspace
import app.lernet.ui.routes.rememberBranchNavigation

@Composable
internal fun ExpertSchema(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier = Modifier,
    onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)? = null,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    links: ExpertSchemaLinks = ExpertSchemaLinks(),
) {
    val runtime = requireNotNull(state.runtime)
    val bundle = requireNotNull(state.inventory)
    val version = ExpertBoardVersion(state)
    val scopeState = rememberSaveable(stateSaver = ExpertScopeSaver) { mutableStateOf<PolicyScope>(PolicyScope.Device) }
    var scope by scopeState
    val policy = runtime.draft
    val dialogs = rememberSchemaDialogs(version, scope, policy, formMemory)
    val trail = rememberSchemeTrail()
    val origin = trail.parent(scope)
    val returning = trail.returning?.takeIf { it.source == scope }
    LaunchedEffect(links.requestedDeviceRule) {
        val id = links.requestedDeviceRule ?: return@LaunchedEffect
        trail.clear()
        scope = PolicyScope.Device
        dialogs.editing = PolicyBranchEditing.displayTree(policy.device).nodes.firstOrNull { it.id == id }
        links.onRuleOpened()
    }
    val scopedTrees = remember(policy.trees) { policy.trees.map { it.scope } }
    val owners = remember(bundle.groups, bundle.profiles, bundle.rules, scopedTrees) { PolicyOwners.library(bundle, scopedTrees) }
    val scopes = owners.scopes
    LaunchedEffect(scopes) {
        if (scope !in scopes) {
            trail.clear()
            scope = PolicyScope.Device
            dialogs.resetOwner()
        }
    }
    val tree = remember(policy, scope) { PolicyBranchEditing.displayTree(ExpertEdits.tree(policy, scope)) }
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
    val session = ExpertSchemaSession(
        runtime, bundle, owners, tree, index, navigation, trail, dialogs,
        ExpertSchemaCommands(scopeState, onIntent, onSaveDraft, formMemory)
    )
    BackHandler(enabled = origin != null && !dialogs.open, onBack = session::backToSource)
    session.Workspace(version, links, modifier)
    session.Overlays(version)
}

@Composable
private fun ExpertSchemaSession.Workspace(version: ExpertBoardVersion, links: ExpertSchemaLinks, modifier: Modifier) {
    val libraryVersion = remember(bundle.groups, bundle.profiles) { PcbLibraryRevision() }
    val catalog = remember(tree, policy, libraryVersion) {
        PcbProbeCatalog(
            tree, policy, libraryVersion, bundle.profiles.associate { it.id to it.name },
            bundle.groups.associate { it.id to it.name }
        )
    }
    Column(modifier) {
        ExpertBoardHeader(version, { dialogs.changes = true }, links.onPathCheck)
        RuleBranchWorkspace(
            BranchDocument(
                scope,
                ownerTitle = owners.name(scope),
                index = index,
                inactive = runtime.inactiveNodeIds,
                targetLabel = { targetTitle(it.target, bundle, policy) },
                compilePacket = {
                    BoardPacketPreview.expert(
                        policy, tree.scope, PolicyMigration.inventory(bundle), RoutePlatform.ANDROID,
                    )
                },
                catalog = catalog,
            ),
            navigation,
            actions = BranchCommands(
                canAdd = { it == null || ExpertEdits.canAddChild(it) },
                onAdd = { add(it) },
                onEdit = { dialogs.editing = it ?: rootOtherwise },
                nodeMenu = { node, close -> ExpertNodeActions(node, tree, nodeCommands(node), close = close) },
                onReorder = { node, direction -> move(node, direction) },
            ),
            tools = BranchTools(onHelp = { dialogs.help = true }, onTransfer = { dialogs.transferOpen = true }),
            views = BranchViews(
                header = { branch, up, actions -> BranchHeader(branch, up, actions) },
                board = { packet, workspace -> Board(packet, workspace) },
            ),
            overlayOpen = dialogs.open,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ExpertSchemaSession.BranchHeader(
    branch: String?,
    up: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
) {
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
        InstrumentAuxKey({ dialogs.chooseScope = true }, Modifier.weight(1f).testTag("expert_schema_scope")) {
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
}

@Composable
private fun ExpertSchemaSession.Board(packet: PcbProbeResult?, workspace: PcbWorkspaceActions) {
    ExpertGraph(
        ExpertGraphSource(
            tree,
            bundle = bundle,
            policy = policy,
            inactive = runtime.inactiveNodeIds,
        ),
        actions = ExpertGraphActions(
            onEdit = { dialogs.editing = it },
            onChannel = { dialogs.openChannel(it) },
            onRoot = { dialogs.editing = rootOtherwise },
            onPosition = { canvasKey, point -> commands.onIntent(ExpertIntent.UpdateLayout(tree.scope, mapOf(canvasKey to point))) },
            onAlign = { commands.onIntent(ExpertIntent.UpdateLayout(tree.scope, clear = true)) },
        ),
        modifier = Modifier.fillMaxSize(),
        selection = ExpertGraphSelection(
            selectedKey = navigation.selectedId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT,
            focusBranch = navigation.parentId,
            onSelect = { canvasKey ->
                navigation.selectedId = index.byId.values.firstOrNull { PolicyCanvasKeys.node(it.id) == canvasKey }?.id
            },
        ),
        trace = ExpertGraphTrace(
            highlightedNodes = packet?.preview?.nodeIds?.toSet().orEmpty(),
            highlightedChannels = packet?.preview?.target?.channelPath?.toSet().orEmpty(),
            highlightRoot = packet?.preview?.selected != null,
            playbackRun = packet?.run,
            packetExit = packet?.preview?.target,
        ),
        workspace = workspace,
    )
}

internal fun canAddMissingOtherwise(tree: PolicyTree, parent: PolicyNode): Boolean {
    val children = tree.nodes.filter { it.parentId == parent.id && !it.detached }
    return children.isNotEmpty() && children.none { PolicyOtherwise.isOtherwise(it) }
}
