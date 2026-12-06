package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConditionCircuit(
    conditions: RuleConditions,
    destination: String,
    onJoin: (MatchJoin) -> Unit,
    blockEditor: @Composable (Int, ConditionBlock) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val editors = remember(conditions.blocks.size) { List(conditions.blocks.size) { BringIntoViewRequester() } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().clip(InstrumentShapes.medium).background(LightGuide.well)
            .border(1.dp, LightGuide.rim, InstrumentShapes.medium).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            GroupLegend("Связь условий")
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 405.dp
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (conditions.blocks.isEmpty()) {
                            Text("Условий пока нет", Modifier.weight(1f).padding(8.dp),
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                        } else {
                            LazyColumn(Modifier.weight(1f).heightIn(max = 166.dp)) {
                                itemsIndexed(conditions.blocks) { index, block ->
                                    InputContact(block, index, conditions.blocks.lastIndex) {
                                        scope.launch { editors[index].bringIntoView() }
                                    }
                                }
                            }
                        }
                        Trace(Modifier.width(10.dp))
                        GateSwitch(conditions.join, onJoin)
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
            Text(if (conditions.join == MatchJoin.AND) "Должны совпасть все условия · блоков ${conditions.blocks.size}"
                else "Достаточно одного совпадения · блоков ${conditions.blocks.size}",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        }
        conditions.blocks.forEachIndexed { index, block ->
            key(index, block.kind) {
                Box(Modifier.fillMaxWidth().bringIntoViewRequester(editors[index])) { blockEditor(index, block) }
            }
        }
    }
}

@Composable
private fun InputContact(block: ConditionBlock, index: Int, last: Int, onClick: () -> Unit) {
    val label = when (block.kind) {
        ConditionKind.DOMAIN -> "Домен"
        ConditionKind.GEOIP -> "Страна"
        ConditionKind.PRIVATE -> "Частная сеть"
        ConditionKind.CIDR -> "IP-сеть"
        ConditionKind.APP -> "Приложение"
        ConditionKind.PROCESS -> "Процесс"
        ConditionKind.CONNECTION_NETWORK -> "Сеть подключения"
    }
    val values = block.displayValues()
    val value = values.firstOrNull().orEmpty()
    val caption = if (values.size > 1) "$value · +${values.size - 1}" else value
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 3.dp).chipHousing()
            .clickable(role = Role.Button, onClick = onClick).testTag("condition-contact-$index")
            .heightIn(min = 45.dp).padding(horizontal = 12.dp, vertical = 5.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = LightGuide.accent)
            Text(caption.ifBlank { "Задать значение" }, style = MaterialTheme.typography.bodySmall,
                color = LightGuide.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Canvas(Modifier.width(13.dp).fillMaxHeight()) {
            val pin = Offset(size.width, center.y)
            drawLine(LightGuide.metal, Offset(0f, center.y), pin, 1.4.dp.toPx())
            drawLine(LightGuide.metal,
                if (index == 0) pin else Offset(size.width, 0f),
                if (index == last) pin else Offset(size.width, size.height), 1.5.dp.toPx())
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
            Box(Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(InstrumentShapes.small)
                .background(if (chosen) LightGuide.selection else LightGuide.well)
                .border(1.dp, if (chosen) LightGuide.accent else LightGuide.rim, InstrumentShapes.small)
                .selectable(chosen, role = Role.RadioButton) { onChange(gate) }, contentAlignment = Alignment.Center) {
                Text(if (gate == MatchJoin.AND) "И" else "ИЛИ", style = MaterialTheme.typography.labelLarge,
                    color = if (chosen) LightGuide.phosphor else LightGuide.muted)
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
                } else moveTo(0f, center.y)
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
                Row(Modifier.fillMaxWidth().background(LightGuide.surface, InstrumentShapes.small)
                    .padding(horizontal = 7.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Canvas(Modifier.size(10.dp)) {
                        drawCircle(signal, size.minDimension * .4f, style = Stroke(1.3.dp.toPx()))
                        if (matched) drawCircle(signal, size.minDimension * .17f)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (matched) "Совпало" else "Не совпало", color = signal, style = MaterialTheme.typography.labelSmall)
                        Text(title, style = MaterialTheme.typography.bodySmall, color = LightGuide.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
