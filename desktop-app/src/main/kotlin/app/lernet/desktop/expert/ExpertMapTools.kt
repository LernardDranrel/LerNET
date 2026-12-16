package app.lernet.desktop.expert

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.lernet.desktop.InspectedWire
import app.lernet.desktop.InspectorDismissal
import app.lernet.desktop.displayTitle
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.PolicyOwner
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.PolicyScopePicker
import app.lernet.ui.controls.RuleSearch
import app.lernet.ui.controls.rememberConditionDirectory

@Composable
internal fun MapButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val caption: @Composable RowScope.() -> Unit = {
        Text(label, textAlign = TextAlign.Center)
    }
    if (primary) {
        InstrumentCommand(onClick, modifier, enabled, content = caption)
    } else {
        InstrumentKey(onClick, modifier, enabled, content = caption)
    }
}

@Composable
internal fun MapSearch(
    branches: DesktopRuleBranches,
    modifier: Modifier,
    query: String,
    setQuery: (String) -> Unit,
    choose: (PolicyNode) -> Unit,
) {
    val requester = remember { FocusRequester() }
    val search = remember(branches) { RuleSearch(branches.ordered, ::policyNodeTitle, ExpertPolicyEditing::conditionSummary) }
    val results = remember(search, query) { if (query.isBlank()) emptyList() else search.find(query) }
    var hit by remember(branches, query) { mutableIntStateOf(0) }
    val resultsScroll = rememberLazyListState()
    FollowSearchHit(resultsScroll, results, hit)
    Box(modifier) {
        InstrumentSearch(
            query, setQuery, "Найти правило", Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("branch-search-field").focusRequester(requester).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else {
                    when (event.key) {
                        Key.DirectionDown -> {
                            hit = (hit + 1).coerceIn(0, results.lastIndex.coerceAtLeast(0))
                            true
                        }
                        Key.DirectionUp -> {
                            hit = (hit - 1).coerceAtLeast(0)
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            results.getOrNull(hit)?.node?.let(choose)
                            true
                        }
                        else -> false
                    }
                }
            }
        )
        // This content lives inside BoxWithConstraints. The enclosing screen's effect
        // can run a frame before the field is attached to the focus tree.
        LaunchedEffect(requester) { requester.requestFocus() }
        if (query.isNotBlank()) {
            Box(Modifier.align(Alignment.BottomStart)) {
                Popup(Alignment.TopStart, onDismissRequest = { setQuery("") }, properties = PopupProperties(focusable = false)) {
                    Surface(
                        Modifier.width(306.dp), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, ExpertColors.border),
                        color = ExpertColors.panel, shadowElevation = 6.dp
                    ) {
                        LazyColumn(Modifier.heightIn(max = 270.dp).padding(4.dp), state = resultsScroll) {
                            if (results.isEmpty()) item { Text("Совпадений нет", Modifier.padding(10.dp), color = ExpertColors.muted) }
                            items(results, key = { it.node.id }) { result ->
                                SearchHit(result, results.getOrNull(hit)?.node?.id == result.node.id, branches, choose)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MapBreadcrumbs(path: List<PolicyNode>, go: (String?) -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    LaunchedEffect(path.lastOrNull()?.id, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Вся схема", Modifier.clickable(enabled = path.isNotEmpty(), role = Role.Button) { go(null) }.padding(6.dp),
            color = if (path.isEmpty()) ExpertColors.text else ExpertColors.blue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
        )
        path.forEachIndexed { index, node ->
            Text("›", color = ExpertColors.muted)
            Text(
                policyNodeTitle(node),
                Modifier.widthIn(max = 190.dp).clickable(
                    enabled = index < path.lastIndex,
                    role = Role.Button
                ) { go(node.id) }
                    .padding(6.dp),
                color = if (index == path.lastIndex) ExpertColors.text else ExpertColors.blue,
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun RuleInspector(
    title: String,
    subtitle: String,
    modifier: Modifier,
    close: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(subtitle, Modifier.weight(1f), color = ExpertColors.muted, fontSize = 12.sp)
            if (close != null) MapButton("Закрыть", close)
        }
        HorizontalDivider(color = ExpertColors.border)
        Text(title, color = ExpertColors.text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
internal fun BranchRuleInspector(
    selection: InspectedRule,
    modifier: Modifier,
    dismissal: InspectorDismissal,
    controls: RuleInspectorActions,
    actions: @Composable () -> Unit,
) {
    val children = selection.branches.children[selection.node?.id].orEmpty()
    RuleInspector(
        selection.node?.let(::policyNodeTitle) ?: "Весь трафик",
        if (children.isNotEmpty()) "Выбранная ветка" else "Выбранное правило", modifier, dismissal.selection
    ) {
        if (selection.node != null) {
            val directory = rememberConditionDirectory(selection.node)
            if (directory == null) {
                InspectorValue("Условие", ExpertPolicyEditing.conditionSummary(selection.node))
            } else {
                InspectorValue("Условие", directory.summary)
                directory.OpenKey(policyNodeTitle(selection.node), Modifier.fillMaxWidth())
            }
            if (children.isEmpty()) InspectorValue("Направить через", selection.destination)
            selection.status?.let { InspectorValue("Состояние", it) }
        }
        if (children.isNotEmpty()) InspectorValue("Дочерние правила", children.size.toString())
        if (selection.node == null) InspectorValue("По умолчанию", selection.destination)
        HorizontalDivider(color = ExpertColors.border)
        if (selection.node != null && children.isNotEmpty() && selection.node.id != controls.focusId) {
            MapButton("В фокус", {
                controls.go(selection.node.id)
                dismissal.drawer?.invoke()
            }, primary = true, modifier = Modifier.fillMaxWidth())
        }
        MapButton(
            if (selection.node == null) "Настроить ИНАЧЕ" else "Редактировать",
            {
                controls.onEdit()
                dismissal.drawer?.invoke()
            }, primary = selection.node != null && children.isEmpty(), modifier = Modifier.fillMaxWidth().testTag("inspector-edit")
        )
        if (controls.onAdd != null) {
            MapButton("+ Дочернее правило", {
                controls.onAdd()
                dismissal.drawer?.invoke()
            }, modifier = Modifier.fillMaxWidth())
        }
        actions()
        HorizontalDivider(color = ExpertColors.border)
        InspectorTrail(selection.branches.path(selection.node?.id)) {
            controls.go(it)
            dismissal.drawer?.invoke()
        }
    }
}

@Composable
internal fun InspectorTrail(path: List<PolicyNode>, go: (String?) -> Unit) {
    Text("Путь в схеме", color = ExpertColors.muted, fontSize = 12.sp)
    Column {
        val steps = listOf(null) + path
        steps.forEachIndexed { index, node ->
            val current = index == steps.lastIndex
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = !current, role = Role.Button) { go(node?.id) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    Modifier.size(5.dp).background(
                        if (current) ExpertColors.blue else ExpertColors.muted,
                        CircleShape
                    )
                )
                Text(
                    node?.let(::policyNodeTitle) ?: "Весь трафик", color = if (current) ExpertColors.text else ExpertColors.muted,
                    fontSize = 13.sp, lineHeight = 16.sp, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
internal fun WireInspector(
    inspection: InspectedWire,
    panel: Modifier,
    dismissal: InspectorDismissal,
) {
    val wire = inspection.wire
    val close = if (dismissal.drawer == null) inspection.clear else null
    RuleInspector(displayTitle(wire.node), "Выбранное соединение", panel, close) {
        InspectorValue("Путь", inspection.label)
        wire.row.inactive?.let { InspectorValue("Состояние", it) }
        Text(
            if (wire.channel == null) {
                "Можно снять ветку со схемы, сохранив дочерние правила."
            } else {
                "Можно отсоединить канал, сохранив условия правила."
            },
            color = ExpertColors.muted, fontSize = 13.sp, lineHeight = 17.sp
        )
        InstrumentKey(
            {
                inspection.disconnect()
                dismissal.drawer?.invoke()
            },
            Modifier.fillMaxWidth().testTag("wire_inspector_break")
        ) {
            Text("Отсоединить…")
        }
    }
}

@Composable
internal fun InspectorValue(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = ExpertColors.muted, fontSize = 12.sp)
        Text(value, color = ExpertColors.text, fontSize = 14.sp, lineHeight = 18.sp)
    }
}

@Composable
internal fun ScopePicker(state: ExpertUiState, owners: PolicyOwners, select: (PolicyScope) -> Unit) {
    var menu by remember(state.selectedTemplateId) { mutableStateOf(false) }
    val label = owners.name(state.selectedScope)
    InstrumentKey(
        { menu = true },
        Modifier.widthIn(max = 224.dp).testTag("expert_schema_scope"), enabled = !state.busy
    ) {
        Text(
            label, Modifier.weight(1f, fill = false), maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(" ▾")
    }
    if (menu) {
        PolicyScopePicker("Чья схема?", owners, state.selectedScope, { menu = false }) {
            menu = false
            select(it)
        }
    }
}

@Composable
internal fun rememberPolicyOwners(state: ExpertUiState): PolicyOwners =
    remember(state.folders, state.profiles) {
        PolicyOwners(
            state.folders.map { PolicyOwner(PolicyScope.Folder(it.id), it.name) } +
                state.profiles.map { profile ->
                    PolicyOwner(
                        PolicyScope.Profile(profile.id), profile.name,
                        profile.folderId?.let { PolicyScope.Folder(it) }, profile.suggestedTree
                    )
                }
        )
    }

@Composable
private fun SearchHit(
    result: RuleSearch.Hit,
    selected: Boolean,
    branches: DesktopRuleBranches,
    choose: (PolicyNode) -> Unit,
) {
    val node = result.node
    Column(
        Modifier.fillMaxWidth().testTag("branch-search-result:" + node.id).clip(RoundedCornerShape(4.dp))
            .background(
                if (selected) {
                    ExpertColors.blue.copy(alpha = .11f)
                } else {
                    Color.Transparent
                }
            ).clickable(role = Role.Button) { choose(node) }
            .padding(horizontal = 9.dp, vertical = 7.dp)
    ) {
        Text(policyNodeTitle(node), color = ExpertColors.text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
        result.value?.let { Text(it, color = ExpertColors.text, fontSize = 13.sp) }
        val path = listOf("Вся схема") + branches.path(node.id).dropLast(1).map(::policyNodeTitle)
        val shown = if (path.size > 5) path.take(2) + "…" + path.takeLast(2) else path
        Text(shown.joinToString(" › "), color = ExpertColors.muted, fontSize = 12.sp)
    }
}

@Composable
private fun FollowSearchHit(resultsScroll: LazyListState, results: List<RuleSearch.Hit>, hit: Int) {
    LaunchedEffect(results, hit) {
        if (hit in results.indices) {
            val viewport = resultsScroll.layoutInfo
            val row = viewport.visibleItemsInfo.firstOrNull { it.index == hit }
            if (hit == 0 ||
                row == null ||
                row.offset < viewport.viewportStartOffset ||
                row.offset + row.size > viewport.viewportEndOffset
            ) {
                resultsScroll.scrollToItem(hit)
            }
        }
    }
}
