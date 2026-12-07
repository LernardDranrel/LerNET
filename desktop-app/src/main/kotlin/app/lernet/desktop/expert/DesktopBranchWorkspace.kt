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
import app.lernet.ui.controls.RouteViewSelector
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
    deleteSelected: (() -> Unit)? = null,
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
    var inspectorOpen by rememberSaveable(tree.scope) { mutableStateOf(false) }
    var query by remember(tree.scope) { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var probing by remember(tree.scope) { mutableStateOf(false) }
    var packet by remember(tree.scope, tree.nodes, tree.defaultTarget) { mutableStateOf<PcbProbeResult?>(null) }
    var packetRun by remember(tree.scope) { androidx.compose.runtime.mutableIntStateOf(0) }
    val searchFocus = remember { FocusRequester() }
    val focus = remember { FocusRequester() }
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
                event.type != KeyEventType.KeyDown || searching || overlayOpen || probing -> false
                event.key == Key.Slash -> {
                    searchFocus.requestFocus()
                    true
                }
                (event.key == Key.Delete || event.key == Key.Backspace) && deleteSelected != null -> {
                    deleteSelected()
                    true
                }
                else -> false
            }
        }.focusable()
    ) {
        val small = maxWidth < 480.dp
        val narrow = maxWidth < 790.dp
        val stackedTools = maxWidth < 615.dp
        val inspectorWidth = if (maxWidth < 1060.dp) 218.dp else 262.dp
        val effectiveView = if (graphProblem == null) view else RoutePresentation.LIST
        val selectFromSearch: (PolicyNode) -> Unit = { node ->
            query = ""
            go(branches.path(node.id).dropLast(1).lastOrNull()?.id, node.id)
            savedView = RoutePresentation.MAP.name
            openInspector()
            focus.requestFocus()
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val title: @Composable () -> Unit = {
                Column {
                    Text(
                        "Плата маршрутов", color = ExpertColors.text, fontSize = if (small) 22.sp else 28.sp,
                        lineHeight = 34.sp, fontWeight = FontWeight.SemiBold
                    )
                }
            }
            val probeKey: @Composable () -> Unit = {
                if (effectiveView == RoutePresentation.MAP) {
                    InstrumentCommand({ probing = true }, Modifier.testTag("pcb-probe-open")) { Text("Тест пути") }
                }
            }
            if (small) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) { title() }
                probeKey()
            }
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!small) Box(Modifier.weight(1f)) { title() }
                MapSearch(
                    branches, if (small) Modifier.weight(1f) else Modifier.width(if (narrow) 186.dp else 205.dp),
                    searchFocus, query, { query = it }, { searching = it }, selectFromSearch
                )
                val parent = branches.byId[actualFocus]
                InstrumentIconKey({ add(parent) }, enabled = canAdd(parent)) { KeyIcon(KeyGlyph.Add, description = "Добавить правило") }
                if (!small) probeKey()
            }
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
                            if (stackedTools) MapBreadcrumbs(branches.path(actualFocus), ::changeFocus, Modifier.weight(1f))
                            else {
                                MapBreadcrumbs(branches.path(actualFocus), ::changeFocus, Modifier.weight(1f))
                                RouteViewSelector(effectiveView, { savedView = it.name }, graphAvailable = graphProblem == null,
                                    modifier = Modifier.width(250.dp))
                            }
                            if (graphProblem == null && effectiveView == RoutePresentation.MAP && !narrow) {
                                val expandable = remember(branches, actualFocus) {
                                    branches.visible(actualFocus, branches.children.keys.filterNotNull().toSet())
                                        .mapNotNull { it.id.takeIf(branches.children::containsKey) }
                                }
                                if (expandable.isNotEmpty()) {
                                    val opened = !collapsedOrigin && expandedIds.containsAll(expandable)
                                    MapButton(if (opened) "Свернуть всё" else "Раскрыть всё", {
                                        expandedIds = if (opened) emptyList() else expandable
                                        collapsedOrigin = false
                                        if (opened) onSelect(branches.byId[actualFocus])
                                        cameraRequest++
                                    })
                                }
                            }
                            Box {
                                MapButton("Ещё", { mapMenu = true })
                                InstrumentMenu(mapMenu, { mapMenu = false }) {
                                    if (effectiveView == RoutePresentation.LIST) InstrumentMenuItem(
                                        text = { Text("Упорядочить узлы") },
                                        enabled = tree.positions.isNotEmpty() && layoutEnabled,
                                        onClick = {
                                            mapMenu = false
                                            arrange()
                                            cameraRequest++
                                        }
                                    )
                                    menuItems { mapMenu = false }
                                }
                            }
                            scopePicker()
                        }
                        if (stackedTools) RouteViewSelector(effectiveView, { savedView = it.name }, graphAvailable = graphProblem == null,
                            modifier = Modifier.padding(vertical = 3.dp).width(272.dp).align(Alignment.CenterHorizontally))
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
                                    select = ::showSelection,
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
                                    modifier = Modifier.fillMaxSize()
                                ) }
                            }
                        }
                        HorizontalDivider(color = ExpertColors.border)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (effectiveView == RoutePresentation.MAP) PcbProbeReadout(packet)
                                else Text("Правил в схеме · ${tree.nodes.size}", color = ExpertColors.muted, fontSize = 12.sp)
                            }
                            if (actualFocus != null) MapButton("Вся схема", { changeFocus(null) })
                            if (narrow && inspectorHost == null) MapButton("Свойства", ::openInspector)
                        }
                    }
                }
                if (!narrow && inspectorHost == null) inspector(Modifier.width(inspectorWidth).wrapContentHeight(),
                    InspectorDismissal(selection = clearSelection), actualFocus, ::changeFocus)
            }
        }
        if (probing) PcbPacketDialog(tree.boardNetworks(), compilePacket, onResult = { result ->
            probing = false
            packet = PcbProbeResult(result, ++packetRun)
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
