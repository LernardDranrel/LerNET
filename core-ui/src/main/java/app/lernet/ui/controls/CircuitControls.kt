package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.routing.MatchJoin

/** Four pairs of metal contacts stay visible even when the circuit is idle. */
fun Modifier.chipHousing(selected: Boolean = false): Modifier = drawWithCache {
    val pin = 3.dp.toPx()
    val corners = CornerRadius(4.dp.toPx())
    val body = Size((size.width - 2*pin).coerceAtLeast(0f), size.height)
    val coat = Brush.verticalGradient(listOf(if (selected) LightGuide.selection else Color(0xff3d463b), Color(0xff242e29)))
    onDrawBehind {
        repeat(4) { index ->
            val y = size.height * (index + 1) / 5 - pin / 3
            drawRect(Color(0xffacaa85), Offset(0f, y), Size(size.width, pin * .6f))
        }
        drawRoundRect(coat, Offset(pin, 0f), body, corners)
        drawRoundRect(if (selected) LightGuide.accent else Color(0xff667365), Offset(pin, 0f), body, corners,
            style = Stroke(1.dp.toPx()))
    }
}

@Composable
fun LogicGate(join: MatchJoin, blocks: Int, onChange: (MatchJoin) -> Unit) {
    Column(Modifier.fillMaxWidth().chipHousing().padding(horizontal = 13.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Связь условий", Modifier.weight(1f), color = LightGuide.ink)
            listOf(MatchJoin.AND to "И", MatchJoin.OR to "ИЛИ").forEach { (gate, name) ->
                val active = gate == join
                Box(Modifier.widthIn(min = 45.dp).heightIn(min = 38.dp).background(LightGuide.well, InstrumentShapes.small)
                    .border(1.dp, if (active) LightGuide.accent else LightGuide.rim, InstrumentShapes.small)
                    .selectable(active, role = Role.RadioButton) { onChange(gate) }.padding(4.dp), contentAlignment = Alignment.Center) {
                    Text(name, color = if (active) LightGuide.phosphor else LightGuide.muted, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Text((if (join == MatchJoin.AND) "Должны совпасть все условия" else "Достаточно одного совпадения") + " · блоков $blocks",
            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun PriorityArrows(canRaise: Boolean, canLower: Boolean, raise: () -> Unit, lower: () -> Unit) {
    Row(Modifier.background(LightGuide.well, InstrumentShapes.small).border(1.dp, LightGuide.rim, InstrumentShapes.small),
        verticalAlignment = Alignment.CenterVertically) {
        listOf(Triple(true, canRaise, raise), Triple(false, canLower, lower)).forEach { (up, enabled, action) ->
            val label = if (up) "Выше" else "Ниже"
            Box(Modifier.size(38.dp, 44.dp).clickable(enabled = enabled, role = Role.Button, onClick = action)
                .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(15.dp)) {
                    val w = size.width
                    fun y(t: Float) = if (up) t*w else (1f-t)*w
                    val arrow = Path().apply {
                        moveTo(w*.50f, y(.03f)); lineTo(w*.96f, y(.49f)); lineTo(w*.66f, y(.49f))
                        lineTo(w*.66f, y(.90f)); lineTo(w*.34f, y(.90f)); lineTo(w*.34f, y(.49f))
                        lineTo(w*.04f, y(.49f)); close()
                    }
                    drawPath(arrow, if (enabled) LightGuide.phosphor else Color(0xff435049))
                }
            }
        }
    }
}
