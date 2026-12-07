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
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp

private const val CassetteAspect = 880f / 444f
private const val FullLabelMinimum = 250f

private data class CassetteLabel(val id: String, val kind: String, val name: String, val detail: String, val mark: CountryMark?)

enum class CassetteKind(val legend: String) { PROFILE("Конфиг"), FOLDER("Папка"), CHANNEL("Канал") }

data class CassetteInspection(val status: String, val openRules: (() -> Unit)?, val editProfile: (() -> Unit)?)

@Composable
fun EmptyCassetteSlot(choose: () -> Unit, error: String? = null) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.widthIn(max = 530.dp).fillMaxWidth().aspectRatio(CassetteAspect)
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
    name: String, subtitle: String, changeLabel: String, onChoose: (() -> Unit)?,
    sourceId: String = name, folder: Boolean = false, latencyMs: Long? = null,
    activeExit: String? = null, verified: Boolean = false, reducedMotion: Boolean = false,
    modifier: Modifier = Modifier, dropTarget: Boolean = false, assignedCountry: String? = null, outboundJson: String? = null,
    labelKind: CassetteKind = if (folder) CassetteKind.FOLDER else CassetteKind.PROFILE,
    buttonTitle: String = "Сменить",
    inspection: CassetteInspection? = null,
    chooseModifier: Modifier = Modifier,
) {
    val mark = if (labelKind == CassetteKind.PROFILE) profileCountry(name, assignedCountry, outboundJson) else null
    val target = CassetteLabel(sourceId, labelKind.legend, name, subtitle, mark)
    var seated by remember { mutableStateOf(target) }
    val travel = remember { Animatable(0f) }
    // Keep the last printed label when a folder membership or name arrives after the cassette.
    // The outgoing carrier still shows that entire label until the slot is empty.
    SideEffect {
        if (seated.id == target.id && seated != target) seated = target
    }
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
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val choose = if (onChoose == null || inspection != null) Modifier else Modifier.clip(InstrumentShapes.medium)
        .hoverable(interaction)
        .clickable(interaction, indication = null, role = Role.Button, onClickLabel = changeLabel, onClick = onChoose)
        .testTag("home_profile_change")
    var inspectionOpen by remember(sourceId) { mutableStateOf(false) }
    val openInspection = { inspectionOpen = true }
    val inspect = if (inspection == null) Modifier else Modifier
        .pcbContextMenu(openInspection, "Сведения о кассете")
        .clickable(role = Role.Button, onClickLabel = "Сведения о кассете", onClick = openInspection)
        .testTag("home_profile_details")
    BoxWithConstraints(modifier.widthIn(max = 530.dp).fillMaxWidth().testTag("home_profile_line")) {
      val largeType = !printedDetailFits(maxWidth)
      Column(Modifier.fillMaxWidth().then(choose)
        .then(if (dropTarget || focused) Modifier.border(2.dp, LightGuide.phosphor, InstrumentShapes.medium) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(CassetteAspect).clip(InstrumentShapes.medium).then(inspect)) {
            val w = maxWidth
            val h = maxHeight
            PrintedPart("slot-base", Modifier.matchParentSize())
            CassetteFace(label.kind, label.name, label.detail, label.mark,
                Modifier.matchParentSize().graphicsLayer {
                    translationY = -size.height * ((travel.value - .27f) / .73f).coerceIn(0f, 1f)
                }, verified = verified && !exchanging, reducedMotion = reducedMotion, nameTag = "home_profile_name")
            BayLatches(w, h) { (travel.value / .27f).coerceIn(0f, 1f) }
        }
        Box(Modifier.fillMaxWidth(.99f).padding(top = 2.dp)) {
            Column {
                if (largeType) Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    label.mark?.let { FlagStamp(it, Modifier.size(16.dp, 12.dp)) }
                    Text(listOf(label.kind, label.detail).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                }
                val display: @Composable (Modifier) -> Unit = { width ->
                    Row(width.testTag("source_telemetry").phosphorDisplay().height(IntrinsicSize.Min)
                        .heightIn(min = 44.dp).padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Readout("До сервера", latencyMs?.takeUnless { exchanging }?.let { "$it мс" } ?: "—", Modifier.weight(1f))
                        Spacer(Modifier.fillMaxHeight().width(1.dp).background(LightGuide.phosphor.copy(alpha = .22f)))
                        Readout("Выход", if (exchanging) "Смена…" else activeExit ?: "—", Modifier.weight(1.15f))
                    }
                }
                val eject: @Composable (Modifier) -> Unit = { bounds ->
                    if (inspection != null && onChoose != null) {
                        InstrumentAuxKey(onChoose, bounds.then(chooseModifier).heightIn(min = 44.dp)
                            .testTag("home_profile_change")) {
                            KeyIcon(KeyGlyph.Eject, Modifier.size(16.dp), description = changeLabel)
                            Spacer(Modifier.width(5.dp))
                            Text(buttonTitle)
                        }
                    } else if (onChoose != null) {
                        LinkedKeyFace(buttonTitle, KeyGlyph.Eject, interaction, reducedMotion, bounds, brass = true)
                    }
                }
                if (largeType || onChoose == null) {
                    display(Modifier.fillMaxWidth())
                    eject(Modifier.fillMaxWidth().padding(top = 3.dp))
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    display(Modifier.weight(1f))
                    eject(Modifier)
                }
            }
        }
      }
    }
    if (inspection != null && inspectionOpen) {
        InstrumentDialog(
            onDismissRequest = { inspectionOpen = false },
            modifier = Modifier.testTag("cassette_inspection"),
            title = { Text(label.name) },
            confirmButton = { InstrumentAuxKey({ inspectionOpen = false }, Modifier.testTag("cassette_close")) { Text("Закрыть") } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(inspection.status, Modifier.fillMaxWidth().phosphorDisplay().padding(10.dp), color = LightGuide.muted)
                    listOf("Плата маршрутов" to inspection.openRules, "Редактор конфига" to inspection.editProfile,
                        "Сменить кассету" to onChoose).forEach { (title, action) ->
                        if (action != null) InstrumentAuxKey({
                            inspectionOpen = false
                            action()
                        }, Modifier.fillMaxWidth().heightIn(min = 44.dp)) { Text(title) }
                    }
                }
            },
        )
    }
}

/** All cassette surfaces use the same print area and moving parts as the mounted source. */
@Composable
internal fun CassetteFace(kind: String, name: String, detail: String, mark: CountryMark? = null,
    modifier: Modifier = Modifier,
    verified: Boolean = false, reducedMotion: Boolean = true, nameTag: String? = null) {
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(CassetteAspect)) {
        val w = maxWidth
        val h = maxHeight
        val expandedText = !printedDetailFits(w)
        val kindSize = (w.value * .025f).coerceIn(8f, 13f)
        val nameSize = (w.value * .05f).coerceIn(12f, 32f)
        val detailSize = (w.value * .028f).coerceIn(9f, 14f)
        PrintedPart("carrier", Modifier.matchParentSize())
        // These bounds are in the native coordinate system of the Blender plate.
        Column(Modifier.offset(w * .167f, h * .287f).size(w * .385f, h * .361f)
            .clip(RoundedCornerShape(2.dp)), verticalArrangement = Arrangement.Center) {
            if (!expandedText && (kind.isNotBlank() || mark != null)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    mark?.let { FlagStamp(it, Modifier.size(13.dp, 9.dp)) }
                    Text(kind.uppercase(), color = LightGuide.paperInk, fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace, fontSize = kindSize.sp, lineHeight = (kindSize + 2f).sp, maxLines = 1)
                }
            }
            Text(name, Modifier.fillMaxWidth().then(if (nameTag == null) Modifier else Modifier.testTag(nameTag)),
                fontFamily = FontFamily.Serif,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontWeight = FontWeight.Bold,
                color = Color(0xff232723), fontSize = nameSize.sp, lineHeight = (nameSize + 3f).sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!expandedText && detail.isNotBlank()) {
                Spacer(Modifier.fillMaxWidth().padding(vertical = h * .018f).height(1.dp).background(Color(0x66493619)))
                Text(detail, color = LightGuide.paperInk, fontSize = detailSize.sp, lineHeight = (detailSize + 2f).sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val reel = w * .0912f
        CassetteReel(verified, reducedMotion, 0f, Modifier.offset(w * .669f - reel / 2, h * .46f - reel / 2).size(reel))
        CassetteReel(verified, reducedMotion, 60f, Modifier.offset(w * .7795f - reel / 2, h * .46f - reel / 2).size(reel))
    }
}

@Composable
private fun printedDetailFits(width: Dp): Boolean {
    val fontScale = LocalDensity.current.fontScale
    return fontScale <= 1.2f && width.value / fontScale >= FullLabelMinimum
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
        PrintedPart("latch", Modifier.offset(width * (if (left) .031f else .917f), height * .416f)
            .size(width * .052f).graphicsLayer {
                rotationZ = if (left) -67f * opened() else 180f + 67f * opened()
            })
    }
}

@Composable
private fun CassetteReel(verified: Boolean, reducedMotion: Boolean, start: Float, modifier: Modifier) {
    val angle = if (verified && !reducedMotion) {
        val motion = rememberInfiniteTransition(label = "source-reel")
        val distance = if (start == 0f) 360f else -360f
        val period = if (start == 0f) 4200 else 3700
        motion.animateFloat(0f, distance, infiniteRepeatable(tween(period, easing = LinearEasing)), label = "rotation")
    } else null
    PrintedPart("reel", modifier.graphicsLayer { rotationZ = start + (angle?.value ?: 0f) })
}
