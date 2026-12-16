package app.lernet.desktop.expert

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.inspectorOrigin
import app.lernet.desktop.routeEditorBounds
import app.lernet.desktop.routeEditorDrag
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbRuleFace
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.PriorityArrows
import app.lernet.ui.controls.RoutePcbMini
import app.lernet.ui.controls.rememberConditionDirectory

@Composable
internal fun DesktopBranchList(
    branches: DesktopRuleBranches,
    selectedId: String?,
    select: (PolicyNode?) -> Unit,
    target: (PolicyNode) -> String,
    inactive: (PolicyNode) -> String?,
    badges: @Composable (PolicyNode) -> Unit,
    reorder: ((PolicyNode, Int) -> Unit)?,
    extras: LazyListScope.((PolicyNode?) -> Unit) -> Unit,
) {
    var folded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val rows = remember(branches, folded) {
        val rows = mutableListOf<Pair<PolicyNode, Int>>()
        val seen = mutableSetOf<String>()
        val pending = ArrayDeque<Triple<PolicyNode, Int, Boolean>>()
        fun walk(root: PolicyNode) {
            pending.addLast(Triple(root, 0, true))
            while (pending.isNotEmpty()) {
                val (node, depth, shown) = pending.removeLast()
                if (!seen.add(node.id)) continue
                if (shown) rows += node to depth
                branches.children[node.id].orEmpty().asReversed().forEach {
                    pending.addLast(Triple(it, depth + 1, shown && node.id !in folded))
                }
            }
        }
        branches.children[null].orEmpty().forEach(::walk)
        branches.ordered.filterNot { it.id in seen }.forEach(::walk)
        rows
    }
    val bounds = remember(branches) { mutableStateMapOf<String, Rect>() }
    var held by remember(branches) { mutableStateOf<PolicyNode?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    val drop = held?.let { source ->
        branches.children[source.parentId].orEmpty().firstOrNull { other ->
            other.id != source.id && !other.otherwise && bounds[other.id]?.contains(pointer) == true
        }
    }
    val case = RoundedCornerShape(6.dp)
    val scroll = rememberLazyListState()
    var revealOnEntry by remember { mutableStateOf(selectedId) }
    LaunchedEffect(revealOnEntry, rows) {
        val id = revealOnEntry ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.first.id == id }
        if (index >= 0) {
            val info = scroll.layoutInfo
            if (info.visibleItemsInfo.none {
                    it.index == index + 1 &&
                        it.offset >= info.viewportStartOffset &&
                        it.offset + it.size <= info.viewportEndOffset
                }
            ) {
                scroll.scrollToItem(index + 1)
            }
            revealOnEntry = null
        } else {
            val parents = branches.path(id).dropLast(1).mapTo(hashSetOf()) { it.id }
            folded = folded.filterNot { it in parents }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(6.dp).background(Color(0xFF1B2B24), case)
            .border(1.dp, Color(0xFF627B68), case),
        state = scroll, contentPadding = PaddingValues(vertical = 6.dp)
    ) {
        item(key = PolicyCanvasKeys.ROOT) {
            Text(
                "Весь трафик", Modifier.fillMaxWidth().selectable(selectedId == null, role = Role.Button) { select(null) }.padding(8.dp),
                color = ExpertColors.text, fontWeight = FontWeight.Medium
            )
        }
        items(rows, key = { PolicyCanvasKeys.node(it.first.id) }) { (node, depth) ->
            val reason = inactive(node) ?: if (node.detached) {
                "Отсоединена"
            } else if (!node.enabled) {
                "Выключена"
            } else {
                null
            }
            val count = branches.children[node.id].orEmpty().size
            val drag = if (reorder == null || node.otherwise) {
                Modifier
            } else {
                Modifier.routeEditorDrag(
                    node.id,
                    onStart = {
                        held = node
                        pointer = (bounds[node.id]?.topLeft ?: Offset.Zero) + it
                    },
                    onDrag = { pointer += it }, onEnd = {
                        if (drop != null) {
                            val peers = branches.children[node.parentId].orEmpty()
                            val from = peers.indexOf(node)
                            val slot = peers.indexOf(drop) + if (pointer.y > bounds.getValue(drop.id).center.y) 1 else 0
                            val delta = slot - from - if (slot > from) 1 else 0
                            if (delta != 0) reorder(node, delta)
                        }
                        held = null
                    }, onCancel = { held = null }
                )
            }
            DisposableEffect(branches, node.id) { onDispose { bounds.remove(node.id) } }
            val active = node.id == selectedId || node == drop
            BoxWithConstraints(
                Modifier.fillMaxWidth().padding(start = (depth.coerceAtMost(5) * 14).dp).drawBehind {
                    if (active) drawRect(Color(0xFF345346))
                    val rim = 1.dp.toPx()
                    drawLine(ExpertColors.border, Offset(0f, size.height - rim / 2), Offset(size.width, size.height - rim / 2), rim)
                    if (depth > 0 || active) {
                        drawLine(
                            if (active) Color(0xFFD9AA70) else Color(0xFF607C6A),
                            Offset(rim, 0f), Offset(rim, size.height), rim * 2
                        )
                    }
                }
            ) {
                val twoColumns = maxWidth >= 500.dp
                val destination: @Composable (Modifier) -> Unit = { width ->
                    Text(
                        reason ?: if (count > 0) "Вложенные правила · " + count else target(node), width,
                        color = if (reason == null) PcbSocket.forTarget(node.target).light else ExpertColors.muted, fontSize = 13.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).onGloballyPositioned { bounds[node.id] = it.routeEditorBounds() }
                        .testTag("branch-list-node:" + node.id).then(drag).inspectorOrigin().selectable(
                            node.id == selectedId,
                            role = Role.Button
                        ) { select(node) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (count > 0) {
                        val isFolded = node.id in folded
                        InstrumentIconKey({ folded = if (isFolded) folded - node.id else folded + node.id }) {
                            KeyIcon(
                                if (isFolded) KeyGlyph.Add else KeyGlyph.Remove,
                                description = if (isFolded) "Раскрыть подветки" else "Свернуть подветки"
                            )
                        }
                    }
                    RoutePcbMini(PcbRuleFace.forRule(node.conditions, node.otherwise, count > 0), reason == null)
                    Column(Modifier.weight(1f)) {
                        Text(
                            policyNodeTitle(node), color = ExpertColors.text, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            rememberConditionDirectory(node)?.summary ?: ExpertPolicyEditing.conditionSummary(node),
                            color = ExpertColors.muted, fontSize = 13.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        if (!twoColumns) destination(Modifier)
                    }
                    if (twoColumns) destination(Modifier.weight(.55f))
                    badges(node)
                    if (reorder != null && !node.otherwise) {
                        val siblings = branches.children[node.parentId].orEmpty()
                        val slot = siblings.indexOfFirst { it.id == node.id }
                        PriorityArrows(
                            slot > 0 && !siblings[slot - 1].otherwise,
                            slot >= 0 && siblings.getOrNull(slot + 1)?.otherwise == false,
                            { reorder(node, -1) }, { reorder(node, 1) },
                        )
                    }
                }
            }
        }
        extras(select)
    }
}

@Composable
internal fun BranchListChannel(name: String, sources: String, target: String, open: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().testTag("branch-list-channel:" + name).inspectorOrigin().clickable(
            role = Role.Button,
            onClick = open
        ).padding(10.dp)
    ) {
        Text("Канал · " + name, color = ExpertColors.amber, fontWeight = FontWeight.Medium)
        Text("Входящие ветки · " + sources.ifBlank { "нет" }, color = ExpertColors.muted, fontSize = 13.sp)
        Text(target, color = ExpertColors.text, fontSize = 13.sp)
    }
}
