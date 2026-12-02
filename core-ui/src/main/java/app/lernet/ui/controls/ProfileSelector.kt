package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private data class CassetteLabel(val id: String, val kind: String, val name: String, val detail: String)

@Composable
fun EmptyCassetteSlot(choose: () -> Unit, error: String? = null) {
    val edge = RoundedCornerShape(8.dp)
    Column(Modifier.fillMaxWidth().background(LightGuide.panel, edge).border(2.dp, LightGuide.rim, edge)
        .padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(LightGuide.well)
            .clickable(role = Role.Button, onClickLabel = "Выбрать файл конфига", onClick = choose)
            .testTag("first_file_slot").padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
            CassetteLatch(1f)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)
                .background(Brush.verticalGradient(listOf(LightGuide.background, LightGuide.glass)), edge)
                .border(1.dp, LightGuide.rim, edge).heightIn(min = 60.dp).padding(6.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Выбрать файл", color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
                Text("JSON или текстовый файл", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
            }
            CassetteLatch(1f)
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 16.dp).background(LightGuide.glass, edge).padding(horizontal = 8.dp)) {
            if (error != null) Text(error, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Source identity drives the mechanism. Measurements only update the fixed display below it. */
@Composable
fun ProfileSelector(
    name: String, subtitle: String, changeLabel: String, rulesLabel: String,
    onChoose: (() -> Unit)?, onRules: (() -> Unit)?,
    sourceId: String = name, folder: Boolean = false, latencyMs: Long? = null,
    activeExit: String? = null, verified: Boolean = false, reducedMotion: Boolean = false,
    modifier: Modifier = Modifier, dropTarget: Boolean = false,
) {
    val target = CassetteLabel(sourceId, if (folder) "Папка" else "Конфиг", name, subtitle)
    var seated by remember { mutableStateOf(target) }
    val travel = remember { Animatable(0f) }
    LaunchedEffect(target.id, reducedMotion) {
        if (reducedMotion) {
            seated = target
            travel.snapTo(0f)
        } else {
            if (seated.id != target.id) {
                travel.animateTo(1f, tween(175))
                seated = target
            }
            if (travel.value != 0f) travel.animateTo(0f, tween(225))
        }
    }
    val label = if (seated.id == target.id) target else seated
    val edge = RoundedCornerShape(8.dp)
    val seat = RoundedCornerShape(5.dp)
    Column(modifier.fillMaxWidth().testTag("home_profile_line").background(LightGuide.panel, edge)
        .border(2.dp, if (dropTarget) LightGuide.phosphor else LightGuide.rim, edge).padding(6.dp)) {
        Row(Modifier.fillMaxWidth().clip(seat).background(LightGuide.well).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CassetteLatch(travel.value)
            Row(Modifier.weight(1f).clip(seat).graphicsLayer {
                translationY = -size.height * ((travel.value - .27f) / .73f).coerceIn(0f, 1f)
            }.background(Brush.verticalGradient(listOf(LightGuide.bevel, LightGuide.panel)), seat)
                .padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
                val choose = if (onChoose == null) Modifier else Modifier.testTag("home_profile_change")
                    .clickable(role = Role.Button, onClickLabel = changeLabel, onClick = onChoose)
                Column(Modifier.weight(1f).clip(RoundedCornerShape(3.dp)).then(choose)
                    .background(Brush.verticalGradient(listOf(LightGuide.paper, LightGuide.paperShade)))
                    .heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.Center) {
                    Text(label.kind, style = MaterialTheme.typography.labelSmall, color = LightGuide.paperInk)
                    Text(label.name, Modifier.testTag("home_profile_name"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        color = LightGuide.paperInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (label.detail.isNotBlank()) Text(label.detail, style = MaterialTheme.typography.bodySmall,
                        color = LightGuide.paperInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val rules = if (onRules == null) Modifier else Modifier.testTag("home_profile_rules")
                    .clip(CircleShape).clickable(role = Role.Button, onClick = onRules)
                    .semantics { contentDescription = rulesLabel }
                Box(Modifier.size(48.dp).then(rules), contentAlignment = Alignment.Center) {
                    CassetteReel(verified && seated.id == target.id, reducedMotion)
                }
            }
            CassetteLatch(travel.value)
        }
        Row(Modifier.fillMaxWidth().testTag("source_telemetry").padding(horizontal = 12.dp, vertical = 3.dp)
            .background(LightGuide.glass, seat).border(1.dp, LightGuide.rim, seat).padding(horizontal = 9.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Readout("До сервера", latencyMs?.let { "$it мс" } ?: "—", Modifier.weight(1f))
            Readout("Выход", activeExit ?: "—", Modifier.weight(1.5f))
        }
    }
}

@Composable
private fun Readout(caption: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(caption, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
        Text(value, color = LightGuide.phosphor, style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CassetteLatch(travel: Float) {
    Canvas(Modifier.size(13.dp)) {
        val radius = size.minDimension * .43f
        drawCircle(Brush.verticalGradient(listOf(LightGuide.metal, LightGuide.bevel)), radius)
        rotate(-18f + (travel / .27f).coerceIn(0f, 1f) * 90f) {
            drawLine(LightGuide.well, center - Offset(radius * .68f, 0f),
                center + Offset(radius * .68f, 0f), radius * .31f)
        }
    }
}

@Composable
private fun CassetteReel(verified: Boolean, reducedMotion: Boolean) {
    val angle = if (verified && !reducedMotion) {
        val motion = rememberInfiniteTransition(label = "source-reel")
        motion.animateFloat(0f, 360f, infiniteRepeatable(tween(3700, easing = LinearEasing)), label = "rotation")
    } else null
    Canvas(Modifier.size(26.dp)) {
        val radius = size.minDimension / 2f
        drawCircle(LightGuide.well, radius)
        drawCircle(Brush.verticalGradient(listOf(LightGuide.paper, LightGuide.bevel)), radius * .8f)
        rotate(angle?.value ?: 0f) {
            repeat(3) { index -> rotate(index * 120f) {
                drawCircle(LightGuide.glass, radius * .17f, center - Offset(0f, radius * .45f))
            } }
        }
        drawCircle(if (verified) LightGuide.success else LightGuide.well, radius * .15f)
    }
}
