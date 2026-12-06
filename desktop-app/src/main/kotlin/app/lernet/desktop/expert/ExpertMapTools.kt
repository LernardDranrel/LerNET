package app.lernet.desktop.expert

import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import app.lernet.ui.controls.InstrumentSearch
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope

@Composable
internal fun MapButton(label: String, onClick: () -> Unit, primary: Boolean = false, enabled: Boolean = true,
    modifier: Modifier = Modifier) {
    val caption: @Composable RowScope.() -> Unit = {
        Text(label, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    if (primary) app.lernet.ui.controls.InstrumentCommand(onClick, modifier, enabled, content = caption)
    else app.lernet.ui.controls.InstrumentKey(onClick, modifier, enabled, content = caption)
}

@Composable
internal fun MapSearch(
    branches: DesktopRuleBranches, modifier: Modifier, requester: FocusRequester, query: String,
    setQuery: (String) -> Unit, onFocus: (Boolean) -> Unit, choose: (PolicyNode) -> Unit,
) {
    val results = remember(branches, query) {
        val text = query.trim()
        if (text.isEmpty()) emptyList() else branches.ordered.filter {
            policyNodeTitle(it).contains(text, true) || ExpertPolicyEditing.conditionSummary(it).contains(text, true)
        }
    }
    var hit by remember(query) { mutableIntStateOf(0) }
    val resultsScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(hit, results) { if (hit in results.indices) resultsScroll.scrollToItem(hit) }
    Box(modifier) {
        InstrumentSearch(query, setQuery, "Найти правило", Modifier.fillMaxWidth()
                    .focusRequester(requester).onFocusChanged { onFocus(it.isFocused) }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || query.isEmpty()) false else when (event.key) {
                            Key.Escape -> { setQuery(""); true }
                            Key.DirectionDown -> { hit = (hit + 1).coerceAtMost(results.lastIndex).coerceAtLeast(0); true }
                            Key.DirectionUp -> { hit = (hit - 1).coerceAtLeast(0); true }
                            Key.Enter, Key.NumPadEnter -> { results.getOrNull(hit)?.let(choose); true }
                            else -> false
                        }
                    })
        if (query.isNotBlank()) Box(Modifier.align(Alignment.BottomStart)) {
            Popup(Alignment.TopStart, onDismissRequest = { setQuery("") }, properties = PopupProperties(focusable = false)) {
                Surface(Modifier.width(306.dp), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, ExpertColors.border),
                    color = ExpertColors.panel, shadowElevation = 6.dp) {
                    LazyColumn(Modifier.heightIn(max = 270.dp).padding(4.dp), state = resultsScroll) {
                        if (results.isEmpty()) item { Text("Совпадений нет", Modifier.padding(10.dp), color = ExpertColors.muted) }
                        items(results, key = { it.id }) { node ->
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                                .background(if (results.getOrNull(hit)?.id == node.id) ExpertColors.blue.copy(alpha = .11f)
                                    else androidx.compose.ui.graphics.Color.Transparent).clickable(role = Role.Button) { choose(node) }
                                .padding(horizontal = 9.dp, vertical = 7.dp)) {
                                Text(policyNodeTitle(node), color = ExpertColors.text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text((listOf("Вся схема") + branches.path(node.id).dropLast(1).map(::policyNodeTitle)).joinToString(" › "),
                                    color = ExpertColors.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        Text("Вся схема", Modifier.clickable(enabled = path.isNotEmpty(), role = Role.Button) { go(null) }.padding(6.dp),
            color = if (path.isEmpty()) ExpertColors.text else ExpertColors.blue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        path.forEachIndexed { index, node ->
            Text("›", color = ExpertColors.muted)
            Text(policyNodeTitle(node), Modifier.widthIn(max = 190.dp).clickable(enabled = index < path.lastIndex, role = Role.Button) { go(node.id) }
                .padding(6.dp), color = if (index == path.lastIndex) ExpertColors.text else ExpertColors.blue,
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun RuleInspector(
    title: String, subtitle: String, modifier: Modifier, close: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
        Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
    node: PolicyNode?, branches: DesktopRuleBranches, modifier: Modifier, dismissal: app.lernet.desktop.InspectorDismissal,
    focusId: String?, go: (String?) -> Unit, status: String?, destination: String,
    onEdit: () -> Unit, onAdd: (() -> Unit)?, actions: @Composable () -> Unit,
) {
    val children = branches.children[node?.id].orEmpty()
    RuleInspector(node?.let(::policyNodeTitle) ?: "Весь трафик",
        if (children.isNotEmpty()) "Выбранная ветка" else "Выбранное правило", modifier, dismissal.selection) {
        if (node != null) {
            InspectorValue("Условие", ExpertPolicyEditing.conditionSummary(node))
            if (children.isEmpty()) InspectorValue("Направить через", destination)
            status?.let { InspectorValue("Состояние", it) }
        }
        if (children.isNotEmpty()) InspectorValue("Дочерние правила", children.size.toString())
        if (node == null) InspectorValue("По умолчанию", destination)
        HorizontalDivider(color = ExpertColors.border)
        if (node != null && children.isNotEmpty() && node.id != focusId) {
            MapButton("В фокус", { go(node.id); dismissal.drawer?.invoke() }, primary = true, modifier = Modifier.fillMaxWidth())
        }
        MapButton(if (node == null) "Настроить ИНАЧЕ" else "Редактировать",
            { onEdit(); dismissal.drawer?.invoke() }, primary = node != null && children.isEmpty(), modifier = Modifier.fillMaxWidth())
        if (onAdd != null) MapButton("+ Дочернее правило", { onAdd(); dismissal.drawer?.invoke() }, modifier = Modifier.fillMaxWidth())
        actions()
        HorizontalDivider(color = ExpertColors.border)
        InspectorTrail(branches.path(node?.id)) { go(it); dismissal.drawer?.invoke() }
    }
}

@Composable
internal fun InspectorTrail(path: List<PolicyNode>, go: (String?) -> Unit) {
    Text("Путь в схеме", color = ExpertColors.muted, fontSize = 12.sp)
    Column {
        val steps = listOf(null) + path
        steps.forEachIndexed { index, node ->
            val current = index == steps.lastIndex
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                .clickable(enabled = !current, role = Role.Button) { go(node?.id) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(5.dp).background(if (current) ExpertColors.blue else ExpertColors.muted,
                    androidx.compose.foundation.shape.CircleShape))
                Text(node?.let(::policyNodeTitle) ?: "Весь трафик", color = if (current) ExpertColors.text else ExpertColors.muted,
                    fontSize = 13.sp, lineHeight = 16.sp, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
            }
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
internal fun ScopePicker(state: ExpertUiState, select: (PolicyScope) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    fun open(scope: PolicyScope) { menu = false; select(scope) }
    val grouped = remember(state.profiles) { state.profiles.groupBy { it.folderId } }
    val folderIds = remember(state.folders) { state.folders.mapTo(mutableSetOf()) { it.id } }
    Box(Modifier.widthIn(max = 165.dp)) {
        MapButton(ExpertPolicyEditing.scopeName(state.selectedScope, state) + " ▾", { menu = true })
        InstrumentMenu(menu, { menu = false }) {
            InstrumentMenuItem(text = { Text("Всё устройство", fontWeight = FontWeight.SemiBold) }, onClick = { open(PolicyScope.Device) })
            state.folders.forEach { folder ->
                InstrumentMenuItem(text = { Text("Папка: ${folder.name}", fontWeight = FontWeight.SemiBold) },
                    onClick = { open(PolicyScope.Folder(folder.id)) })
                grouped[folder.id].orEmpty().forEach { profile ->
                    InstrumentMenuItem(text = { Text(profile.name, Modifier.padding(start = 18.dp)) }, onClick = { open(PolicyScope.Profile(profile.id)) })
                }
            }
            state.profiles.filter { it.folderId !in folderIds }.forEach { profile ->
                InstrumentMenuItem(text = { Text(profile.name) }, onClick = { open(PolicyScope.Profile(profile.id)) })
            }
        }
    }
}
