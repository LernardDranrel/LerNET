package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.lernet.desktop.DesktopInspectorHost
import app.lernet.desktop.InspectedWire
import app.lernet.desktop.InspectorDismissal
import app.lernet.desktop.LocalDesktopInspector
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.RoutePresentation

internal class BranchNavigation(
    val savedView: MutableState<String>,
    val focusId: MutableState<String?>,
    val expandedIds: MutableState<List<String>>,
    val collapsedOrigin: MutableState<Boolean>,
    val cameraRequest: MutableState<Int>,
    val inspectorOpen: MutableState<Boolean>,
    val wiringActive: MutableState<Boolean>,
    val selectedWire: MutableState<InspectedWire?>,
    val focus: FocusRequester,
)

internal class BranchPopups(
    val mapMenu: MutableState<Boolean>,
    val cameraMenu: MutableState<Boolean>,
    val query: MutableState<String>,
    val searchOpen: MutableState<Boolean>,
    val probing: MutableState<Boolean>,
    val packet: MutableState<PcbProbeResult?>,
    val packetRun: MutableState<Int>,
)

@Composable
internal fun rememberBranchFrame(
    board: BranchBoard,
    selection: BranchSelection,
    commands: BranchCommands,
    chrome: BranchChrome,
    options: BranchOptions,
): BranchFrame {
    val tree = board.tree
    val branches = board.branches
    val catalog = options.catalog ?: remember(tree) { PcbProbeCatalog(tree) }
    val expandableIds = remember(branches) { branches.children.keys.filterNotNull() }
    val navigation = BranchNavigation(
        savedView = rememberSaveable(catalog.revision.template ?: tree.scope) {
            mutableStateOf(RoutePresentation.default.name)
        },
        focusId = rememberSaveable(tree.scope) { mutableStateOf(board.initialFocus) },
        expandedIds = rememberSaveable(tree.scope) { mutableStateOf(expandableIds) },
        collapsedOrigin = rememberSaveable(tree.scope) { mutableStateOf(false) },
        cameraRequest = remember { mutableIntStateOf(0) },
        inspectorOpen = rememberSaveable(tree.scope) { mutableStateOf(false) },
        wiringActive = remember(tree.scope) { mutableStateOf(false) },
        selectedWire = remember(tree.scope) { mutableStateOf<InspectedWire?>(null) },
        focus = remember { FocusRequester() },
    )
    val popups = BranchPopups(
        mapMenu = remember { mutableStateOf(false) },
        cameraMenu = remember { mutableStateOf(false) },
        query = remember(tree.scope, catalog.revision.template) { mutableStateOf("") },
        searchOpen = remember(tree.scope, catalog.revision.template) { mutableStateOf(false) },
        probing = remember(tree.scope, catalog.revision.template) { mutableStateOf(false) },
        packet = remember(catalog.revision) { mutableStateOf<PcbProbeResult?>(null) },
        packetRun = remember(tree.scope) { mutableIntStateOf(0) },
    )
    return BranchFrame(
        board, selection, commands, chrome, options, navigation, popups,
        LocalDesktopInspector.current, catalog,
    )
}

internal class BranchFrame(
    val board: BranchBoard,
    val selection: BranchSelection,
    val commands: BranchCommands,
    val chrome: BranchChrome,
    val options: BranchOptions,
    navigation: BranchNavigation,
    popups: BranchPopups,
    val inspectorHost: DesktopInspectorHost?,
    val catalog: PcbProbeCatalog,
) {
    val tree = board.tree
    val branches = board.branches
    val selectedId = selection.selectedId
    val delete = commands.delete
    val layoutEnabled = options.layoutEnabled
    val overlayOpen = options.overlayOpen
    val focus = navigation.focus
    val expandableIds = branches.children.keys.filterNotNull()
    var savedView by navigation.savedView
    var focusId by navigation.focusId
    var expandedIds by navigation.expandedIds
    var collapsedOrigin by navigation.collapsedOrigin
    var cameraRequest by navigation.cameraRequest
    var inspectorOpen by navigation.inspectorOpen
    var wiringActive by navigation.wiringActive
    var selectedWire by navigation.selectedWire
    var mapMenu by popups.mapMenu
    var cameraMenu by popups.cameraMenu
    var query by popups.query
    var searchOpen by popups.searchOpen
    var probing by popups.probing
    var packet by popups.packet
    var packetRun by popups.packetRun

    // Following an expert rule changes the owner, but keeps the chosen list or board on screen.
    val view = RoutePresentation.restore(savedView)
    val actualFocus = focusId?.takeIf { it in branches.byId && it in expandableIds }
    val clearSelection: (() -> Unit)? = if (selectedId != null || selection.selectedChannel != null) {
        { selection.onSelect(null) }
    } else {
        null
    }
    val currentInspector: @Composable (Modifier, InspectorDismissal) -> Unit = { panel, dismissal ->
        val wire = selectedWire
        if (wire == null) {
            chrome.inspector(panel, dismissal, actualFocus, { changeFocus(it) })
        } else {
            WireInspector(wire, panel, dismissal)
        }
    }

    fun closeSearch() {
        searchOpen = false
        query = ""
        focus.requestFocus()
    }
    fun go(id: String?, selectId: String? = id) {
        focusId = id
        expandedIds = expandableIds
        collapsedOrigin = false
        selection.onSelect(branches.byId[selectId])
        cameraRequest++
    }

    fun changeFocus(id: String?) {
        go(id, branches.children[id]?.firstOrNull()?.id ?: id)
        savedView = RoutePresentation.MAP.name
    }

    fun openInspector() {
        if (inspectorHost == null) inspectorOpen = true else inspectorHost.open()
    }
    fun showSelection(node: PolicyNode?) {
        selection.onSelect(node)
        openInspector()
    }

    fun handleKey(event: KeyEvent): Boolean = when {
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
        event.key == Key.Delete || event.key == Key.Backspace -> deleteSelected()
        else -> false
    }

    private fun deleteSelected(): Boolean {
        val remove = delete ?: return false
        val node = branches.byId[selectedId]?.takeIf(commands.canDelete) ?: return false
        remove(node)
        return true
    }

    fun fold(id: String?) {
        if (id == actualFocus) {
            if (!collapsedOrigin) selection.onSelect(branches.byId[actualFocus])
            collapsedOrigin = !collapsedOrigin
        } else if (id != null) {
            val closing = id in expandedIds
            if (closing && branches.path(selectedId).any { it.id == id }) selection.onSelect(branches.byId[id])
            expandedIds = if (closing) expandedIds - id else expandedIds + id
        }
    }

    fun resetPacketView() {
        focusId = null
        expandedIds = expandableIds
        collapsedOrigin = false
        cameraRequest++
    }
}
