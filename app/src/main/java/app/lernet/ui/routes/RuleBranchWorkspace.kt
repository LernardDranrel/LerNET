package app.lernet.ui.routes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbProbeReadout
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbProbeSource

@Composable
internal fun RuleBranchWorkspace(
    document: BranchDocument,
    navigation: BranchNavigation,
    actions: BranchCommands,
    tools: BranchTools,
    views: BranchViews,
    overlayOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    val session = rememberBranchSession(document, navigation, actions)
    LaunchedEffect(document.index, overlayOpen, navigation) {
        if (!overlayOpen) session.reconcile()
    }
    val parent = session.parent
    val ownsBack = !overlayOpen && !session.menus.modal && (session.pick.showingSelection || parent != null)
    BackHandler(enabled = ownsBack, onBack = session::back)
    val listStates = key(document.owner) { rememberSaveableStateHolder() }
    Column(modifier) {
        session.Header(views, tools)
        val body = Modifier.weight(1f).fillMaxWidth()
        when (navigation.view) {
            BranchView.LIST -> listStates.SaveableStateProvider(parent?.id?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT) {
                RuleBranchList(session, body)
            }
            BranchView.MAP -> {
                listStates.SaveableStateProvider("route-board") {
                    Box(body) { views.board(session.menus.packet?.onBoard, session.boardActions()) }
                }
                session.menus.packet?.let { packet ->
                    PcbProbeReadout(
                        packet, Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        catalog = document.catalog, onClear = { session.menus.packet = null }, title = document.catalog::title
                    )
                }
            }
        }
    }
    session.Dialogs()
}

@Composable
private fun BranchWorkspaceSession.Header(views: BranchViews, tools: BranchTools) {
    val toList = navigation.view == BranchView.MAP
    views.header(parent?.let { branchRuleTitle(it) }, if (parent != null) ::goUp else null) {
        val next = if (toList) BranchView.LIST else BranchView.MAP
        InstrumentAuxKey({
            pick.clear()
            navigation.view = next
        }, Modifier.widthIn(min = 76.dp).heightIn(min = 42.dp).testTag(next.tag)) {
            Text(next.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        ToolsMenu(toList, tools)
    }
}

@Composable
private fun BranchWorkspaceSession.Dialogs() {
    val catalog = document.catalog
    val ownerTitle = document.ownerTitle
    val testSeries = remember(document.owner) { PcbProbeMemory() }
    if (menus.probing) {
        PcbPacketDialog(
            PcbProbeSource(
                catalog.networks,
                platform = RoutePlatform.ANDROID,
                knownOwners = remember(catalog) { catalog.owners(RoutePlatform.ANDROID) },
                catalog = catalog,
            ),
            document.compilePacket,
            onResult = { result ->
                menus.probing = false
                pick.clear()
                navigation.view = BranchView.MAP
                menus.packet = PcbProbeResult(result, ++menus.packetRun, testSeries.selected)
            },
            onDismiss = { menus.probing = false },
            memory = testSeries,
            onClear = { menus.packet = null },
        )
    }
    if (menus.path) {
        RuleBranchPath(index, parent?.id, ownerTitle, onPick = { id ->
            pick.clear()
            if (id != parent?.id) navigation.level(id, index)
            menus.path = false
        }, onDismiss = { menus.path = false })
    }
    if (menus.search) {
        RuleBranchSearch(index, ownerTitle, onOpen = { node ->
            menus.search = false
            pick.clear()
            navigation.view = BranchView.LIST
            navigation.reveal(index.parentId(node.id), node.id)
            open(node)
        }, onDismiss = { menus.search = false })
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
