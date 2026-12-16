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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.desktop.BindDesktopInspector
import app.lernet.desktop.DesktopSideSheet
import app.lernet.desktop.InspectedWire
import app.lernet.desktop.InspectorContent
import app.lernet.desktop.InspectorDismissal
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbProbeReadout
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbProbeSource
import app.lernet.ui.controls.RoutePresentation
import app.lernet.ui.controls.instrumentRail
import app.lernet.ui.controls.rememberBoardAlignment

@Composable
internal fun DesktopBranchWorkspace(
    board: BranchBoard,
    selection: BranchSelection,
    commands: BranchCommands,
    chrome: BranchChrome,
    options: BranchOptions,
    modifier: Modifier = Modifier,
) {
    val frame = rememberBranchFrame(board, selection, commands, chrome, options)
    frame.Workspace(modifier)
}

@Composable
private fun BranchFrame.Workspace(modifier: Modifier) {
    val graphProblem = remember(tree) { ExpertPolicyEditing.graphProblem(tree) }
    val effectiveView = if (graphProblem == null) view else RoutePresentation.LIST
    val viewStates = key(tree.scope) { rememberSaveableStateHolder() }
    val alignBoard = rememberBoardAlignment(
        tree.scope to catalog.revision.template, tree.positions, layoutEnabled && !overlayOpen,
    ) {
        if (tree.positions.isNotEmpty()) commands.arrange()
        cameraRequest++
    }
    if (inspectorHost != null) BindMapInspector({ selectedWire }, clearSelection, focus, currentInspector)
    FollowSelection(graphProblem)
    BoxWithConstraints(modifier.focusRequester(focus).onPreviewKeyEvent(::handleKey).focusable()) {
        val narrow = maxWidth < 790.dp
        val inspectorWidth = if (maxWidth < 1060.dp) 218.dp else 262.dp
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
                        Toolbar(effectiveView, graphProblem, narrow, alignBoard)
                        HorizontalDivider(color = ExpertColors.border)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            BranchContent(effectiveView, viewStates, alignBoard)
                        }
                        PacketReading(effectiveView)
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
        PacketDialog()
        FloatingInspector(narrow, maxWidth)
    }
}

@Composable
private fun BranchFrame.FollowSelection(graphProblem: String?) {
    LaunchedEffect(view, selectedId, branches, focusId) {
        // Undo or a replacement can turn the open fork into an ordinary rule.
        // Return to the nearest visible level instead of drawing an empty PCB.
        if (focusId != null && actualFocus == null) {
            val anchor = branches.byId[selectedId] ?: branches.byId[focusId]
            go(anchor?.let { branches.path(it.id).dropLast(1).lastOrNull()?.id }, anchor?.id)
            return@LaunchedEffect
        }
        val selected = branches.byId[selectedId] ?: return@LaunchedEffect
        val canReveal = view == RoutePresentation.MAP && graphProblem == null
        if (canReveal &&
            selected.id != actualFocus &&
            (collapsedOrigin || branches.visible(actualFocus, expandedIds.toSet()).none { it.id == selected.id })
        ) {
            go(branches.path(selected.id).dropLast(1).lastOrNull()?.id, selected.id)
        }
    }
}

@Composable
private fun BranchFrame.BranchContent(effectiveView: RoutePresentation, viewStates: SaveableStateHolder, alignBoard: () -> Unit) {
    when {
        effectiveView == RoutePresentation.LIST -> viewStates.SaveableStateProvider("folders") {
            DesktopBranchList(
                branches, selectedId, { showSelection(it) },
                BranchListContent(board.targetName, board.inactiveReason, chrome.listBadges, chrome.listExtras), commands.reorder
            )
        }
        else -> viewStates.SaveableStateProvider("board") {
            Map(alignBoard)
        }
    }
}

@Composable
private fun BranchFrame.Map(alignBoard: () -> Unit) {
    RuleBranchMap(
        BranchMapModel(
            tree,
            branches = branches,
            targetName = board.targetName,
            inactiveReason = board.inactiveReason,
            channels = selection.channels,
        ),
        BranchMapView(
            actualFocus,
            selectedId = selectedId,
            expanded = expandedIds.toSet(),
            collapsedOrigin = collapsedOrigin,
            cameraRequest = cameraRequest,
            selectedChannel = selection.selectedChannel,
        ),
        actions = BranchMapActions(
            select = selection.onSelect,
            fold = ::fold,
            move = commands.move,
            openChannel = { id ->
                selection.openChannel(id)
                openInspector()
            },
            arrange = alignBoard,
            onBranch = { selection.onSelect(it) },
            onEditPart = commands.edit.takeIf { layoutEnabled },
            onAddPart = { node -> if (commands.canAdd(node)) ({ commands.add(node) }) else null },
        ),
        preview = BranchMapPreview(highlighted = board.highlighted, packet = packet?.onBoard),
        tools = BranchMapTools(
            layoutEnabled = layoutEnabled,
            toolsOpen = cameraMenu,
            closeTools = { cameraMenu = false },
            selectionActions = { node, close -> Actions(node, close) },
            wireTools = selection.wireTools,
            onWiring = { active, wire ->
                wiringActive = active
                selectedWire = wire
            },
        ),
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun BranchFrame.Actions(node: PolicyNode?, close: () -> Unit) {
    InstrumentMenuItem({ Text("Редактировать") }, {
        close()
        commands.edit(node)
    }, enabled = layoutEnabled)
    if (commands.canAdd(node)) {
        InstrumentMenuItem({ Text("Добавить дочернее правило") }, {
            close()
            commands.add(node)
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
    if (delete != null && node != null && commands.canDelete(node)) {
        InstrumentMenuItem(
            { Text("Удалить правило") },
            {
                close()
                delete(node)
            }
        )
    }
}

@Composable
private fun BranchFrame.PacketDialog() {
    val testSeries = remember(tree.scope, catalog.revision.template) { PcbProbeMemory() }
    if (probing) {
        PcbPacketDialog(
            PcbProbeSource(
                catalog.networks,
                platform = RoutePlatform.WINDOWS,
                knownOwners = remember(catalog) { catalog.owners(RoutePlatform.WINDOWS) },
                catalog = catalog,
            ),
            options.compilePacket,
            onResult = { result ->
                probing = false
                packet = PcbProbeResult(result, ++packetRun, testSeries.selected)
                savedView = RoutePresentation.MAP.name
                val partial = actualFocus != null || collapsedOrigin || !expandedIds.containsAll(expandableIds)
                if (result.beforeBoard == null && result.nodeIds.isNotEmpty() && partial) resetPacketView()
            },
            onDismiss = { probing = false },
            memory = testSeries,
            onClear = { packet = null },
        )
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

@Composable
private fun BranchFrame.PacketReading(effectiveView: RoutePresentation) {
    val shownPacket = packet
    if (effectiveView == RoutePresentation.MAP && shownPacket != null) {
        PcbProbeReadout(
            shownPacket, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            catalog = catalog, onClear = { packet = null }, title = catalog::title
        )
    }
}

@Composable
private fun BranchFrame.FloatingInspector(narrow: Boolean, maxWidth: Dp) {
    if (inspectorHost == null && narrow && inspectorOpen && !overlayOpen) {
        val dismiss = { inspectorOpen = false }
        DesktopSideSheet(false, dismiss, minOf(maxWidth, 390.dp), title = "Свойства") {
            currentInspector(Modifier.fillMaxSize(), InspectorDismissal(drawer = dismiss))
        }
    }
}
