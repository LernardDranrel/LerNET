package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal const val CASSETTE_ASPECT = 880f / 444f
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

class CassetteSource(
    val name: String,
    val subtitle: String,
    val sourceId: String = name,
    val folder: Boolean = false,
    val assignedCountry: String? = null,
    val outboundJson: String? = null,
    val labelKind: CassetteKind = if (folder) CassetteKind.FOLDER else CassetteKind.PROFILE,
    val paperSubtitle: String = subtitle,
)

class CassetteControls(
    val changeLabel: String,
    val onChoose: (() -> Unit)?,
    val buttonTitle: String = "Сменить",
    val inspection: CassetteInspection? = null,
    val chooseModifier: Modifier = Modifier,
)

class CassetteReading(
    val latencyMs: Long? = null,
    val activeExit: String? = null,
    val verified: Boolean = false,
    val latencyLabel: String = "До сервера",
)

private class CassetteTravel(
    val label: CassetteLabel,
    val still: Boolean,
    val exchanging: Boolean,
    val position: () -> Float,
)

@Composable
private fun CassetteSource.rememberTravel(still: Boolean): CassetteTravel {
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
    return CassetteTravel(label, still, exchanging) { if (still) 0f else travel.value }
}

private fun Modifier.changeTarget(controls: CassetteControls, interaction: MutableInteractionSource): Modifier {
    val choose = controls.onChoose ?: return this
    if (controls.inspection != null) return this
    return clip(InstrumentShapes.medium)
        .hoverable(interaction)
        .clickable(interaction, indication = null, role = Role.Button, onClickLabel = controls.changeLabel, onClick = choose)
        .testTag("home_profile_change")
}

@Composable
private fun Modifier.inspectionTarget(inspection: CassetteInspection?): Modifier {
    if (inspection == null) return this
    val openInspection = { inspection.opened = ScrollState(0) }
    return this
        .pcbContextMenu(openInspection, "Сведения о кассете")
        .clickable(role = Role.Button, onClickLabel = "Сведения о кассете", onClick = openInspection)
        .testTag("home_profile_details")
}

/** Source identity drives the mechanism. Measurements only update the fixed display below it. */
@Composable
fun ProfileSelector(
    source: CassetteSource,
    controls: CassetteControls,
    modifier: Modifier = Modifier,
    reading: CassetteReading = CassetteReading(),
    reducedMotion: Boolean = false,
    dropTarget: Boolean = false,
) {
    val travel = source.rememberTravel(reducedMotion || LocalInstrumentMotionReduced.current)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val inspection = controls.inspection
    BoxWithConstraints(modifier.widthIn(max = 530.dp).fillMaxWidth().testTag("home_profile_line")) {
        val largeType = !printedDetailFits(maxWidth)
        // Reserve before the first live reading. A longer failover target must not
        // push the controls below the cassette while someone is pressing them.
        val twoRows = maxWidth < 400.dp * LocalDensity.current.fontScale && (source.folder || source.name.length > 14)
        Column(
            Modifier.fillMaxWidth().changeTarget(controls, interaction)
                .then(if (dropTarget || focused) Modifier.border(2.dp, LightGuide.phosphor, InstrumentShapes.medium) else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            travel.Slot(reading.verified, Modifier.inspectionTarget(inspection))
            controls.Instruments(travel, reading, interaction, largeType, twoRows)
        }
    }
    val opened = inspection?.opened
    if (inspection != null && opened != null && !travel.exchanging) {
        inspection.Details(opened, travel.label, source, reading.activeExit, controls.onChoose)
    }
}

@Composable
private fun CassetteTravel.Slot(verified: Boolean, modifier: Modifier) {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(CASSETTE_ASPECT).clip(InstrumentShapes.medium).then(modifier)) {
        val w = maxWidth
        val h = maxHeight
        PrintedPart("slot-base", Modifier.matchParentSize())
        CassetteFace(
            CassettePrint(label.kind, label.name, label.paper, label.mark),
            Modifier.matchParentSize().graphicsLayer {
                translationY = -size.height * ((position() - .27f) / .73f).coerceIn(0f, 1f)
            },
            verified = verified && !exchanging, reducedMotion = still, nameTag = "home_profile_name",
        )
        BayLatches(w, h) { (position() / .27f).coerceIn(0f, 1f) }
    }
}

@Composable
private fun CassetteControls.Instruments(
    travel: CassetteTravel,
    reading: CassetteReading,
    interaction: MutableInteractionSource,
    largeType: Boolean,
    twoRows: Boolean,
) {
    Box(Modifier.fillMaxWidth(.99f).padding(top = 2.dp)) {
        Column {
            if (largeType) travel.label.AccessibleLabel()
            if (largeType || onChoose == null) {
                reading.Display(Modifier.fillMaxWidth(), travel.exchanging, twoRows)
                Eject(Modifier.fillMaxWidth().padding(top = 3.dp), interaction, travel.still)
            } else {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    reading.Display(Modifier.weight(1f), travel.exchanging, twoRows)
                    Eject(Modifier, interaction, travel.still)
                }
            }
        }
    }
}

@Composable
private fun CassetteLabel.AccessibleLabel() {
    Row(
        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        mark?.let { FlagStamp(it, Modifier.size(16.dp, 12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(
                name, Modifier.testTag("home_profile_name"), style = MaterialTheme.typography.titleSmall,
                color = LightGuide.ink, maxLines = 3, overflow = TextOverflow.Ellipsis
            )
            Text(
                listOf(kind, detail).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
    }
}

@Composable
private fun CassetteReading.Display(modifier: Modifier, exchanging: Boolean, twoRows: Boolean) {
    Row(
        modifier.testTag("source_telemetry").phosphorDisplay().height(IntrinsicSize.Min)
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

@Composable
private fun CassetteControls.Eject(modifier: Modifier, interaction: MutableInteractionSource, still: Boolean) {
    if (inspection != null && onChoose != null) {
        InstrumentAuxKey(
            onChoose,
            modifier.then(chooseModifier).heightIn(min = 44.dp)
                .testTag("home_profile_change")
        ) {
            KeyIcon(KeyGlyph.Eject, Modifier.size(16.dp), description = changeLabel)
            Spacer(Modifier.width(5.dp))
            Text(buttonTitle)
        }
    } else if (onChoose != null) {
        LinkedKeyFace(buttonTitle, KeyGlyph.Eject, interaction, still, modifier, brass = true)
    }
}

@Composable
private fun CassetteInspection.Details(
    scroll: ScrollState,
    label: CassetteLabel,
    source: CassetteSource,
    activeExit: String?,
    onChoose: (() -> Unit)?,
) {
    InstrumentDialog(
        onDismissRequest = { opened = null },
        layout = DialogLayout(modifier = Modifier.testTag("cassette_inspection")),
        title = { Text(label.name) },
        confirmButton = { InstrumentAuxKey({ opened = null }, Modifier.testTag("cassette_close")) { Text("Закрыть") } },
        scroll = scroll, text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Column(
                    Modifier.fillMaxWidth().phosphorDisplay().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(status, color = LightGuide.phosphor)
                    if (source.subtitle.isNotBlank()) {
                        Text(
                            listOf(label.kind, source.subtitle).joinToString(" · "),
                            color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (source.folder) {
                        Text(
                            "В редакторе откроется «$configName»",
                            Modifier.testTag("cassette_edit_target"), color = LightGuide.ink
                        )
                    }
                    if (activeExit != null) Text("Выход · $activeExit", color = LightGuide.ink)
                }
                listOf(
                    "Плата маршрутов" to openRules, "Редактор конфига" to editProfile,
                    "Сменить кассету" to onChoose
                ).forEach { (title, action) ->
                    if (action != null) {
                        InstrumentAuxKey({
                            opened = null
                            action()
                        }, Modifier.fillMaxWidth().heightIn(min = 44.dp)) { Text(title) }
                    }
                }
            }
        },
    )
}

@Composable
internal fun printedDetailFits(width: Dp): Boolean {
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
internal fun PrintedPart(name: String, modifier: Modifier) {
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
