package app.lernet.desktop.expert

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.desktop.BindDesktopInspector
import app.lernet.desktop.DesktopSideSheet
import app.lernet.desktop.DesktopWireTools
import app.lernet.desktop.InspectedWire
import app.lernet.desktop.InspectorContent
import app.lernet.desktop.InspectorDismissal
import app.lernet.desktop.LocalDesktopInspector
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyTree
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
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.controls.rememberBoardAlignment
import app.lernet.ui.controls.rememberDialogDecision

@Composable
internal fun DesktopBranchWorkspace(
    tree: PolicyTree,
    branches: DesktopRuleBranches,
    selectedId: String?,
    onSelect: (PolicyNode?) -> Unit,
    targetName: (PolicyNode) -> String,
    inactiveReason: (PolicyNode) -> String?,
    canAdd: (PolicyNode?) -> Boolean,
    add: (PolicyNode?) -> Unit,
    move: (String, PolicyCanvasPoint) -> Unit,
    arrange: () -> Unit,
    modifier: Modifier = Modifier,
    layoutEnabled: Boolean = true,
    overlayOpen: Boolean = false,
    edit: (PolicyNode?) -> Unit,
    delete: ((PolicyNode) -> Unit)? = null,
    canDelete: (PolicyNode) -> Boolean = { true },
    menuItems: @Composable (close: () -> Unit) -> Unit = {},
    scopePicker: @Composable () -> Unit,
    listExtras: LazyListScope.(select: (PolicyNode?) -> Unit) -> Unit = {},
    listBadges: @Composable (PolicyNode) -> Unit = {},
    reorder: ((PolicyNode, Int) -> Unit)? = null,
    channels: List<BoardChannel> = emptyList(),
    wireTools: DesktopWireTools? = null,
    selectedChannel: String? = null,
    openChannel: (String) -> Unit = {},
    highlighted: Set<String> = emptySet(),
    compilePacket: () -> PolicyProgram,
    catalog: PcbProbeCatalog = remember(tree) { PcbProbeCatalog(tree) },
    initialFocus: String? = null,
    inspector: @Composable (Modifier, InspectorDismissal, focusId: String?, go: (String?) -> Unit) -> Unit,
) {
    // Following an expert rule changes the owner, but keeps the chosen list or board on screen.
    var savedView by rememberSaveable(catalog.revision.template ?: tree.scope) {
        mutableStateOf(RoutePresentation.default.name)
    }
    val view = RoutePresentation.restore(savedView)
    var focusId by rememberSaveable(tree.scope) { mutableStateOf(initialFocus) }
    val expandableIds = remember(branches) { branches.children.keys.filterNotNull() }
    var expandedIds by rememberSaveable(tree.scope) { mutableStateOf(expandableIds) }
    val viewStates = key(tree.scope) { rememberSaveableStateHolder() }
    var collapsedOrigin by rememberSaveable(tree.scope) { mutableStateOf(false) }
    var cameraRequest by remember { mutableIntStateOf(0) }
    val alignBoard = rememberBoardAlignment(
        tree.scope to catalog.revision.template, tree.positions, layoutEnabled && !overlayOpen,
    ) {
        if (tree.positions.isNotEmpty()) arrange()
        cameraRequest++
    }
    var mapMenu by remember { mutableStateOf(false) }
    var cameraMenu by remember { mutableStateOf(false) }
    var inspectorOpen by rememberSaveable(tree.scope) { mutableStateOf(false) }
    var query by remember(tree.scope, catalog.revision.template) { mutableStateOf("") }
    var searchOpen by remember(tree.scope, catalog.revision.template) { mutableStateOf(false) }
    var probing by remember(tree.scope, catalog.revision.template) { mutableStateOf(false) }
    var wiringActive by remember(tree.scope) { mutableStateOf(false) }
    var selectedWire by remember(tree.scope) { mutableStateOf<InspectedWire?>(null) }
    var packet by remember(catalog.revision) { mutableStateOf<PcbProbeResult?>(null) }
    var packetRun by remember(tree.scope) { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    fun closeSearch() {
        searchOpen = false
        query = ""
        focus.requestFocus()
    }
    fun go(id: String?, selectId: String? = id) {
        focusId = id
        expandedIds = expandableIds
        collapsedOrigin = false
        onSelect(branches.byId[selectId])
        cameraRequest++
    }
    val graphProblem = remember(tree) { ExpertPolicyEditing.graphProblem(tree) }
    val actualFocus = focusId?.takeIf { it in branches.byId && it in expandableIds }
    fun changeFocus(id: String?) {
        go(id, branches.children[id]?.firstOrNull()?.id ?: id)
        savedView = RoutePresentation.MAP.name
    }
    val inspectorHost = LocalDesktopInspector.current
    val clearSelection: (() -> Unit)? = if (selectedId != null || selectedChannel != null) ({ onSelect(null) }) else null
    val currentInspector: @Composable (Modifier, InspectorDismissal) -> Unit = { panel, dismissal ->
        val wire = selectedWire
        if (wire == null) {
            inspector(panel, dismissal, actualFocus, { changeFocus(it) })
        } else {
            WireInspector(wire, panel, dismissal)
        }
    }
    if (inspectorHost != null) BindMapInspector({ selectedWire }, clearSelection, focus, currentInspector)
    fun openInspector() {
        if (inspectorHost == null) inspectorOpen = true else inspectorHost.open()
    }
    fun showSelection(node: PolicyNode?) {
        onSelect(node)
        openInspector()
    }
    LaunchedEffect(view, selectedId, branches, focusId) {
        // Undo or a replacement can turn the open fork into an ordinary rule.
        // Return to the nearest visible level instead of drawing an empty PCB.
        if (focusId != null && actualFocus == null) {
            val anchor = branches.byId[selectedId] ?: branches.byId[focusId]
            go(anchor?.let { branches.path(it.id).dropLast(1).lastOrNull()?.id }, anchor?.id)
            return@LaunchedEffect
        }
        val selected = branches.byId[selectedId] ?: return@LaunchedEffect
        if (view == RoutePresentation.MAP &&
            graphProblem == null &&
            selected.id != actualFocus &&
            (collapsedOrigin || branches.visible(actualFocus, expandedIds.toSet()).none { it.id == selected.id })
        ) {
            go(branches.path(selected.id).dropLast(1).lastOrNull()?.id, selected.id)
        }
    }
    BoxWithConstraints(
        modifier.focusRequester(focus).onPreviewKeyEvent { event ->
            when {
                event.type != KeyEventType.KeyDown || overlayOpen || probing || wiringActive -> false
                searchOpen && event.key == Key.Escape -> {
                    if (query.isNotEmpty()) query = "" else closeSearch()
                    true
                }
                // During attachment or after a click in the results, Backspace and Delete
                // still belong to the search, never to the selected rule.
                searchOpen -> false
                event.key == Key.Slash || event.isCtrlPressed && event.key == Key.F -> {
                    searchOpen = true
                    true
                }
                (event.key == Key.Delete || event.key == Key.Backspace) && delete != null -> {
                    val node = branches.byId[selectedId]?.takeIf(canDelete)
                    if (node != null) delete(node)
                    node != null
                }
                else -> false
            }
        }.focusable()
    ) {
        val narrow = maxWidth < 790.dp
        val inspectorWidth = if (maxWidth < 1060.dp) 218.dp else 262.dp
        val effectiveView = if (graphProblem == null) view else RoutePresentation.LIST
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            graphProblem?.let { ExpertMessage("Схема показана списком", it, warning = true) }
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    Modifier.weight(1f).fillMaxHeight(),
                    shape = if (effectiveView == RoutePresentation.LIST) RectangleShape else RoundedCornerShape(9.dp),
                    border = if (effectiveView == RoutePresentation.LIST) null else BorderStroke(1.dp, ExpertColors.border),
                    color = if (effectiveView == RoutePresentation.LIST) {
                        Color.Transparent
                    } else {
                        Color(0xFF25382E)
                    }
                ) {
                    Column(Modifier.fillMaxSize().padding(1.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (searchOpen) {
                                InstrumentIconKey(::closeSearch, Modifier.testTag("branch-search-close")) {
                                    KeyIcon(KeyGlyph.Next, Modifier.rotate(180f), description = "Закрыть поиск правил")
                                }
                                val shownQuery = query
                                val decision = rememberDialogDecision(branches to shownQuery)
                                MapSearch(branches, Modifier.weight(1f), shownQuery, { query = it }) { node ->
                                    if (searchOpen && query == shownQuery && decision.close()) {
                                        closeSearch()
                                        go(branches.path(node.id).dropLast(1).lastOrNull()?.id, node.id)
                                        savedView = RoutePresentation.MAP.name
                                        openInspector()
                                    }
                                }
                            } else {
                                MapBreadcrumbs(branches.path(actualFocus), { changeFocus(it) }, Modifier.weight(1f))
                                val next = if (effectiveView == RoutePresentation.MAP) RoutePresentation.LIST else RoutePresentation.MAP
                                MapButton(
                                    next.title,
                                    { savedView = next.name }, enabled = graphProblem == null, modifier = Modifier.testTag(next.tag)
                                )
                                Box {
                                    InstrumentIconKey({ mapMenu = true }, Modifier.testTag("branch-workspace-menu")) {
                                        KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды схемы")
                                    }
                                    InstrumentMenu(mapMenu, { mapMenu = false }) {
                                        InstrumentMenuItem(
                                            { Text("Найти правило") },
                                            {
                                                mapMenu = false
                                                searchOpen = true
                                            }, Modifier.testTag("branch-search")
                                        )
                                        if (graphProblem == null) {
                                            InstrumentMenuItem(
                                                { Text("Тест пути") },
                                                {
                                                    mapMenu = false
                                                    probing = true
                                                }, Modifier.testTag("pcb-probe-open")
                                            )
                                        }
                                        val parent = branches.byId[actualFocus]
                                        InstrumentMenuItem(
                                            { Text("Добавить правило") }, {
                                                mapMenu = false
                                                add(parent)
                                            },
                                            enabled = canAdd(parent)
                                        )
                                        if (effectiveView == RoutePresentation.MAP) {
                                            InstrumentMenuItem({ Text("Масштаб и положение") }, {
                                                mapMenu = false
                                                cameraMenu = true
                                            })
                                            if (actualFocus != null) {
                                                InstrumentMenuItem(
                                                    { Text("Вся схема") },
                                                    {
                                                        mapMenu = false
                                                        changeFocus(null)
                                                    }
                                                )
                                            }
                                            val expandable = branches.visible(actualFocus, expandableIds.toSet())
                                                .mapNotNull { it.id.takeIf(branches.children::containsKey) }
                                            if (expandable.isNotEmpty()) {
                                                val opened = !collapsedOrigin && expandedIds.containsAll(expandable)
                                                InstrumentMenuItem({ Text(if (opened) "Свернуть всё" else "Раскрыть всё") }, {
                                                    mapMenu = false
                                                    expandedIds = if (opened) emptyList() else expandable
                                                    collapsedOrigin = false
                                                    if (opened) onSelect(branches.byId[actualFocus])
                                                    cameraRequest++
                                                })
                                            }
                                        } else {
                                            InstrumentMenuItem(
                                                text = { Text("Выровнять схему") },
                                                enabled = tree.positions.isNotEmpty() && layoutEnabled,
                                                onClick = {
                                                    mapMenu = false
                                                    alignBoard()
                                                }
                                            )
                                        }
                                        if (narrow && inspectorHost == null) {
                                            InstrumentMenuItem(
                                                { Text("Свойства") },
                                                {
                                                    mapMenu = false
                                                    openInspector()
                                                }
                                            )
                                        }
                                        menuItems { mapMenu = false }
                                    }
                                }
                                scopePicker()
                            }
                        }
                        HorizontalDivider(color = ExpertColors.border)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when {
                                effectiveView == RoutePresentation.LIST -> viewStates.SaveableStateProvider("folders") {
                                    DesktopBranchList(
                                        branches, selectedId, { showSelection(it) },
                                        targetName, inactiveReason, listBadges, reorder, listExtras
                                    )
                                }
                                else -> viewStates.SaveableStateProvider("board") {
                                    RuleBranchMap(
                                        tree, branches, targetName, inactiveReason, actualFocus, selectedId,
                                        expandedIds.toSet(), collapsedOrigin, cameraRequest,
                                        select = onSelect,
                                        fold = { id ->
                                            if (id == actualFocus) {
                                                if (!collapsedOrigin) onSelect(branches.byId[actualFocus])
                                                collapsedOrigin = !collapsedOrigin
                                            } else if (id != null) {
                                                val closing = id in expandedIds
                                                if (closing && branches.path(selectedId).any { it.id == id }) onSelect(branches.byId[id])
                                                expandedIds = if (closing) expandedIds - id else expandedIds + id
                                            }
                                        },
                                        channels = channels, selectedChannel = selectedChannel, highlighted = highlighted,
                                        packet = packet?.onBoard, layoutEnabled = layoutEnabled,
                                        wireTools = wireTools,
                                        onWiring = { active, wire ->
                                            wiringActive = active
                                            selectedWire = wire
                                        },
                                        openChannel = { id ->
                                            openChannel(id)
                                            openInspector()
                                        }, move = move,
                                        arrange = alignBoard,
                                        onBranch = { onSelect(it) },
                                        toolsOpen = cameraMenu,
                                        closeTools = { cameraMenu = false },
                                        selectionActions = { node, close ->
                                            InstrumentMenuItem({ Text("Редактировать") }, {
                                                close()
                                                edit(node)
                                            }, enabled = layoutEnabled)
                                            if (canAdd(node)) {
                                                InstrumentMenuItem({ Text("Добавить дочернее правило") }, {
                                                    close()
                                                    add(node)
                                                })
                                            }
                                            if (node != null && node.id in expandableIds) {
                                                InstrumentMenuItem(
                                                    { Text("Открыть ветку") },
                                                    {
                                                        close()
                                                        changeFocus(node.id)
                                                    }
                                                )
                                            }
                                            InstrumentMenuItem({ Text("Свойства") }, {
                                                close()
                                                showSelection(node)
                                            })
                                            if (delete != null && node != null && canDelete(node)) {
                                                InstrumentMenuItem(
                                                    { Text("Удалить правило") },
                                                    {
                                                        close()
                                                        delete(node)
                                                    }
                                                )
                                            }
                                        },
                                        onEditPart = edit.takeIf { layoutEnabled },
                                        onAddPart = { node -> if (canAdd(node)) ({ add(node) }) else null },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                        if (effectiveView == RoutePresentation.MAP && packet != null) {
                            PcbProbeReadout(
                                packet, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                catalog = catalog, onClear = { packet = null }, title = catalog::title
                            )
                        }
                    }
                }
                if (!narrow && inspectorHost == null) {
                    currentInspector(
                        Modifier.width(inspectorWidth).fillMaxHeight().instrumentRail().testTag("branch-inline-inspector"),
                        InspectorDismissal(selection = clearSelection)
                    )
                }
            }
        }
        val testSeries = remember(tree.scope, catalog.revision.template) { PcbProbeMemory() }
        if (probing) {
            PcbPacketDialog(
                catalog.networks, compilePacket, memory = testSeries,
                catalog = catalog, onClear = { packet = null },
                platform = RoutePlatform.WINDOWS,
                knownOwners = remember(catalog) { catalog.owners(RoutePlatform.WINDOWS) },
                onResult = { result ->
                    probing = false
                    packet = PcbProbeResult(result, ++packetRun, testSeries.selected)
                    savedView = RoutePresentation.MAP.name
                    if (result.beforeBoard == null &&
                        result.nodeIds.isNotEmpty() &&
                        (
                            actualFocus != null ||
                                collapsedOrigin ||
                                !expandedIds.containsAll(expandableIds)
                            )
                    ) {
                        focusId = null
                        expandedIds = expandableIds
                        collapsedOrigin = false
                        cameraRequest++
                    }
                }, onDismiss = { probing = false }
            )
        }
        if (inspectorHost == null && narrow && inspectorOpen && !overlayOpen) {
            val dismiss = { inspectorOpen = false }
            DesktopSideSheet(false, dismiss, minOf(maxWidth, 390.dp), title = "Свойства") {
                currentInspector(Modifier.fillMaxSize(), InspectorDismissal(drawer = dismiss))
            }
        }
    }
}

/** Wire selection changes the right rail without rebuilding the board that owns the pending patch. */
@Composable
private fun BindMapInspector(
    selection: () -> InspectedWire?,
    clearRule: (() -> Unit)?,
    focus: FocusRequester,
    content: InspectorContent,
) {
    BindDesktopInspector(selection()?.clear ?: clearRule, focus, content)
}
