package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val CASSETTE_ASPECT = 880f / 444f
private const val FULL_LABEL_MINIMUM = 250f

private data class CassetteLabel(
    val id: String,
    val kind: String,
    val name: String,
    val detail: String,
    val mark: CountryMark?,
    val paper: String
)

enum class CassetteKind(val legend: String) { PROFILE("Конфиг"), FOLDER("Папка"), CHANNEL("Канал") }

class CassetteInspection internal constructor(
    val status: String,
    val openRules: (() -> Unit)?,
    val editProfile: () -> Unit,
    val configName: String,
    state: MutableState<ScrollState?>,
) {
    internal var opened by state
}

/** A change of width moves the bay. A change of source or active member invalidates the edit target. */
@Composable
fun rememberCassetteInspection(
    folderId: String?,
    status: String,
    openRules: (() -> Unit)?,
    editProfile: () -> Unit,
    configName: String,
    configId: String,
): CassetteInspection = CassetteInspection(
    status, openRules, editProfile, configName,
    remember(folderId, configId) { mutableStateOf(null) }
)

@Composable
fun EmptyCassetteSlot(choose: () -> Unit, error: String? = null, cancelRead: (() -> Unit)? = null) {
    val reading = cancelRead != null
    val caption = if (reading) "Чтение файла…" else "Выбрать файл"
    val hint = if (reading) "Нажмите для отмены" else "JSON или текстовый файл"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth.coerceAtMost(530.dp) < 252.dp * LocalDensity.current.fontScale
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            BoxWithConstraints(
                Modifier.widthIn(max = 530.dp).fillMaxWidth().aspectRatio(CASSETTE_ASPECT)
                    .clip(InstrumentShapes.medium).clickable(
                        role = Role.Button,
                        onClickLabel = if (reading) "Прервать чтение" else "Выбрать файл конфига", onClick = cancelRead ?: choose
                    )
                    .testTag(if (reading) "first_file_cancel" else "first_file_slot")
            ) {
                PrintedPart("slot-base", Modifier.matchParentSize())
                BayLatches(maxWidth, maxHeight, opened = { 1f })
                // The copper tracks start at 58% of the socket. Keep both lines on the clear upper plate.
                Column(
                    Modifier.align(Alignment.TopCenter).padding(top = maxHeight * .125f)
                        .height(maxHeight * .41f).fillMaxWidth(.79f),
                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        caption, color = LightGuide.ink,
                        style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center
                    )
                    if (!compact) {
                        Text(
                            hint, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            if (compact) {
                Text(
                    hint, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center
                )
            }
            if (error != null) Text(error, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Source identity drives the mechanism. Measurements only update the fixed display below it. */
@Composable
fun ProfileSelector(
    name: String,
    subtitle: String,
    changeLabel: String,
    onChoose: (() -> Unit)?,
    sourceId: String = name,
    folder: Boolean = false,
    latencyMs: Long? = null,
    activeExit: String? = null,
    verified: Boolean = false,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
    dropTarget: Boolean = false,
    assignedCountry: String? = null,
    outboundJson: String? = null,
    labelKind: CassetteKind = if (folder) CassetteKind.FOLDER else CassetteKind.PROFILE,
    buttonTitle: String = "Сменить",
    inspection: CassetteInspection? = null,
    chooseModifier: Modifier = Modifier,
    latencyLabel: String = "До сервера",
    paperSubtitle: String = subtitle,
) {
    val still = reducedMotion || LocalInstrumentMotionReduced.current
    val mark = if (labelKind == CassetteKind.PROFILE) profileCountry(name, assignedCountry, outboundJson) else null
    val target = CassetteLabel(sourceId, labelKind.legend, name, subtitle, mark, paperSubtitle)
    var seated by remember { mutableStateOf(target) }
    val travel = remember { Animatable(0f) }
    // Keep the last printed label when a folder membership or name arrives after the cassette.
    // The outgoing carrier still shows that entire label until the slot is empty.
    SideEffect {
        if (seated.id == target.id && seated != target) seated = target
    }
    LaunchedEffect(target.id, still) {
        if (still) {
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
    val exchanging = !still && (seated.id != target.id || travel.value > 0f)
    val label = if (still || seated.id == target.id) target else seated
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val choose = if (onChoose == null || inspection != null) {
        Modifier
    } else {
        Modifier.clip(InstrumentShapes.medium)
            .hoverable(interaction)
            .clickable(interaction, indication = null, role = Role.Button, onClickLabel = changeLabel, onClick = onChoose)
            .testTag("home_profile_change")
    }
    val openInspection = { inspection?.opened = ScrollState(0) }
    val inspect = if (inspection == null) {
        Modifier
    } else {
        Modifier
            .pcbContextMenu(openInspection, "Сведения о кассете")
            .clickable(role = Role.Button, onClickLabel = "Сведения о кассете", onClick = openInspection)
            .testTag("home_profile_details")
    }
    BoxWithConstraints(modifier.widthIn(max = 530.dp).fillMaxWidth().testTag("home_profile_line")) {
        val largeType = !printedDetailFits(maxWidth)
        // Reserve before the first live reading. A longer failover target must not
        // push the controls below the cassette while someone is pressing them.
        val twoRows = maxWidth < 400.dp * LocalDensity.current.fontScale && (folder || name.length > 14)
        Column(
            Modifier.fillMaxWidth().then(choose)
                .then(if (dropTarget || focused) Modifier.border(2.dp, LightGuide.phosphor, InstrumentShapes.medium) else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(CASSETTE_ASPECT).clip(InstrumentShapes.medium).then(inspect)) {
                val w = maxWidth
                val h = maxHeight
                PrintedPart("slot-base", Modifier.matchParentSize())
                CassetteFace(
                    label.kind, label.name, label.paper, label.mark,
                    Modifier.matchParentSize().graphicsLayer {
                        translationY = if (still) 0f else -size.height * ((travel.value - .27f) / .73f).coerceIn(0f, 1f)
                    },
                    verified = verified && !exchanging, reducedMotion = still, nameTag = "home_profile_name"
                )
                BayLatches(w, h) { if (still) 0f else (travel.value / .27f).coerceIn(0f, 1f) }
            }
            Box(Modifier.fillMaxWidth(.99f).padding(top = 2.dp)) {
                Column {
                    if (largeType) {
                        Row(
                            Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            label.mark?.let { FlagStamp(it, Modifier.size(16.dp, 12.dp)) }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    label.name, Modifier.testTag("home_profile_name"), style = MaterialTheme.typography.titleSmall,
                                    color = LightGuide.ink, maxLines = 3, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    listOf(label.kind, label.detail).filter(String::isNotBlank).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                                )
                            }
                        }
                    }
                    val display: @Composable (Modifier) -> Unit = { width ->
                        Row(
                            width.testTag("source_telemetry").phosphorDisplay().height(IntrinsicSize.Min)
                                .heightIn(min = 44.dp).padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Readout(latencyLabel, latencyMs?.takeUnless { exchanging }?.let { "$it мс" } ?: "—", Modifier.weight(1f))
                            Spacer(Modifier.fillMaxHeight().width(1.dp).background(LightGuide.phosphor.copy(alpha = .22f)))
                            Readout(
                                "Выход", if (exchanging) "Смена…" else activeExit ?: "—", Modifier.weight(1.15f),
                                lines = if (twoRows) 2 else 1
                            )
                        }
                    }
                    val eject: @Composable (Modifier) -> Unit = { bounds ->
                        if (inspection != null && onChoose != null) {
                            InstrumentAuxKey(
                                onChoose,
                                bounds.then(chooseModifier).heightIn(min = 44.dp)
                                    .testTag("home_profile_change")
                            ) {
                                KeyIcon(KeyGlyph.Eject, Modifier.size(16.dp), description = changeLabel)
                                Spacer(Modifier.width(5.dp))
                                Text(buttonTitle)
                            }
                        } else if (onChoose != null) {
                            LinkedKeyFace(buttonTitle, KeyGlyph.Eject, interaction, still, bounds, brass = true)
                        }
                    }
                    if (largeType || onChoose == null) {
                        display(Modifier.fillMaxWidth())
                        eject(Modifier.fillMaxWidth().padding(top = 3.dp))
                    } else {
                        Row(
                            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            display(Modifier.weight(1f))
                            eject(Modifier)
                        }
                    }
                }
            }
        }
    }
    val opened = inspection?.opened
    if (inspection != null && opened != null && !exchanging) {
        InstrumentDialog(
            onDismissRequest = { inspection.opened = null },
            modifier = Modifier.testTag("cassette_inspection"),
            title = { Text(label.name) },
            confirmButton = { InstrumentAuxKey({ inspection.opened = null }, Modifier.testTag("cassette_close")) { Text("Закрыть") } },
            scroll = opened, text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Column(
                        Modifier.fillMaxWidth().phosphorDisplay().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(inspection.status, color = LightGuide.phosphor)
                        if (subtitle.isNotBlank()) {
                            Text(
                                listOf(label.kind, subtitle).joinToString(" · "),
                                color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (folder) {
                            Text(
                                "В редакторе откроется «${inspection.configName}»",
                                Modifier.testTag("cassette_edit_target"), color = LightGuide.ink
                            )
                        }
                        if (activeExit != null) Text("Выход · $activeExit", color = LightGuide.ink)
                    }
                    listOf(
                        "Плата маршрутов" to inspection.openRules, "Редактор конфига" to inspection.editProfile,
                        "Сменить кассету" to onChoose
                    ).forEach { (title, action) ->
                        if (action != null) {
                            InstrumentAuxKey({
                                inspection.opened = null
                                action()
                            }, Modifier.fillMaxWidth().heightIn(min = 44.dp)) { Text(title) }
                        }
                    }
                }
            },
        )
    }
}

/** All cassette surfaces use the same print area and moving parts as the mounted source. */
@Composable
internal fun CassetteFace(
    kind: String,
    name: String,
    detail: String,
    mark: CountryMark? = null,
    modifier: Modifier = Modifier,
    verified: Boolean = false,
    reducedMotion: Boolean = true,
    nameTag: String? = null
) {
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(CASSETTE_ASPECT)) {
        val w = maxWidth
        val h = maxHeight
        val expandedText = !printedDetailFits(w)
        val kindSize = (w.value * .025f).coerceIn(8f, 13f)
        val nameSize = (w.value * .05f).coerceIn(12f, 32f)
        val detailSize = (w.value * .028f).coerceIn(9f, 14f)
        // The enlarged, accessible legend is outside the physical print area.
        val outside = expandedText && nameTag != null
        val printDensity = LocalDensity.current
        PrintedPart("carrier", Modifier.matchParentSize())
        // These bounds are in the native coordinate system of the Blender plate.
        Column(
            Modifier.offset(w * .167f, h * .287f).size(w * .385f, h * .361f)
                .clip(RoundedCornerShape(2.dp)),
            verticalArrangement = Arrangement.Center
        ) {
            if (!expandedText && (kind.isNotBlank() || mark != null)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    mark?.let { FlagStamp(it, Modifier.size(13.dp, 9.dp)) }
                    Text(
                        kind.uppercase(), color = LightGuide.paperInk, fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace, fontSize = kindSize.sp, lineHeight = (kindSize + 2f).sp, maxLines = 1
                    )
                }
            }
            val plate = when {
                outside -> Modifier.clearAndSetSemantics {}
                nameTag != null -> Modifier.testTag(nameTag)
                else -> Modifier
            }
            val signature = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Bold, color = Color(0xff232723),
                fontSize = with(printDensity) { nameSize.dp.toSp() },
                lineHeight = with(printDensity) { (nameSize + 3f).dp.toSp() }
            )
            val full = rememberTextMeasurer()
                .measure(name.take(96), style = signature, softWrap = false, maxLines = 1).size.width
            val split = full > with(printDensity) { (w * .385f).roundToPx() }
            val scale = printDensity.fontScale
            val header = if (expandedText || kind.isBlank() && mark == null) 0f else (kindSize + 2f) * scale
            val footer = if (expandedText || detail.isBlank()) 0f else (detailSize + 2f) * scale + h.value * .036f + 1f
            val pitch = ((h.value * .361f - header - footer - 1f) / 2f).coerceIn(11.5f, nameSize + 3f)
            val writing = if (!split) {
                signature
            } else {
                signature.copy(
                    fontSize = with(printDensity) { (pitch - 1.5f).dp.toSp() },
                    lineHeight = with(printDensity) { pitch.dp.toSp() }
                )
            }
            Text(
                name, Modifier.fillMaxWidth().weight(1f, fill = false).then(plate), style = writing,
                maxLines = if (split) 2 else 1, overflow = TextOverflow.Ellipsis
            )
            if (!expandedText && detail.isNotBlank()) {
                Spacer(Modifier.fillMaxWidth().padding(vertical = h * .018f).height(1.dp).background(Color(0x66493619)))
                Text(
                    detail, color = LightGuide.paperInk, fontSize = detailSize.sp, lineHeight = (detailSize + 2f).sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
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
    return fontScale <= 1.2f && width.value / fontScale >= FULL_LABEL_MINIMUM
}

@Composable
private fun Readout(caption: String, value: String, modifier: Modifier, lines: Int = 1) {
    Column(modifier) {
        Text(caption, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
        Text(
            value, color = LightGuide.phosphor, style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace, minLines = lines, maxLines = lines, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PrintedPart(name: String, modifier: Modifier) {
    Image(instrumentPlate(name), contentDescription = null, modifier = modifier, contentScale = ContentScale.FillBounds)
}

@Composable
private fun BayLatches(width: Dp, height: Dp, opened: () -> Float) {
    for (left in listOf(true, false)) {
        PrintedPart(
            "latch",
            Modifier.offset(width * (if (left) .031f else .917f), height * .416f)
                .size(width * .052f).graphicsLayer {
                    rotationZ = if (left) -67f * opened() else 180f + 67f * opened()
                }
        )
    }
}

@Composable
private fun CassetteReel(verified: Boolean, reducedMotion: Boolean, start: Float, modifier: Modifier) {
    val angle = if (verified && !reducedMotion) {
        val motion = rememberInfiniteTransition(label = "source-reel")
        val distance = if (start == 0f) 360f else -360f
        val period = if (start == 0f) 4200 else 3700
        motion.animateFloat(0f, distance, infiniteRepeatable(tween(period, easing = LinearEasing)), label = "rotation")
    } else {
        null
    }
    PrintedPart("reel", modifier.graphicsLayer { rotationZ = start + (angle?.value ?: 0f) })
}
