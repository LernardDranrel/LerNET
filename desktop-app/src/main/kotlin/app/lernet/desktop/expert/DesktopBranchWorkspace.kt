package app.lernet.desktop.expert

import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeReadout
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.boardNetworks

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.lernet.ui.controls.RoutePresentation
import app.lernet.desktop.InspectorDismissal
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyTree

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
    listExtras: androidx.compose.foundation.lazy.LazyListScope.(select: (PolicyNode?) -> Unit) -> Unit = {},
    listBadges: @Composable (PolicyNode) -> Unit = {},
    reorder: ((PolicyNode, Int) -> Unit)? = null,
    channels: List<BoardChannel> = emptyList(),
    selectedChannel: String? = null,
    openChannel: (String) -> Unit = {},
    highlighted: Set<String> = emptySet(),
    compilePacket: () -> PolicyProgram,
    inspector: @Composable (Modifier, InspectorDismissal, focusId: String?, go: (String?) -> Unit) -> Unit,
) {
    var savedView by rememberSaveable(tree.scope) { mutableStateOf(RoutePresentation.default.name) }
    val view = RoutePresentation.restore(savedView)
    var focusId by rememberSaveable(tree.scope) { mutableStateOf<String?>(null) }
    val expandableIds = remember(branches) { branches.children.keys.filterNotNull() }
    var expandedIds by rememberSaveable(tree.scope) { mutableStateOf(expandableIds) }
    val viewStates = key(tree.scope) { rememberSaveableStateHolder() }
    var collapsedOrigin by rememberSaveable(tree.scope) { mutableStateOf(false) }
    var cameraRequest by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var mapMenu by remember { mutableStateOf(false) }
    var cameraMenu by remember { mutableStateOf(false) }
    var inspectorOpen by rememberSaveable(tree.scope) { mutableStateOf(false) }
    var query by remember(tree.scope) { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var probing by remember(tree.scope) { mutableStateOf(false) }
    var packet by remember(tree.scope, tree.nodes, tree.defaultTarget) { mutableStateOf<PcbProbeResult?>(null) }
    var packetRun by remember(tree.scope) { androidx.compose.runtime.mutableIntStateOf(0) }
    val searchFocus = remember { FocusRequester() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(searchOpen) { if (searchOpen) searchFocus.requestFocus() }
    fun go(id: String?, selectId: String? = id) {
        focusId = id
        expandedIds = expandableIds
        collapsedOrigin = false
        onSelect(branches.byId[selectId])
        cameraRequest++
    }
    val graphProblem = remember(tree) { ExpertPolicyEditing.graphProblem(tree) }
    val actualFocus = focusId?.takeIf { it in branches.byId }
    fun changeFocus(id: String?) {
        go(id, branches.children[id]?.firstOrNull()?.id ?: id)
        savedView = RoutePresentation.MAP.name
    }
    val inspectorHost = app.lernet.desktop.LocalDesktopInspector.current
    val clearSelection: (() -> Unit)? = if (selectedId != null || selectedChannel != null) ({ onSelect(null) }) else null
    app.lernet.desktop.BindDesktopInspector(clearSelection, focus) { panel, dismissal -> inspector(panel, dismissal, actualFocus, ::changeFocus) }
    fun openInspector() {
        if (inspectorHost == null) inspectorOpen = true else inspectorHost.open()
    }
    fun showSelection(node: PolicyNode?) {
        onSelect(node)
        openInspector()
    }
    LaunchedEffect(selectedId, branches) {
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
                event.type != KeyEventType.KeyDown || overlayOpen || probing -> false
                event.key == Key.Escape && searchOpen -> {
                    searchOpen = false
                    query = ""
                    focus.requestFocus()
                    true
                }
                searching -> false
                event.key == Key.Slash -> {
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
        val selectFromSearch: (PolicyNode) -> Unit = { node ->
            searchOpen = false
            query = ""
            go(branches.path(node.id).dropLast(1).lastOrNull()?.id, node.id)
            savedView = RoutePresentation.MAP.name
            openInspector()
            focus.requestFocus()
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            graphProblem?.let { ExpertMessage("Схема показана списком", it, warning = true) }
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    Modifier.weight(1f).fillMaxHeight(),
                    shape = if (effectiveView == RoutePresentation.LIST) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(9.dp),
                    border = if (effectiveView == RoutePresentation.LIST) null else BorderStroke(1.dp, ExpertColors.border),
                    color = if (effectiveView == RoutePresentation.LIST) androidx.compose.ui.graphics.Color.Transparent
                        else androidx.compose.ui.graphics.Color(0xFF25382E)
                ) {
                    Column(Modifier.fillMaxSize().padding(1.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (searchOpen) {
                                MapSearch(branches, Modifier.weight(1f), searchFocus, query, { query = it },
                                    { searching = it }, selectFromSearch)
                            } else {
                                MapBreadcrumbs(branches.path(actualFocus), ::changeFocus, Modifier.weight(1f))
                            }
                            val next = if (effectiveView == RoutePresentation.MAP) RoutePresentation.LIST else RoutePresentation.MAP
                            MapButton(next.title,
                                { savedView = next.name }, enabled = graphProblem == null, modifier = Modifier.testTag(next.tag))
                            Box {
                                InstrumentIconKey({ mapMenu = true }, Modifier.testTag("branch-workspace-menu")) {
                                    KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды схемы")
                                }
                                InstrumentMenu(mapMenu, { mapMenu = false }) {
                                    InstrumentMenuItem({ Text("Найти правило") },
                                        { mapMenu = false; searchOpen = true }, Modifier.testTag("branch-search"))
                                    if (graphProblem == null) InstrumentMenuItem({ Text("Тест пути") },
                                        { mapMenu = false; probing = true }, Modifier.testTag("pcb-probe-open"))
                                    val parent = branches.byId[actualFocus]
                                    InstrumentMenuItem({ Text("Добавить правило") }, { mapMenu = false; add(parent) },
                                        enabled = canAdd(parent))
                                    if (effectiveView == RoutePresentation.MAP) {
                                        InstrumentMenuItem({ Text("Масштаб и положение") }, { mapMenu = false; cameraMenu = true })
                                        if (actualFocus != null) InstrumentMenuItem({ Text("Вся схема") },
                                            { mapMenu = false; changeFocus(null) })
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
                                    } else InstrumentMenuItem(
                                        text = { Text("Упорядочить узлы") },
                                        enabled = tree.positions.isNotEmpty() && layoutEnabled,
                                        onClick = {
                                            mapMenu = false
                                            arrange()
                                            cameraRequest++
                                        }
                                    )
                                    if (narrow && inspectorHost == null) InstrumentMenuItem({ Text("Свойства") },
                                        { mapMenu = false; openInspector() })
                                    menuItems { mapMenu = false }
                                }
                            }
                            scopePicker()
                        }
                        HorizontalDivider(color = ExpertColors.border)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when {
                                effectiveView == RoutePresentation.LIST -> viewStates.SaveableStateProvider("folders") { DesktopBranchList(
                                    branches, selectedId, ::showSelection,
                                    targetName, inactiveReason, listBadges, reorder, listExtras
                                ) }
                                else -> viewStates.SaveableStateProvider("board") { RuleBranchMap(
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
                                    packet = packet, layoutEnabled = layoutEnabled,
                                    openChannel = { id -> openChannel(id); openInspector() }, move = move,
                                    arrange = { arrange(); cameraRequest++ },
                                    onBranch = { onSelect(it) },
                                    toolsOpen = cameraMenu,
                                    closeTools = { cameraMenu = false },
                                    selectionActions = { node, close ->
                                        InstrumentMenuItem({ Text("Редактировать") }, { close(); edit(node) }, enabled = layoutEnabled)
                                        if (canAdd(node)) InstrumentMenuItem({ Text("Добавить дочернее правило") }, { close(); add(node) })
                                        if (node != null && node.id in expandableIds) InstrumentMenuItem({ Text("Открыть ветку") },
                                            { close(); changeFocus(node.id) })
                                        InstrumentMenuItem({ Text("Свойства") }, { close(); showSelection(node) })
                                        if (delete != null && node != null && canDelete(node)) InstrumentMenuItem({ Text("Удалить правило") },
                                            { close(); delete(node) })
                                    },
                                    onEditPart = edit.takeIf { layoutEnabled },
                                    onAddPart = { node -> if (canAdd(node)) ({ add(node) }) else null },
                                    modifier = Modifier.fillMaxSize()
                                ) }
                            }
                        }
                        if (effectiveView == RoutePresentation.MAP && packet != null) {
                            PcbProbeReadout(packet, Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
                if (!narrow && inspectorHost == null) inspector(Modifier.width(inspectorWidth).wrapContentHeight(),
                    InspectorDismissal(selection = clearSelection), actualFocus, ::changeFocus)
            }
        }
        val testSeries = remember(tree.scope) { app.lernet.ui.controls.PcbProbeMemory() }
        if (probing) PcbPacketDialog(tree.boardNetworks(), compilePacket, memory = testSeries, onResult = { result ->
            probing = false
            packet = PcbProbeResult(result, ++packetRun)
            savedView = RoutePresentation.MAP.name
            if (result.nodeIds.isNotEmpty() && actualFocus != null) {
                focusId = null
                expandedIds = expandableIds
                collapsedOrigin = false
                cameraRequest++
            }
        }, onDismiss = { probing = false })
        if (inspectorHost == null && narrow && inspectorOpen && !overlayOpen) {
            Dialog(onDismissRequest = { inspectorOpen = false }) {
                val dismiss = { inspectorOpen = false }
                inspector(Modifier.widthIn(max = 390.dp).fillMaxWidth(),
                    InspectorDismissal(selection = dismiss, drawer = dismiss), actualFocus, ::changeFocus)
            }
        }
    }
}
