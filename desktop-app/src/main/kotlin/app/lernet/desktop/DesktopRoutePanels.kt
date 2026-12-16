package app.lernet.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.desktop.expert.BoardChannel
import app.lernet.desktop.expert.BranchBoard
import app.lernet.desktop.expert.BranchChrome
import app.lernet.desktop.expert.BranchCommands
import app.lernet.desktop.expert.BranchListChannel
import app.lernet.desktop.expert.BranchOptions
import app.lernet.desktop.expert.BranchRuleInspector
import app.lernet.desktop.expert.BranchSelection
import app.lernet.desktop.expert.DesktopBranchWorkspace
import app.lernet.desktop.expert.InspectedRule
import app.lernet.desktop.expert.InspectorValue
import app.lernet.desktop.expert.MapButton
import app.lernet.desktop.expert.RuleInspector
import app.lernet.desktop.expert.RuleInspectorActions
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.VpnEntryRules
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PriorityArrows
import app.lernet.ui.controls.RouteChannelSource
import app.lernet.ui.controls.RouteChannelSources

@Composable
internal fun DesktopRouteEditor.Branches() {
    val ownerPicker: @Composable () -> Unit = {
        InstrumentKey({ ownerMenu = true }, Modifier.widthIn(max = 170.dp).testTag("routes_owner")) {
            Text(directory.name(owner), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" ▾", color = routeMuted)
        }
    }
    DesktopBranchWorkspace(
        BranchBoard(
            graph.tree,
            branches = graph.branches,
            targetName = { actionLabelDesktop(graph.byId.getValue(it.id)) },
            inactiveReason = { graph.inactiveReason(it) },
        ),
        selection(),
        commands = BranchCommands(
            canAdd = { true },
            add = { add(it?.id) },
            move = { key, point -> keep(draft.copy(layout = draft.layout + (key to point))) },
            arrange = { keep(draft.copy(layout = emptyMap())) },
            edit = { node ->
                creatingOtherwise = false
                if (node == null) editRoot() else editing = graph.byId[node.id]
            },
            delete = { node -> deleting = graph.byId[node.id] },
            canDelete = { node -> !node.otherwise || graph.branches.children[node.parentId].orEmpty().size == 1 },
            reorder = { node, delta -> applyEdit(DesktopRouteTree.move(graph.rules, node.id, delta)) },
        ),
        chrome = BranchChrome(
            menuItems = { close ->
                InstrumentMenuItem(text = { Text("Перенос схемы…") }, onClick = {
                    close()
                    transferOpen = true
                })
            },
            scopePicker = ownerPicker,
            listExtras = { select -> channelRows(this@Branches, select) },
            inspector = { panel, dismissal, focus, go ->
                Inspector(panel, dismissal, focus, go)
            },
        ),
        options = BranchOptions(
            overlayOpen = blocked,
            compilePacket = {
                BoardPacketPreview.vpn(
                    DesktopRouteTree.executableRules(graph.rules, "else-$activeOwner"), graph.tree.scope, RoutePlatform.WINDOWS,
                )
            },
            catalog = remember(graph.tree, saved.bypassApps) {
                PcbProbeCatalog(
                    graph.tree,
                    vpn = VpnEntryRules(
                        RoutePlatform.WINDOWS, saved.bypassApps,
                    )
                )
            },
        ),
        modifier = Modifier.fillMaxSize(),
    )
}

private fun DesktopRouteEditor.selection() = BranchSelection(
    selectedId,
    onSelect = {
        selectedId = it?.id
        selectedChannel = null
    },
    channels = graph.named.map { (name, sources) ->
        BoardChannel(name, name, actionLabelDesktop("PROXY"), sources.map { it.id })
    },
    wireTools = DesktopWireTools(draft, graph.named.keys) { change ->
        if (!blocked && wiring == null) wiring = change
    },
    selectedChannel = selectedChannel,
    openChannel = {
        selectedId = null
        selectedChannel = it
    },
)

private fun LazyListScope.channelRows(editor: DesktopRouteEditor, select: (PolicyNode?) -> Unit) {
    with(editor) {
        graph.named.forEach { (channel, sources) ->
            item(key = PolicyCanvasKeys.channel(channel)) {
                BranchListChannel(
                    channel,
                    sources.take(3).joinToString { displayTitle(it) } +
                        if (sources.size > 3) " · ещё " + (sources.size - 3) else "",
                    actionLabelDesktop("PROXY")
                ) {
                    select(null)
                    selectedChannel = channel
                }
            }
        }
    }
}

@Composable
private fun DesktopRouteEditor.Inspector(panel: Modifier, dismissal: InspectorDismissal, focus: String?, go: (String?) -> Unit) {
    val channel = selectedChannel
    val node = graph.branches.byId[selectedId]
    if (channel != null) {
        Channel(channel, panel, dismissal)
    } else {
        val otherwise = graph.rules.firstOrNull { it.parentId == null && DesktopRouteTree.isElse(it) }
        val status = when {
            selected == null -> null
            selected.id in graph.inactive -> DesktopRouteTree.platformNote(selected, graph.rules)
            else -> node?.let(graph::inactiveReason)
        }
        BranchRuleInspector(
            InspectedRule(
                node,
                branches = graph.branches,
                status = status,
                destination = selected?.let(::actionLabelDesktop)
                    ?: otherwise?.let(::actionLabelDesktop) ?: actionLabelDesktop("PROXY"),
            ),
            panel,
            dismissal,
            controls = RuleInspectorActions(
                focusId = focus,
                go = go,
                onEdit = {
                    creatingOtherwise = false
                    if (selected == null) editRoot() else editing = selected
                },
                onAdd = { add(selected?.id) },
            ),
        ) {
            if (selected != null) RuleActions(selected, dismissal)
        }
    }
}

@Composable
private fun DesktopRouteEditor.Channel(channel: String, panel: Modifier, dismissal: InspectorDismissal) {
    RuleInspector(channel, "Выбранный канал", panel, dismissal.selection) {
        val sources = graph.named[channel].orEmpty()
        InspectorValue("Источников", sources.size.toString())
        val rows = remember(sources, graph.branches, graph.inactive) {
            sources.map { source ->
                val branch = graph.branches.byId.getValue(source.id)
                RouteChannelSource(
                    source.id, graph.branches.path(source.id).joinToString("  ›  ") { it.title },
                    branch.conditions.blocks.flatMap { it.displayValues() }, graph.inactiveReason(branch)
                )
            }
        }
        RouteChannelSources(rows, {
            selectedChannel = null
            selectedId = it
        })
        if (rows.isEmpty()) {
            InstrumentAuxKey({
                deleteSocket(channel, dismissal)
            }, Modifier.fillMaxWidth().testTag("channel_unused_delete")) {
                Text("Удалить пустой канал")
            }
        }
    }
}

@Composable
private fun DesktopRouteEditor.RuleActions(selected: StoredRule, dismissal: InspectorDismissal) {
    val peers = DesktopRouteTree.siblings(graph.rules, activeOwner, selected.parentId).filterNot(DesktopRouteTree::isElse)
    val index = peers.indexOfFirst { it.id == selected.id }
    PriorityArrows(
        index > 0, index >= 0 && index < peers.lastIndex,
        { applyEdit(DesktopRouteTree.move(graph.rules, selected.id, -1)) },
        { applyEdit(DesktopRouteTree.move(graph.rules, selected.id, 1)) }
    )
    var more by remember { mutableStateOf(false) }
    Box {
        MapButton("Действия ▾", { more = true })
        InstrumentMenu(more, { more = false }) {
            if (!DesktopRouteTree.isElse(selected)) {
                InstrumentMenuItem(
                    text = { Text(if (selected.enabled) "Выключить ветку" else "Включить ветку") },
                    enabled = selected.id !in graph.inactive, onClick = {
                        more = false
                        applyEdit(DesktopRouteTree.save(graph.rules, selected.copy(enabled = !selected.enabled)))
                    }
                )
                InstrumentMenuItem(
                    text = { Text("Отсоединить ветку") },
                    modifier = Modifier.testTag("route_detach"), onClick = {
                        more = false
                        if (applyEdit(DesktopRouteTree.detach(graph.rules, selected.id))) {
                            selectedId = null
                            dismissal.drawer?.invoke()
                        }
                    }
                )
                InstrumentMenuItem(text = { Text("Дублировать ветку") }, onClick = {
                    more = false
                    DesktopRouteTree.duplicate(graph.rules, selected.id)?.let { copy ->
                        creatingOtherwise = false
                        copyChildren = copy.children
                        editing = copy.root
                    }
                })
            }
            InstrumentMenuItem(
                text = { Text("Удалить", color = routeRed) },
                enabled = !DesktopRouteTree.isElse(selected) || peers.isEmpty(),
                onClick = {
                    more = false
                    deleting = selected
                    dismissal.drawer?.invoke()
                }
            )
        }
    }
}
