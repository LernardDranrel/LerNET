package app.lernet.ui.routes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.components.InstrumentSheet
import app.lernet.ui.controls.DialogList
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.PcbRuleFace
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.PriorityArrows
import app.lernet.ui.controls.RoutePcbMini
import app.lernet.ui.controls.RuleSearch
import app.lernet.ui.controls.rememberConditionDirectory
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.expert.ExpertHint
import app.lernet.ui.icons.LerNetSymbols
import kotlinx.coroutines.flow.first

@Composable
internal fun RuleBranchList(
    index: RuleBranchIndex,
    parent: PolicyNode?,
    selectedId: String?,
    targetLabel: @Composable (PolicyNode) -> String,
    canAdd: Boolean,
    inactive: Set<String>,
    onOpen: (PolicyNode) -> Unit,
    onAdd: () -> Unit,
    nodeMenu: @Composable (PolicyNode?) -> Unit,
    revealId: String?,
    onRevealed: () -> Unit,
    modifier: Modifier = Modifier,
    onReorder: ((PolicyNode, Int) -> Unit)? = null,
) {
    var folded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val roots = index.children(parent?.id)
    val rows = remember(index, parent?.id, folded) {
        buildList {
            val pending = ArrayDeque<Pair<PolicyNode, Int>>()
            val seen = mutableSetOf<String>()
            roots.asReversed().forEach { pending.addLast(it to 0) }
            while (pending.isNotEmpty()) {
                val (rule, depth) = pending.removeLast()
                if (!seen.add(rule.id)) continue
                add(rule to depth)
                if (rule.id !in folded) index.children(rule.id).asReversed().forEach { pending.addLast(it to depth + 1) }
            }
        }
    }
    val state = rememberLazyListState()
    LaunchedEffect(revealId, rows) {
        if (revealId != null) {
            val position = rows.indexOfFirst { it.first.id == revealId }
            if (position >= 0) {
                val visible = snapshotFlow { state.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
                if (visible.none { it.index == position + 1 }) state.scrollToItem(position + 1)
                onRevealed()
            }
        }
    }
    val container = RoundedCornerShape(5.dp)
    BoxWithConstraints(modifier.padding(8.dp).background(Color(0xFF1B2B24), container).border(1.dp, Color(0xFF627B68), container)) {
        val compact = maxWidth < 368.dp
        LazyColumn(state = state, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            item {
                if (parent != null) {
                    val directory = rememberConditionDirectory(parent)
                    Text(
                        branchRuleCondition(parent, directory), Modifier.padding(bottom = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    directory?.OpenKey(branchRuleTitle(parent), Modifier.fillMaxWidth().padding(bottom = 8.dp))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.expert_branch_list_title, rows.size), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (canAdd) {
                        InstrumentIconKey(onAdd) { Icon(LerNetSymbols.add(), stringResource(R.string.expert_add_rule)) }
                    }
                    nodeMenu(parent)
                }
                HorizontalDivider()
            }
            items(rows, key = { it.first.id }) { (node, depth) ->
                val count = index.children(node.id).size
                val chosen = selectedId == node.id
                val peers = index.children(node.parentId)
                val position = peers.indexOf(node)
                val level = (depth.coerceAtMost(4) * if (compact) 9 else 13).dp
                val edge = Color(0xFF607C6A)
                Row(
                    Modifier.fillMaxWidth().padding(start = level).drawBehind {
                        if (chosen) drawRect(Color(0xFF345346))
                        if (depth > 0) drawLine(edge, Offset(1.dp.toPx(), 0f), Offset(1.dp.toPx(), size.height))
                    }.padding(start = if (depth > 0) 5.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (count > 0) {
                        val isFolded = node.id in folded
                        InstrumentIconKey(
                            { folded = if (isFolded) folded - node.id else folded + node.id },
                            Modifier.testTag("branch-fold:${node.id}")
                        ) {
                            Icon(
                                if (isFolded) LerNetSymbols.chevronRight() else LerNetSymbols.expandMore(),
                                if (isFolded) "Раскрыть подветки" else "Свернуть подветки"
                            )
                        }
                    }
                    Row(
                        Modifier.weight(1f).testTag("branch-row:${node.id}").semantics { selected = chosen }
                            .clickable(role = Role.Button) { onOpen(node) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RoutePcbMini(PcbRuleFace.forRule(node.conditions, node.otherwise, count > 0), node.enabled && node.id !in inactive)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                branchRuleTitle(node), style = MaterialTheme.typography.titleSmall,
                                color = if (chosen) Color(0xFFF5CF90) else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                branchRuleCondition(node), style = MaterialTheme.typography.bodySmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                if (count > 0) stringResource(R.string.expert_branch_children, count) else targetLabel(node),
                                style = MaterialTheme.typography.labelMedium, color = PcbSocket.forTarget(node.target).light,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            if (!node.enabled) ExpertHint(R.string.expert_rule_disabled)
                            if (node.id in inactive) ExpertHint(R.string.expert_inactive_android)
                            if (node.detached) ExpertHint(R.string.expert_detached)
                            if (node.protected) ExpertHint(R.string.expert_rule_protected)
                        }
                        if (!compact) {
                            Icon(
                                LerNetSymbols.chevronRight(),
                                null,
                                Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (!compact && onReorder != null && !node.otherwise) {
                        PriorityArrows(
                            position > 0 && !peers[position - 1].otherwise,
                            peers.getOrNull(position + 1)?.otherwise == false,
                            { onReorder(node, -1) }, { onReorder(node, 1) },
                        )
                    }
                    nodeMenu(node)
                }
                HorizontalDivider()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleBranchPath(
    index: RuleBranchIndex,
    parentId: String?,
    rootTitle: String,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val path = remember(index, parentId) { listOf(null) + index.path(parentId) }
    InstrumentSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(R.string.expert_branch_path_title), Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.titleLarge
        )
        LazyColumn(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("branch-ancestors"),
            state = rememberLazyListState(initialFirstVisibleItemIndex = path.lastIndex),
        ) {
            items(path) { node ->
                val current = node?.id == parentId
                Row(
                    Modifier.fillMaxWidth().testTag(node?.let { "branch-ancestor:${it.id}" } ?: "branch-ancestor-root")
                        .semantics { selected = current }.clickable(role = Role.Button) { onPick(node?.id) }
                        .heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(node?.let { branchRuleTitle(it) } ?: rootTitle, style = MaterialTheme.typography.titleSmall)
                        node?.let {
                            Text(
                                branchRuleCondition(it), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(
                        if (current) LerNetSymbols.check() else LerNetSymbols.chevronRight(), null,
                        Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
internal fun RuleBranchSearch(index: RuleBranchIndex, rootTitle: String, onOpen: (PolicyNode) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val unnamed = stringResource(R.string.expert_rule_unnamed)
    val otherwise = stringResource(R.string.expert_otherwise_title)
    val focus = remember { FocusRequester() }
    val listState = key(query) { rememberLazyListState() }
    val search = remember(index, unnamed, otherwise) {
        RuleSearch(index.byId.values, label = { node -> if (node.otherwise) otherwise else node.title.ifBlank { unnamed } })
    }
    val results = remember(search, query) { search.find(query) }
    val decision = rememberDialogDecision(search)
    val cancel = decision.once(onDismiss)
    val shown = query
    fun select(node: PolicyNode) {
        if (shown == query && decision.close()) onOpen(node)
    }
    InstrumentDialog(
        onDismissRequest = cancel, title = { Text(stringResource(R.string.expert_branch_search)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InstrumentSearch(
                    query,
                    { query = it },
                    stringResource(R.string.expert_branch_search_query),
                    Modifier.fillMaxWidth(),
                    inputModifier = Modifier.focusRequester(focus).testTag("branch-search-field"),
                    wellHeight = 46.dp
                )
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    focus.requestFocus()
                }
                if (results.isEmpty()) Text(stringResource(R.string.search_profiles_empty))
                DialogList(Modifier.fillMaxWidth().heightIn(max = 420.dp), state = listState) {
                    items(results, key = { it.node.id }) { result ->
                        val node = result.node
                        val trail = listOf(rootTitle) + index.path(node.id).dropLast(1).map { branchRuleTitle(it) }
                        var fullPath by remember(node.id, query) { mutableStateOf(false) }
                        val longPath = trail.size > 5
                        val shown = if (longPath && !fullPath) trail.take(2) + "…" + trail.takeLast(2) else trail
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier.weight(1f).testTag("branch-search-result:${node.id}")
                                    .clickable(role = Role.Button) { select(node) }.padding(vertical = 10.dp)
                            ) {
                                Text(branchRuleTitle(node), style = MaterialTheme.typography.titleSmall)
                                result.value?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                                Text(
                                    shown.joinToString(" › "), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (longPath) {
                                InstrumentIconKey({ fullPath = !fullPath }) {
                                    Icon(
                                        if (fullPath) LerNetSymbols.close() else LerNetSymbols.expandMore(),
                                        stringResource(
                                            if (fullPath) R.string.expert_branch_collapse_path else R.string.expert_branch_expand_path,
                                        )
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }, confirmButton = {
            InstrumentAuxKey(cancel, Modifier.testTag("branch-search-cancel")) { Text(stringResource(R.string.cancel)) }
        },
        dismissButton = {},
    )
}
