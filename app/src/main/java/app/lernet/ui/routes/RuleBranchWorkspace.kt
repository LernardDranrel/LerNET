package app.lernet.ui.routes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbProbeReadout
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.RoutePresentation
import app.lernet.ui.controls.rememberConditionDirectory
import app.lernet.ui.expert.BranchOptionsKey

internal typealias BranchView = RoutePresentation

internal class PcbWorkspaceActions(
    val pick: (String?, Boolean) -> Unit,
    val clear: () -> Unit,
    val addFirst: (() -> Unit)?,
    val cameraMenuOpen: Boolean,
    val closeCameraMenu: () -> Unit,
    val selectionKeys: @Composable (Rect, IntSize, Collection<Rect>, Map<PcbDirection, () -> Unit>) -> Unit,
)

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
internal fun rememberBranchNavigation(
    owner: Any,
    initial: BranchView = BranchView.default,
    configure: BranchNavigation.() -> Unit = {},
): BranchNavigation = rememberSaveable(owner, saver = navigationSaver) { BranchNavigation(initial).apply(configure) }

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
    nodeMenu: @Composable (PolicyNode?, close: () -> Unit) -> Unit,
    overlayOpen: Boolean,
    modifier: Modifier = Modifier,
    onReorder: ((PolicyNode, Int) -> Unit)? = null,
    compilePacket: () -> PolicyProgram,
    catalog: PcbProbeCatalog,
    onHelp: () -> Unit,
    onTransfer: (() -> Unit)? = null,
    onLeave: (() -> Unit)? = null,
    history: @Composable (close: () -> Unit) -> Unit = {},
    header: @Composable (branch: String?, goUp: (() -> Unit)?, actions: @Composable RowScope.() -> Unit) -> Unit,
    board: @Composable (PcbProbeResult?, PcbWorkspaceActions) -> Unit,
) {
    var path by rememberSaveable(owner) { mutableStateOf(false) }
    var search by rememberSaveable(owner) { mutableStateOf(false) }
    var probing by rememberSaveable(owner) { mutableStateOf(false) }
    var sessionTools by remember(owner) { mutableStateOf(false) }
    var cameraMenu by remember(owner) { mutableStateOf(false) }
    var showingSelection by rememberSaveable(owner) { mutableStateOf(false) }
    var positioning by rememberSaveable(owner) { mutableStateOf(false) }
    var partMenu by remember(owner) { mutableStateOf(false) }
    var packet by remember(owner, catalog.revision) { mutableStateOf<PcbProbeResult?>(null) }
    var packetRun by remember(owner) { mutableIntStateOf(0) }
    val parent = index.byId[navigation.parentId]
    val clearSelection: () -> Unit = {
        showingSelection = false
        partMenu = false
        positioning = false
    }
    val goUp: () -> Unit = {
        clearSelection()
        navigation.back(index)
    }
    LaunchedEffect(index, overlayOpen, navigation) {
        if (overlayOpen) return@LaunchedEffect
        val current = index.byId[navigation.parentId]
        if (current != null && index.children(current.id).isEmpty()) {
            goUp()
            return@LaunchedEffect
        }
        if (current == null) navigation.parentId = null
        val selected = navigation.selectedId
        if (selected != null && selected !in index.byId) {
            clearSelection()
            navigation.selectedId = current?.id
        }
    }
    fun open(node: PolicyNode) {
        if (index.children(node.id).isNotEmpty()) {
            navigation.level(node.id, index)
        } else {
            navigation.selectedId = node.id
            onEdit(node)
        }
    }
    BackHandler(enabled = !overlayOpen && !path && !search && !probing && (showingSelection || parent != null)) {
        when {
            positioning -> positioning = false
            showingSelection -> clearSelection()
            else -> goUp()
        }
    }
    val listStates = key(owner) { rememberSaveableStateHolder() }
    Column(modifier) {
        val toList = navigation.view == BranchView.MAP
        header(parent?.let { branchRuleTitle(it) }, if (parent != null) goUp else null) {
            val next = if (toList) BranchView.LIST else BranchView.MAP
            InstrumentAuxKey({
                clearSelection()
                navigation.view = next
            }, Modifier.widthIn(min = 76.dp).heightIn(min = 42.dp).testTag(next.tag)) {
                Text(next.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Box {
                InstrumentIconKey({ sessionTools = true }, Modifier.testTag("branch-workspace-menu")) {
                    KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды схемы")
                }
                InstrumentMenu(sessionTools, { sessionTools = false }) {
                    history {
                        sessionTools = false
                        clearSelection()
                    }
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.expert_branch_search)) },
                        {
                            sessionTools = false
                            search = true
                        }, Modifier.testTag("branch-search")
                    )
                    InstrumentMenuItem(
                        { Text("Тест пути") },
                        {
                            sessionTools = false
                            probing = true
                        }, Modifier.testTag("pcb-probe-open")
                    )
                    if (onTransfer != null) {
                        InstrumentMenuItem(
                            { Text("Перенос схемы") },
                            {
                                sessionTools = false
                                onTransfer()
                            }, Modifier.testTag("branch-transfer")
                        )
                    }
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.expert_branch_path_title)) },
                        {
                            sessionTools = false
                            path = true
                        }, Modifier.testTag("branch-path")
                    )
                    if (toList) {
                        InstrumentMenuItem(
                            { Text("Масштаб и положение") },
                            {
                                sessionTools = false
                                cameraMenu = true
                            }
                        )
                    }
                    InstrumentMenuItem(
                        { Text(stringResource(R.string.branch_map_edit_default)) },
                        {
                            sessionTools = false
                            onEdit(null)
                        }
                    )
                    InstrumentMenuItem({ Text(stringResource(R.string.canvas_help)) }, {
                        sessionTools = false
                        onHelp()
                    })
                    if (parent != null && onLeave != null) {
                        InstrumentMenuItem(
                            { Text(stringResource(R.string.routes_close_editor)) },
                            {
                                sessionTools = false
                                onLeave()
                            }
                        )
                    }
                }
            }
        }
        when (navigation.view) {
            BranchView.LIST -> listStates.SaveableStateProvider(parent?.id?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT) {
                RuleBranchList(
                    index, parent, navigation.selectedId, targetLabel, canAdd(parent), inactive,
                    { open(it) }, { onAdd(parent) }, { node -> BranchOptionsKey(node?.id) { nodeMenu(node, it) } },
                    navigation.revealId, { navigation.revealId = null },
                    Modifier.weight(1f).fillMaxWidth(), onReorder
                )
            }
            BranchView.MAP -> {
                listStates.SaveableStateProvider("route-board") {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        board(
                            packet?.onBoard,
                            PcbWorkspaceActions(
                                pick = { id, menu ->
                                    navigation.selectedId = id
                                    showingSelection = true
                                    partMenu = menu
                                    positioning = false
                                },
                                clear = clearSelection,
                                addFirst = if (index.byId.isEmpty() && canAdd(null)) ({ onAdd(null) }) else null,
                                cameraMenuOpen = cameraMenu,
                                closeCameraMenu = { cameraMenu = false },
                                selectionKeys = { bounds, viewport, nearby, placement ->
                                    if (showingSelection) {
                                        val node = index.byId[navigation.selectedId]
                                        val enter = if (node != null && node != parent && index.children(node.id).isNotEmpty()) {
                                            (
                                                {
                                                    clearSelection()
                                                    navigation.level(node.id, index)
                                                }
                                                )
                                        } else {
                                            null
                                        }
                                        val directory = rememberConditionDirectory(node)
                                        BranchSelection(
                                            bounds, viewport, node?.let { branchRuleTitle(it) } ?: ownerTitle,
                                            node?.let { branchRuleCondition(it, directory) }, enter,
                                            if (canAdd(node)) ({ onAdd(node) }) else null,
                                            { onEdit(node) }, partMenu, { partMenu = it }, nearby,
                                            placement, positioning, { positioning = it }, directory
                                        ) { close -> nodeMenu(node, close) }
                                    }
                                },
                            )
                        )
                    }
                }
                if (packet != null) {
                    PcbProbeReadout(
                        packet, Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        catalog = catalog, onClear = { packet = null }, title = catalog::title
                    )
                }
            }
        }
    }
    val testSeries = remember(owner) { PcbProbeMemory() }
    if (probing) {
        PcbPacketDialog(
            catalog.networks, compilePacket, memory = testSeries, catalog = catalog,
            onClear = { packet = null },
            platform = RoutePlatform.ANDROID,
            knownOwners = remember(catalog) { catalog.owners(RoutePlatform.ANDROID) },
            onResult = { result ->
                probing = false
                clearSelection()
                navigation.view = BranchView.MAP
                packet = PcbProbeResult(result, ++packetRun, testSeries.selected)
            }, onDismiss = { probing = false }
        )
    }
    if (path) {
        RuleBranchPath(index, parent?.id, ownerTitle, onPick = { id ->
            clearSelection()
            if (id != parent?.id) navigation.level(id, index)
            path = false
        }, onDismiss = { path = false })
    }
    if (search) {
        RuleBranchSearch(index, ownerTitle, onOpen = { node ->
            search = false
            clearSelection()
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
        scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
