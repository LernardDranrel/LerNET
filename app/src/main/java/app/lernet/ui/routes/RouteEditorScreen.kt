package app.lernet.ui.routes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.engine.toRuleNode
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.VpnEntryRules
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.RouteOwnerChoice as SharedRouteOwnerChoice
import app.lernet.ui.controls.RouteOwnerDirectory
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.routeHistoryShortcuts
import app.lernet.ui.icons.LerNetSymbols

@Composable
fun RouteEditorScreen(
    state: RouteEditorUiState,
    onIntent: (RouteEditorIntent) -> Unit,
    onBack: () -> Unit,
    sources: RouteEditorSources = RouteEditorSources(),
    vpnExceptions: List<String> = emptyList(),
) {
    val directory = remember(sources.owners) { RouteOwnerDirectory(sources.owners) }
    val session = RouteEditorSession(
        state, onIntent, onBack, sources, directory, rememberBranchNavigation(state.ownerId),
        rememberRouteOverlays(state.ownerId), remember(state.ownerId, state.linkEpoch) { LayoutCapture() }
    )
    val rules = remember(state.ownerId, state.nodes) { RouteBoardRules(state.ownerId, state.nodes) }
    val requestBack = session.rememberBackRequest()
    session.RevealEditedRule(rules)
    session.Dialogs()
    Scaffold(
        modifier = Modifier.instrumentDesk().routeHistoryShortcuts(state.steps, !session.blocked, session::change),
        containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground,
        bottomBar = { session.Footer() },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.routesLocked || state.loading) {
                session.Header(null, null, requestBack) {
                    InstrumentIconKey({ session.overlays.helpOpen = true }) {
                        Icon(LerNetSymbols.help(), stringResource(R.string.canvas_help))
                    }
                }
                if (state.routesLocked) {
                    RoutesLockedCard(state, onIntent)
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            } else {
                session.EditableBoard(rules, requestBack, vpnExceptions)
            }
        }
    }
}

@Composable
private fun RouteEditorSession.EditableBoard(
    rules: RouteBoardRules,
    requestBack: () -> Unit,
    vpnExceptions: List<String>,
) {
    val adoptParent = RouteFolders.selectedParent(
        state.nodes, navigation.view != BranchView.MAP, navigation.parentId, state.canvasSelection
    )
    OrphanHotbar(state, adoptParent, onIntent, Modifier.fillMaxSize()) {
        RuleBranchWorkspace(
            document = branchDocument(rules, vpnExceptions),
            navigation = navigation,
            actions = branchCommands(rules),
            tools = BranchTools(
                onHelp = { overlays.helpOpen = true },
                onTransfer = transfer,
                onLeave = requestBack,
                history = { close -> HistoryMenu(close) },
            ),
            views = BranchViews(
                header = { title, up, tools ->
                    Header(title, up, requestBack, tools)
                    BoardNotices(rules.hasMisplaced)
                },
                board = { packet, workspace ->
                    RouteCanvas(
                        state, capture, ::canvasIntent, Modifier.fillMaxSize(),
                        RouteCanvasOpening(navigation.parentId, navigation.selectedId), packet, workspace
                    )
                },
            ),
            overlayOpen = blocked,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun RouteEditorSession.canvasIntent(intent: RouteEditorIntent) {
    if (intent is RouteEditorIntent.SelectCanvas) {
        navigation.selectedId = intent.id?.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)
    }
    onIntent(intent)
}

@Composable
private fun RouteEditorSession.branchDocument(rules: RouteBoardRules, vpnExceptions: List<String>): BranchDocument {
    val tree = rules.tree
    return BranchDocument(
        state.ownerId, state.profileName, rules.index, rules.inactive,
        targetLabel = { node -> rules.byId.getValue(node.id).let { outcomeCaption(it.action, it.pipeName) } },
        compilePacket = {
            BoardPacketPreview.vpn(state.nodes.map { it.toRuleNode() }, tree.scope, RoutePlatform.ANDROID)
        },
        catalog = remember(tree, vpnExceptions) {
            PcbProbeCatalog(tree, vpn = VpnEntryRules(RoutePlatform.ANDROID, vpnExceptions))
        },
    )
}

typealias RouteOwnerChoice = SharedRouteOwnerChoice
