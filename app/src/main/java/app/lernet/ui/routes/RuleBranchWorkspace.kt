package app.lernet.ui.routes

import app.lernet.ui.controls.RoutePresentation
import app.lernet.ui.controls.RouteViewSelector
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeReadout
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.routing.ConnectionNetworkSelector

internal typealias BranchView = RoutePresentation

@Stable
internal class BranchNavigation(initial: BranchView) {
    var view by mutableStateOf(initial)
    var parentId by mutableStateOf<String?>(null)
    var selectedId by mutableStateOf<String?>(null)
    var revealId by mutableStateOf<String?>(null)

    fun level(id: String?, index: RuleBranchIndex) {
        parentId = id
        selectedId = index.children(id).firstOrNull()?.id ?: id
        revealId = null
    }

    fun reveal(parent: String?, child: String) {
        parentId = parent
        selectedId = child
        revealId = child
    }

    fun back(index: RuleBranchIndex): Boolean {
        val previous = parentId ?: return false
        reveal(index.parentId(previous), previous)
        return true
    }
}

private val navigationSaver = listSaver<BranchNavigation, Any?>(
    save = { listOf(it.view.name, it.parentId, it.selectedId, it.revealId) },
    restore = { values ->
        BranchNavigation(BranchView.restore(values[0] as? String)).apply {
            parentId = values[1] as String?
            selectedId = values[2] as String?
            revealId = values[3] as String?
        }
    },
)

@Composable
internal fun rememberBranchNavigation(owner: Any, initial: BranchView = BranchView.default): BranchNavigation =
    rememberSaveable(owner, saver = navigationSaver) { BranchNavigation(initial) }

@Composable
internal fun RuleBranchWorkspace(
    owner: Any,
    ownerTitle: String,
    index: RuleBranchIndex,
    navigation: BranchNavigation,
    inactive: Set<String>,
    targetLabel: @Composable (PolicyNode) -> String,
    canAdd: (PolicyNode?) -> Boolean,
    onAdd: (PolicyNode?) -> Unit,
    onEdit: (PolicyNode?) -> Unit,
    nodeMenu: @Composable (PolicyNode?) -> Unit,
    overlayOpen: Boolean,
    modifier: Modifier = Modifier,
    onReorder: ((PolicyNode, Int) -> Unit)? = null,
    compilePacket: () -> PolicyProgram,
    packetNetworks: List<ConnectionNetworkSelector>,
    header: @Composable (showSearch: () -> Unit) -> Unit,
    board: @Composable (PcbProbeResult?) -> Unit,
) {
    var path by rememberSaveable(owner) { mutableStateOf(false) }
    var search by rememberSaveable(owner) { mutableStateOf(false) }
    var probing by rememberSaveable(owner) { mutableStateOf(false) }
    var packet by androidx.compose.runtime.remember(owner, index) { mutableStateOf<PcbProbeResult?>(null) }
    var packetRun by androidx.compose.runtime.remember(owner) { androidx.compose.runtime.mutableIntStateOf(0) }
    val parent = index.byId[navigation.parentId]
    LaunchedEffect(index) {
        if (parent == null) navigation.parentId = null
        if (navigation.selectedId !in index.byId) navigation.selectedId = parent?.id
    }
    fun open(node: PolicyNode) {
        if (index.children(node.id).isNotEmpty()) {
            navigation.level(node.id, index)
        } else {
            navigation.selectedId = node.id
            onEdit(node)
        }
    }
    BackHandler(enabled = !overlayOpen && !path && !search && !probing && parent != null) {
        navigation.back(index)
    }
    val listStates = key(owner) { rememberSaveableStateHolder() }
    Column(modifier) {
        header { search = true }
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (parent != null) {
                InstrumentIconKey({ navigation.back(index) }, Modifier.testTag("branch-list-back")) {
                    Icon(
                        LerNetSymbols.arrowBack(),
                        stringResource(R.string.expert_branch_parent)
                    )
                }
            }
            Text(
                parent?.let { branchRuleTitle(it) } ?: if (navigation.view == BranchView.MAP) "Плата маршрутов"
                    else stringResource(R.string.expert_branch_root_title),
                Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (parent != null || navigation.view == BranchView.LIST) InstrumentAuxKey({ path = true }, Modifier.testTag("branch-path")) {
                Text(stringResource(R.string.expert_branch_path, index.path(parent?.id).size + 1), maxLines = 1)
            }
            if (navigation.view == BranchView.MAP && parent == null) {
                InstrumentCommand({ probing = true }, Modifier.testTag("pcb-probe-open")) { Text("Тест пути") }
            }
        }
        RouteViewSelector(navigation.view, { navigation.view = it }, modifier = Modifier.padding(vertical = 2.dp))
        HorizontalDivider()
        when (navigation.view) {
            BranchView.LIST -> listStates.SaveableStateProvider(parent?.id?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT) {
                RuleBranchList(
                    index, parent, navigation.selectedId, targetLabel, canAdd(parent), inactive,
                    ::open, { onAdd(parent) }, nodeMenu, navigation.revealId, { navigation.revealId = null },
                    Modifier.weight(1f).fillMaxWidth(), onReorder
                )
            }
            BranchView.MAP -> {
                listStates.SaveableStateProvider("route-board") {
                    Box(Modifier.weight(1f).fillMaxWidth()) { board(packet) }
                }
                PcbProbeReadout(packet, Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                val selected = index.byId[navigation.selectedId]
                BranchSelection(selected?.let { branchRuleTitle(it) } ?: ownerTitle,
                    selected?.let { branchRuleCondition(it) } ?: app.lernet.engine.text.SchemaWords.ROOT_SUBTITLE,
                    selected?.takeIf { it != parent && index.children(it.id).isNotEmpty() }?.let { { navigation.level(it.id, index) } },
                    selected != null, actions = { nodeMenu(selected) }) { onEdit(selected) }
            }
        }
    }
    if (probing) PcbPacketDialog(packetNetworks, compilePacket, onResult = { result ->
        probing = false
        packet = PcbProbeResult(result, ++packetRun)
    }, onDismiss = { probing = false })
    if (path) {
        RuleBranchPath(index, parent?.id, ownerTitle, onPick = { id ->
            if (id != parent?.id) navigation.level(id, index)
            path = false
        }, onDismiss = { path = false })
    }
    if (search) {
        RuleBranchSearch(index, ownerTitle, onOpen = { node ->
            search = false
            navigation.view = BranchView.LIST
            navigation.reveal(index.parentId(node.id), node.id)
            open(node)
        }, onDismiss = { search = false })
    }
}

@Composable
internal fun RuleBranchHelp(view: BranchView, close: () -> Unit) {
    InstrumentDialog(
        onDismissRequest = close, title = { Text(stringResource(R.string.expert_schema_help)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    R.string.expert_priority_hint,
                    if (view == BranchView.MAP) R.string.expert_canvas_hint else R.string.expert_branch_help,
                    R.string.expert_otherwise_hint
                ).forEach {
                    Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { InstrumentAuxKey(close) { Text(stringResource(R.string.expert_node_accept)) } }
    )
}
