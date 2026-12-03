package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class CassetteLabel(val id: String, val kind: String, val name: String, val detail: String, val mark: CountryMark?)

@Composable
fun EmptyCassetteSlot(choose: () -> Unit, error: String? = null) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.widthIn(max = 358.dp).fillMaxWidth().aspectRatio(800f / 390f)
            .clip(InstrumentShapes.medium).clickable(role = Role.Button, onClickLabel = "Выбрать файл конфига", onClick = choose)
            .testTag("first_file_slot")) {
            PrintedPart("slot-base", Modifier.matchParentSize())
            BayLatches(maxWidth, maxHeight, opened = { 1f })
            Column(Modifier.align(Alignment.Center).fillMaxWidth(.7f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Выбрать файл", color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
                Text("JSON или текстовый файл", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        if (error != null) Text(error, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
    }
}

/** Source identity drives the mechanism. Measurements only update the fixed display below it. */
@Composable
fun ProfileSelector(
    name: String, subtitle: String, changeLabel: String, rulesLabel: String,
    onChoose: (() -> Unit)?, onRules: (() -> Unit)?,
    sourceId: String = name, folder: Boolean = false, latencyMs: Long? = null,
    activeExit: String? = null, verified: Boolean = false, reducedMotion: Boolean = false,
    modifier: Modifier = Modifier, dropTarget: Boolean = false, assignedCountry: String? = null, outboundJson: String? = null,
) {
    val mark = if (folder) null else profileCountry(name, assignedCountry, outboundJson)
    val target = CassetteLabel(sourceId, if (folder) "Папка" else "Конфиг", name, subtitle, mark)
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
    val exchanging = !reducedMotion && (seated.id != target.id || travel.value > 0f)
    val label = if (reducedMotion || seated.id == target.id) target else seated
    val choose = if (onChoose == null) Modifier else Modifier.testTag("home_profile_change")
        .clickable(role = Role.Button, onClickLabel = changeLabel, onClick = onChoose)
    val rules = if (onRules == null) Modifier else Modifier.testTag("home_profile_rules")
        .clickable(role = Role.Button, onClick = onRules).semantics { contentDescription = rulesLabel }
    Column(modifier.widthIn(max = 358.dp).fillMaxWidth().testTag("home_profile_line")
        .then(if (dropTarget) Modifier.border(2.dp, LightGuide.phosphor, InstrumentShapes.medium) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(800f / 390f).clip(InstrumentShapes.medium)) {
            val w = maxWidth
            val h = maxHeight
            PrintedPart("slot-base", Modifier.matchParentSize())
            CassetteFace(label.kind, label.name, label.detail, label.mark,
                Modifier.matchParentSize().graphicsLayer {
                    translationY = -size.height * ((travel.value - .27f) / .73f).coerceIn(0f, 1f)
                }, choose, rules, verified && !exchanging, reducedMotion, "home_profile_name")
            BayLatches(w, h) { (travel.value / .27f).coerceIn(0f, 1f) }
        }
        BoxWithConstraints(Modifier.fillMaxWidth(.94f)) {
            val largeType = maxWidth.value / LocalDensity.current.fontScale < 235f
            Column {
                if (largeType) Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    label.mark?.let { FlagStamp(it, Modifier.size(16.dp, 12.dp)) }
                    Text(listOf(label.kind, label.detail).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                }
                Row(Modifier.fillMaxWidth().testTag("source_telemetry").instrumentGlass().height(IntrinsicSize.Min)
                    .heightIn(min = 39.dp).padding(horizontal = 9.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Readout("До сервера", latencyMs?.takeUnless { exchanging }?.let { "$it мс" } ?: "—", Modifier.weight(1f))
                    Spacer(Modifier.fillMaxHeight().width(1.dp).background(LightGuide.phosphor.copy(alpha = .22f)))
                    Readout("Выход", if (exchanging) "Смена…" else activeExit ?: "—", Modifier.weight(1.5f))
                }
            }
        }
    }
}

/** All cassette surfaces use the same print area and moving parts as the mounted source. */
@Composable
internal fun CassetteFace(kind: String, name: String, detail: String, mark: CountryMark? = null,
    modifier: Modifier = Modifier, choose: Modifier = Modifier, rules: Modifier = Modifier,
    verified: Boolean = false, reducedMotion: Boolean = true, nameTag: String? = null) {
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(800f / 390f)) {
        val w = maxWidth
        val h = maxHeight
        val expandedText = w.value / LocalDensity.current.fontScale < 250f
        PrintedPart("carrier", Modifier.matchParentSize())
        // These bounds are in the native coordinate system of the Blender plate.
        Box(Modifier.offset(w * .148f, h * .224f).size(w * .515f, h * .451f)
            .clip(RoundedCornerShape(3.dp)).then(choose)) {
            if (!expandedText && (kind.isNotBlank() || mark != null)) Row(Modifier.offset(w * .044f, h * .012f),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                mark?.let { FlagStamp(it, Modifier.size(13.dp, 9.dp)) }
                Text(kind.uppercase(), color = LightGuide.paperInk, fontWeight = FontWeight.SemiBold,
                    fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
            }
            Text(name, Modifier.offset(w * .044f, h * (if (expandedText) .066f else .109f))
                .width(w * .438f).then(if (nameTag == null) Modifier else Modifier.testTag(nameTag)), fontFamily = FontFamily.Serif,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontWeight = FontWeight.Bold,
                color = LightGuide.paperInk, fontSize = (w.value / 19f).coerceIn(14f, 19f).sp,
                lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!expandedText && detail.isNotBlank()) Text(detail,
                Modifier.offset(w * .044f, h * .298f).width(w * .438f), color = LightGuide.paperInk,
                fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.offset(w * .66f, h * .227f).size(w * .193f, h * .45f).then(rules),
            contentAlignment = Alignment.Center) {
            CassetteReel(verified, reducedMotion, Modifier.size(w * .152f))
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
private fun PrintedPart(name: String, modifier: Modifier) {
    Image(instrumentPlate(name), contentDescription = null, modifier = modifier, contentScale = ContentScale.FillBounds)
}

@Composable
private fun BayLatches(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp, opened: () -> Float) {
    for (left in listOf(true, false)) {
        PrintedPart("latch", Modifier.offset(width * (if (left) .021f else .877f), height * .38f)
            .size(width * .102f, height * .20f).graphicsLayer {
                rotationZ = if (left) -90f * opened() else 180f + 90f * opened()
            })
    }
}

@Composable
private fun CassetteReel(verified: Boolean, reducedMotion: Boolean, modifier: Modifier) {
    val angle = if (verified && !reducedMotion) {
        val motion = rememberInfiniteTransition(label = "source-reel")
        motion.animateFloat(0f, 360f, infiniteRepeatable(tween(3900, easing = LinearEasing)), label = "rotation")
    } else null
    PrintedPart("reel", modifier.graphicsLayer { rotationZ = angle?.value ?: 0f })
}
