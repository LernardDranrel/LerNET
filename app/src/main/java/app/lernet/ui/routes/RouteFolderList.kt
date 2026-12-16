package app.lernet.ui.routes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.DetachedBranches
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PriorityArrows
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton

@Composable
internal fun OrphanHotbar(
    state: RouteEditorUiState,
    parentId: String?,
    onIntent: (RouteEditorIntent) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val waiting = remember(state.nodes) { state.nodes.count { it.parentId == RouteFolders.ORPHAN } }
    Column(modifier) {
        if (waiting > 0) {
            InstrumentAuxKey(
                { onIntent(RouteEditorIntent.SetOrphansOpen(true)) },
                Modifier.padding(horizontal = LerNetDimens.screenPadding).testTag("detached_open").lernetButton()
            ) {
                Text(stringResource(R.string.route_orphans, waiting))
            }
        }
        Box(Modifier.weight(1f)) { content() }
    }
    if (state.orphansOpen) {
        val otherwise = stringResource(R.string.rule_else_name)
        val fallback = stringResource(R.string.rule_fallback_name)
        val rows = remember(state.nodes, otherwise, fallback) {
            state.nodes.map { rule ->
                val conditions = rule.shownConditions()
                val name = RulePreview.displayTitle(
                    rule.title, rule.isElseRule(), otherwise, fallback,
                    RulePreview.firstToken(conditions)?.second
                )
                RouteParent(rule.id, rule.parentId, rule.sortIndex, name, rule.isElseRule(), conditions, enabled = rule.enabled)
            }
        }
        val byId = remember(state.nodes) { state.nodes.associateBy { it.id } }
        val branches = remember(state.nodes) { state.nodes.mapNotNullTo(mutableSetOf()) { it.parentId } }
        fun close() = onIntent(RouteEditorIntent.SetOrphansOpen(false))
        DetachedBranches(
            rows, parentId, outcome = { id ->
                val item = byId.getValue(id)
                when {
                    id in branches -> "Вложенные правила"
                    item.action.equals("block", true) -> "Запрет"
                    item.action.equals("direct", true) -> "Напрямую"
                    else -> item.pipeName.ifBlank { "Основной VPN" }
                }
            }, attach = { id, parent, replace ->
                close()
                onIntent(RouteEditorIntent.PlaceOrphan(id, parent, replace))
            }, edit = { id ->
                close()
                onIntent(RouteEditorIntent.Edit(id))
            },
            remove = { id ->
                close()
                onIntent(RouteEditorIntent.RequestDelete(id))
            }, close = ::close
        )
    }
}

@Composable
internal fun PriorityControls(
    rank: Int,
    maxRank: Int,
    nodeId: String,
    onIntent: (RouteEditorIntent) -> Unit,
    locked: Boolean = false,
) {
    val title = if (locked) {
        stringResource(R.string.rule_else_name)
    } else {
        stringResource(R.string.route_priority, rank)
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f),
        )
        if (!locked) {
            PriorityArrows(
                rank > 1, rank < maxRank,
                { onIntent(RouteEditorIntent.Move(nodeId, -1)) }, { onIntent(RouteEditorIntent.Move(nodeId, 1)) }
            )
        }
    }
}

@Composable
internal fun ElseRepairNotice(
    errors: List<String>,
    onIntent: (RouteEditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val canvasErrors = errors.filterNot(RuleSheetGate::isSheetOnlyError)
    if (canvasErrors.isEmpty()) return
    Column(
        modifier.heightIn(max = 106.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap)
    ) {
        canvasErrors.distinct().forEach {
            Text(
                routeFieldErrorText(it), color = LightGuide.problem,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (RouteFolders.elseNeedsRepair(canvasErrors)) {
            InstrumentCommand(
                onClick = { onIntent(RouteEditorIntent.RepairElse) },
                modifier = Modifier.fillMaxWidth().lernetButton(),
            ) {
                Text(stringResource(R.string.else_repair))
            }
        }
    }
}
