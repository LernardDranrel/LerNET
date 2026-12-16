package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionBlock
import app.lernet.routing.MatchJoin
import app.lernet.routing.PatternSign
import app.lernet.routing.RuleConditions
import app.lernet.routing.exclusionExample
import app.lernet.routing.withAllExclusions
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConditionCircuit(
    conditions: RuleConditions,
    destination: String,
    onChange: (RuleConditions) -> Unit,
    blockEditor: @Composable (Int, ConditionBlock) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val count = conditions.blocks.size
    val paged = count > 6
    var focus by rememberSaveable { mutableIntStateOf(0) }
    val current = focus.coerceIn(0, (count - 1).coerceAtLeast(0))
    val list = rememberLazyListState()
    val editors = remember(count) { List(if (paged) 1 else count) { BringIntoViewRequester() } }
    var previousCount by remember { mutableIntStateOf(count) }
    LaunchedEffect(count) {
        if (count > previousCount) focus = count - 1 else focus = current
        previousCount = count
    }
    LaunchedEffect(current, paged) {
        if (paged &&
            list.layoutInfo.visibleItemsInfo.none {
                it.index == current &&
                    it.offset >= 0 &&
                    it.offset + it.size <= list.layoutInfo.viewportEndOffset
            }
        ) {
            list.scrollToItem(current)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ConditionOverview(conditions, destination, list, current.takeIf { paged }, onChange) { index ->
            focus = index
            scope.launch { editors[if (paged) 0 else index].bringIntoView() }
        }
        if (paged) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                InstrumentIconKey({ focus = current - 1 }, Modifier.size(48.dp).testTag("condition-back"), enabled = current > 0) {
                    KeyIcon(KeyGlyph.Next, Modifier.rotate(180f), "Предыдущий блок")
                }
                Text("Блок ${current + 1} из $count", Modifier.weight(1f).testTag("condition-index"))
                InstrumentIconKey({ focus = current + 1 }, Modifier.size(48.dp).testTag("condition-next"), enabled = current < count - 1) {
                    KeyIcon(KeyGlyph.Next, description = "Следующий блок")
                }
            }
        }
        val visible = if (paged) current..current else conditions.blocks.indices
        for (index in visible) {
            val block = conditions.blocks[index]
            key(index, block.kind) {
                Column(
                    Modifier.fillMaxWidth().bringIntoViewRequester(editors[if (paged) 0 else index]),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    blockEditor(index, block)
                    if (block.values.size > 1 && block.values.any(PatternSign::negated)) {
                        ExclusionNote(conditions, index, onChange)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExclusionNote(conditions: RuleConditions, index: Int, onChange: (RuleConditions) -> Unit) {
    var confirming by remember(conditions, index) { mutableStateOf(false) }
    val split = remember(conditions, index) { conditions.withAllExclusions(index) }
    val block = conditions.blocks[index]
    val example = remember(block) { block.exclusionExample()?.takeIf { it.subject.length <= 56 && it.through.length <= 56 } }
    Text(
        when {
            example != null ->
                "${example.subject} подходит под «${example.through}». Внутри блока действует «ИЛИ»."
            block.values.count(PatternSign::negated) > 1 ->
                "Исключения связаны через «ИЛИ». Для совпадения достаточно любого из них. Так может пройти весь трафик."
            else -> "В этом блоке действует «ИЛИ». Значение «Кроме» пропускает всё, что ему не соответствует."
        },
        color = LightGuide.warning, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("condition-warning-$index")
    )
    if (split == null) {
        Text(
            "Чтобы применить все исключения, свяжите блоки через «И» или вынесите исключения в дочернее правило.",
            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
        )
        return
    }
    InstrumentAuxKey({ confirming = true }, Modifier.fillMaxWidth().testTag("condition-split-$index")) {
        Text("Применить все исключения…")
    }
    if (confirming) {
        val decision = rememberDialogDecision(conditions to index)
        val cancel = decision.once { confirming = false }
        InstrumentDialog(
            cancel, title = { Text("Связать через «И»?") },
            scroll = rememberScrollState(), text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (example != null) {
                        Text(
                            "${example.subject} больше не подойдёт.",
                            Modifier.testTag("condition-split-example"), color = LightGuide.accent
                        )
                    }
                    Text("Каждое исключение станет отдельным блоком. Если сработает хотя бы одно, правило не подойдёт.")
                    Text(
                        "Остальные значения останутся вместе. Блоков после изменения · ${split.blocks.size}",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }, dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("condition-split-cancel")) { Text("Отмена") } },
            confirmButton = {
                InstrumentCommand(
                    decision.once {
                        confirming = false
                        onChange(split)
                    },
                    Modifier.testTag("condition-split-accept")
                ) {
                    Text("Разделить")
                }
            }
        )
    }
}

@Composable
private fun InputContact(block: ConditionBlock, index: Int, last: Int, active: Boolean, onClick: () -> Unit) {
    val label = block.kind.conditionLabel()
    val values = block.displayValues()
    val value = values.firstOrNull().orEmpty()
    val caption = if (values.size > 1) "$value · +${values.size - 1}" else value
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).padding(vertical = 3.dp).chipHousing()
                .then(if (active) Modifier.border(1.dp, LightGuide.accent, InstrumentShapes.small) else Modifier)
                .then(
                    if (last > 5) {
                        Modifier.selectable(active, role = Role.Tab, onClick = onClick)
                    } else {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    }
                ).testTag("condition-contact-$index")
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 5.dp)
        ) {
            Text(if (last > 5) "${index + 1} · $label" else label, style = MaterialTheme.typography.labelSmall, color = LightGuide.accent)
            Text(
                caption.ifBlank { "Задать значение" }, style = MaterialTheme.typography.bodySmall,
                color = LightGuide.ink, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Canvas(Modifier.width(13.dp).fillMaxHeight()) {
            val pin = Offset(size.width, center.y)
            drawLine(LightGuide.metal, Offset(0f, center.y), pin, 1.4.dp.toPx())
            drawLine(
                LightGuide.metal,
                if (index == 0) pin else Offset(size.width, 0f),
                if (index == last) pin else Offset(size.width, size.height), 1.5.dp.toPx()
            )
            drawCircle(LightGuide.accent, 2.dp.toPx(), pin.copy(x = pin.x - 1.dp.toPx()))
        }
    }
}

@Composable
private fun Trace(modifier: Modifier) {
    Canvas(modifier.height(3.dp)) { drawLine(LightGuide.metal, Offset(0f, center.y), Offset(size.width, center.y), 1.4.dp.toPx()) }
}

@Composable
private fun GateSwitch(join: MatchJoin, onChange: (MatchJoin) -> Unit) {
    Column(Modifier.width(67.dp).chipHousing(true).padding(horizontal = 8.dp, vertical = 5.dp).selectableGroup()) {
        for (gate in listOf(MatchJoin.AND, MatchJoin.OR)) {
            val chosen = gate == join
            Box(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(InstrumentShapes.small)
                    .background(if (chosen) LightGuide.selection else LightGuide.well)
                    .border(1.dp, if (chosen) LightGuide.accent else LightGuide.rim, InstrumentShapes.small)
                    .testTag("condition-join-" + gate.name).selectable(chosen, role = Role.RadioButton) { onChange(gate) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (gate == MatchJoin.AND) "И" else "ИЛИ", style = MaterialTheme.typography.labelLarge,
                    color = if (chosen) LightGuide.phosphor else LightGuide.muted
                )
            }
        }
    }
}

@Composable
private fun OutputContacts(destination: String, modifier: Modifier, feedFromTop: Boolean = false) {
    Row(modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(20.dp).fillMaxHeight()) {
            fun branch(fraction: Float) = Path().apply {
                if (feedFromTop) {
                    moveTo(5.dp.toPx(), 0f)
                    lineTo(5.dp.toPx(), center.y)
                } else {
                    moveTo(0f, center.y)
                }
                lineTo(size.width * .32f, center.y)
                lineTo(size.width * .75f, size.height * fraction)
                lineTo(size.width, size.height * fraction)
            }
            drawPath(branch(.25f), LightGuide.accent, style = Stroke(1.6.dp.toPx()))
            drawPath(branch(.75f), LightGuide.metal, style = Stroke(1.dp.toPx()))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((matched, title) in listOf(true to destination, false to "Следующее правило")) {
                val signal = if (matched) LightGuide.accent else LightGuide.muted
                Row(
                    Modifier.fillMaxWidth().background(LightGuide.surface, InstrumentShapes.small)
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Canvas(Modifier.size(10.dp)) {
                        drawCircle(signal, size.minDimension * .4f, style = Stroke(1.3.dp.toPx()))
                        if (matched) drawCircle(signal, size.minDimension * .17f)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (matched) "Совпало" else "Не совпало", color = signal, style = MaterialTheme.typography.labelSmall)
                        Text(
                            title, style = MaterialTheme.typography.bodySmall, color = LightGuide.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConditionOverview(
    conditions: RuleConditions,
    destination: String,
    list: LazyListState,
    active: Int?,
    onChange: (RuleConditions) -> Unit,
    select: (Int) -> Unit,
) {
    val count = conditions.blocks.size
    Column(
        Modifier.fillMaxWidth().clip(InstrumentShapes.medium).background(LightGuide.well)
            .border(1.dp, LightGuide.rim, InstrumentShapes.medium).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        GroupLegend("Связь условий")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 405.dp
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (conditions.blocks.isEmpty()) {
                        Text(
                            "Условий пока нет", Modifier.weight(1f).padding(8.dp),
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    } else {
                        LazyColumn(Modifier.weight(1f).heightIn(max = 166.dp).testTag("condition-contacts"), state = list) {
                            itemsIndexed(conditions.blocks) { index, block ->
                                InputContact(block, index, conditions.blocks.lastIndex, index == active) {
                                    select(index)
                                }
                            }
                        }
                    }
                    Trace(Modifier.width(10.dp))
                    GateSwitch(conditions.join) { onChange(conditions.copy(join = it)) }
                    if (wide) {
                        Trace(Modifier.width(10.dp))
                        OutputContacts(destination, Modifier.weight(.94f))
                    }
                }
                if (!wide) {
                    Canvas(Modifier.fillMaxWidth().height(9.dp)) {
                        val gate = size.width - 33.5.dp.toPx()
                        val feed = 5.dp.toPx()
                        val turn = Path().apply {
                            moveTo(gate, 0f)
                            lineTo(gate, center.y)
                            lineTo(feed, center.y)
                            lineTo(feed, size.height)
                        }
                        drawPath(turn, LightGuide.metal, style = Stroke(1.3.dp.toPx()))
                    }
                    OutputContacts(destination, Modifier.fillMaxWidth(), feedFromTop = true)
                }
            }
        }
        Text(
            when {
                count == 0 -> "Добавьте условие, чтобы ограничить действие правила."
                count == 1 -> "«И» и «ИЛИ» связывают разные блоки."
                conditions.join == MatchJoin.AND -> "Должны совпасть все блоки · всего $count"
                else -> "Достаточно одного блока · всего $count"
            },
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
}
