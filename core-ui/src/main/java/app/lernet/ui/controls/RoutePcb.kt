package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.routing.policy.PolicyTarget
import kotlin.math.ceil

private val paper = Color(0xFFFFF3DC)
private val brass = Color(0xFFEBC786)
internal val pcbScrews = Color(0xFFC7A576)
internal val pcbLacquer = Color(0xFF10241A)
private val darkenedBoard = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            .40f, .20f, .10f, 0f, 0f,
            .18f, .42f, .10f, 0f, 0f,
            .18f, .20f, .32f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)
private val logicBoard = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1.03f, .15f, .06f, 0f, 0f,
            .11f, .95f, .04f, 0f, 0f,
            .08f, .10f, .78f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)
private val boardEdge = RoundedCornerShape(6.dp)

/** The silk screen, glass and LEDs are registered to the corresponding features on the rendered plate. */
private const val PANEL_EDGE = 13f
internal const val PCB_RULE_CONTACT_Y = 51f
private const val PANEL_VERTICAL = 11f
private const val TITLE_GAP = 7f
private const val CHIP_SIDE = 56f
private const val CHIP_GAP = 8f
private const val LCD_EDGE = 8f
private const val LCD_TOP = 7f
private const val ROW_SPACE = 4f
private const val ROW_CLEARANCE = 2f
private const val LABEL_GAP = 5f
private const val FOLD_SPACE = 27f

private val plateTitle = TextStyle(fontSize = 17.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
private val plateLogic = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
private val plateLabel = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontFamily = FontFamily.Monospace)
private val plateValue = TextStyle(
    fontSize = 13.sp,
    lineHeight = 16.sp,
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.SemiBold
)

private fun labelWidth(width: Float) = if (width >= 280f) 62f else 49f
private fun glassWidth(width: Float) = width - 2 * PANEL_EDGE - CHIP_SIDE - CHIP_GAP - 2 * LCD_EDGE

private fun putValueOnSeparateLine(value: String, available: Float, measure: TextMeasurer, density: Density): Boolean {
    if ('\n' in value) return true
    val width = with(density) { available.dp.roundToPx() }
    return value.splitToSequence(' ', '\n', '\t').any { word ->
        word.isNotEmpty() && measure.measure(word, plateValue, softWrap = false, maxLines = 1).size.width > width
    }
}

/** The same ink positions determine the copper layout and the print on very tall plates. */
private class PcbPrint(private val measure: TextMeasurer, private val density: Density) {
    class Line(val ink: Color, val layout: TextLayoutResult, val at: Offset, val row: Int)

    fun searchLine(panel: PcbRulePanel, bounds: Rect, query: String): Rect? {
        val lines = mutableListOf<Line>()
        layout(panel, bounds.width, lines)
        for (line in lines) {
            if (line.row < 0) continue
            line.findMatch(query, bounds)?.let { return it }
        }
        return null
    }

    private fun Line.findMatch(query: String, bounds: Rect): Rect? {
        val result = layout
        val text = result.layoutInput.text.text
        val needle = if ('\u200B' in text) query.domainLines() else query
        val index = text.indexOf(needle, ignoreCase = true)
        if (index < 0) return null
        val first = result.getLineForOffset(index)
        val last = result.getLineForOffset(index + needle.lastIndex)
        // Conventional rows share the extra clearance at the bottom of the plate.
        val factor = density.density
        val extra = if (bounds.height * factor > TALL_PRINT_PX) 0f else row * ROW_CLEARANCE
        val top = bounds.top + at.y / factor - extra
        return Rect(bounds.left, top + result.getLineTop(first) / factor, bounds.right, top + result.getLineBottom(last) / factor)
    }

    fun layout(panel: PcbRulePanel, width: Float, output: MutableList<Line>? = null): Float {
        var row = -1
        fun line(text: String, style: TextStyle, available: Float, ink: Color, x: Float, y: Float): Float = with(density) {
            val result = measure.measure(text, style, constraints = Constraints(maxWidth = available.dp.roundToPx().coerceAtLeast(1)))
            output?.add(Line(ink, result, Offset(x.dp.toPx(), y.dp.toPx()), row))
            result.size.height.toDp().value
        }
        val title = line(panel.title, plateTitle, width - 2 * PANEL_EDGE - FOLD_SPACE, paper, PANEL_EDGE, PANEL_VERTICAL)
        val glass = glassWidth(width)
        val label = labelWidth(width)
        val valueColumn = glass - label - LABEL_GAP
        val x = PANEL_EDGE + LCD_EDGE
        val y = PANEL_VERTICAL + title + TITLE_GAP + LCD_TOP
        val readout = panel.readout
        val logic = line(readout.logic, plateLogic, glass, brass, x, y)
        var rows = 0.0
        for (condition in readout.rows) {
            val (key, value) = condition
            row++
            val top = y + logic + 1.5f * ROW_SPACE + rows.toFloat()
            val separate = putValueOnSeparateLine(value, valueColumn, measure, density)
            val h = line(key, plateLabel, if (separate) glass else label, Color(0xFFA8C6B9), x, top)
            val height = if (separate) {
                h + line(condition.printed, plateValue, glass, readout.face.phosphor, x, top + h)
            } else {
                maxOf(h, line(value, plateValue, valueColumn, readout.face.phosphor, x + label + LABEL_GAP, top))
            }
            rows += height + ROW_SPACE + ROW_CLEARANCE
        }
        val lcd = logic + 2 * LCD_TOP + ROW_SPACE + rows.toFloat()
        return ceil(2 * PANEL_VERTICAL + TITLE_GAP + title + maxOf(lcd, 58f) + 3f)
    }
}

@Composable
fun rememberPcbPanelHeight(): (PcbRulePanel, Float) -> Float {
    val measure = rememberTextMeasurer(cacheSize = 128)
    val density = LocalDensity.current
    return remember(measure, density) {
        val print = PcbPrint(measure, density)
        return@remember { panel, width -> print.layout(panel, width) }
    }
}

/** Locate the actual wrapped line in world coordinates. Measuring happens only on confirmation. */
@Composable
internal fun rememberPcbSearchLine(): (PcbRulePanel, Rect, String) -> Rect? {
    val measure = rememberTextMeasurer(cacheSize = 128)
    val density = LocalDensity.current
    return remember(measure, density) {
        val print = PcbPrint(measure, density)
        print::searchLine
    }
}

/** World dimensions stay independent of the window, zoom, and the platform's layout size limit. */

private const val TALL_PRINT_PX = 8192f

private data class PcbLights(val board: Color, val led: Color, val enabled: Boolean, val selected: Boolean, val matched: Boolean)

/**
 * Compose packs width and height into one constrained value. A long imported list may be taller
 * than the largest representable layer. Store the vector print in a bounded layout, then undo
 * that scale in the scene. The camera, contact coordinates and input all use the original size.
 */
@Composable
private fun LongPcbModule(
    panel: PcbRulePanel,
    frame: PcbFrame,
    lights: PcbLights,
    exit: String,
    rank: String,
    fold: @Composable (() -> Unit)?,
) {
    val density = LocalDensity.current
    val height = with(density) { frame.height.dp.roundToPx().toFloat() }
    val ratio = height / TALL_PRINT_PX
    val measure = rememberTextMeasurer(cacheSize = 128)
    val print = remember(panel, frame.width, measure, density) {
        mutableListOf<PcbPrint.Line>().also { PcbPrint(measure, density).layout(panel, frame.width, it) }
    }
    val layer = Modifier.graphicsLayer(scaleY = ratio, transformOrigin = TransformOrigin(0f, 0f))
        .size(frame.width.dp, with(density) { TALL_PRINT_PX.toDp() })
    Box(layer.then(frame.controls)) {
        Canvas(Modifier.matchParentSize()) {
            scale(1f, 1f / ratio, Offset.Zero) {
                val whole = Size(size.width, height)
                val edge = CornerRadius(6.dp.toPx())
                drawRoundRect(lights.board, size = whole, cornerRadius = edge)
                drawRoundRect(
                    if (lights.selected) brass else Color(0xFF829B8B), size = whole, cornerRadius = edge,
                    style = Stroke((if (lights.selected) 3 else 2).dp.toPx())
                )
                val title = print.first()
                val top = title.at.y + title.layout.size.height + TITLE_GAP.dp.toPx()
                val left = PANEL_EDGE.dp.toPx()
                val glass = Size((glassWidth(frame.width) + LCD_EDGE * 2f).dp.toPx(), height - top - PANEL_VERTICAL.dp.toPx())
                drawRoundRect(pcbLacquer, Offset(left, top), glass, CornerRadius(3.dp.toPx()))
                drawRoundRect(Color(0xFF9AA587), Offset(left, top), glass, CornerRadius(3.dp.toPx()), style = Stroke(1.dp.toPx()))
                repeat(3) { pin ->
                    val y = (PCB_RULE_CONTACT_Y + (pin - 1) * 5).dp.toPx()
                    for (x in listOf(0f, size.width - 8.dp.toPx())) {
                        drawLine(brass, Offset(x, y), Offset(x + 8.dp.toPx(), y), 2.dp.toPx())
                    }
                }
                for (line in print) drawText(line.layout, color = line.ink, topLeft = line.at)
            }
        }
        Box(
            Modifier.fillMaxWidth().graphicsLayer(scaleY = 1f / ratio, transformOrigin = TransformOrigin(0f, 0f))
        ) {
            val top = with(density) { (print.first().at.y + print.first().layout.size.height).toDp() } + TITLE_GAP.dp
            Image(
                instrumentPlate("route-pcb-chip-" + panel.readout.face.plate), null,
                Modifier.align(Alignment.TopEnd).padding(top = top, end = PANEL_EDGE.dp).size(CHIP_SIDE.dp, 43.dp),
                contentScale = ContentScale.Fit
            )
            ModuleCorner(rank, fold)
        }
        Row(
            Modifier.align(Alignment.BottomEnd).graphicsLayer(scaleY = 1f / ratio, transformOrigin = TransformOrigin(1f, 1f))
                .padding(end = PANEL_EDGE.dp, bottom = PANEL_VERTICAL.dp)
                .width(CHIP_SIDE.dp).background(Color(0xFF182A24), RoundedCornerShape(3.dp)).padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
        ) {
            InstrumentLamp(if (lights.enabled) lights.led else LightGuide.muted, Modifier.size(if (lights.matched) 8.dp else 6.dp))
            LcdText(exit, lights.led, 9.5f)
        }
    }
}

@Composable
fun RoutePcbModule(
    panel: PcbRulePanel,
    exit: String,
    rank: String,
    status: PcbModuleState,
    frame: PcbFrame,
    fold: @Composable (() -> Unit)? = null,
) {
    val readout = panel.readout
    val face = readout.face
    val density = LocalDensity.current
    val light = PcbSocket.entries.firstOrNull { it.mark == exit }?.light ?: face.phosphor
    val board = face.boardColor()
    val (enabled, selected, matched) = status
    val label = frame.controls.semantics {
        val fallback = if (face == PcbRuleFace.OTHERWISE) "Если ни одно условие на этом уровне не подошло" else ""
        contentDescription = listOf(panel.title, readout.logic, exit, fallback, if (enabled) "" else "Отключено")
            .filter(String::isNotBlank).joinToString(". ")
    }
    val surface = PcbFrame(frame.width, frame.height, label)
    if (frame.height * density.density > TALL_PRINT_PX) {
        LongPcbModule(panel, surface, PcbLights(board, light, enabled, selected, matched), exit, rank, fold)
        return
    }
    BoxWithConstraints(
        surface.sized.background(Brush.linearGradient(listOf(board.copy(alpha = .87f), board, Color(0xFF263D34))), boardEdge)
            .border((if (selected) 2 else 1).dp, if (selected) brass else Color(0xFF829B8B), boardEdge)
    ) {
        val label = labelWidth(maxWidth.value)
        val valueColumn = glassWidth(maxWidth.value) - label - LABEL_GAP
        Canvas(Modifier.matchParentSize()) {
            drawRuleFrame()
        }
        Column(Modifier.fillMaxSize().padding(horizontal = PANEL_EDGE.dp, vertical = PANEL_VERTICAL.dp)) {
            Text(panel.title, Modifier.fillMaxWidth().padding(end = FOLD_SPACE.dp), color = paper, style = plateTitle)
            Spacer(Modifier.height(TITLE_GAP.dp))
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP.dp)) {
                RuleGlass(readout, label, valueColumn, Modifier.weight(1f))
                RuleChip(face, exit, light, status)
            }
        }
        ModuleCorner(rank, fold)
    }
}

@Composable
private fun BoxScope.ModuleCorner(rank: String, fold: @Composable (() -> Unit)?) {
    if (fold != null) {
        Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp)) { fold() }
    } else if (rank.isNotBlank()) {
        Box(
            Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 7.dp)
                .background(Color(0xFF22392E), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
            LcdText(rank, paper, 9f)
        }
    }
}

@Composable
private fun LcdText(text: String, ink: Color, size: Float, modifier: Modifier = Modifier) {
    val fit = size / LocalDensity.current.fontScale.coerceAtLeast(1f)
    Text(
        text, modifier, color = ink, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
        fontSize = fit.sp, lineHeight = (fit + .8f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun RoutePcbMini(face: PcbRuleFace, enabled: Boolean, modifier: Modifier = Modifier) {
    val filter = if (!enabled) {
        darkenedBoard
    } else if (face == PcbRuleFace.LOGIC) {
        logicBoard
    } else {
        null
    }
    Image(
        instrumentPlate("route-pcb-" + face.plate), null, modifier.size(34.dp, 21.dp),
        contentScale = ContentScale.Fit, colorFilter = filter
    )
}

@Composable
fun RoutePcbTerminal(
    title: String,
    socket: PcbSocket?,
    status: PcbModuleState,
    modifier: Modifier = Modifier,
    target: PolicyTarget? = null,
) {
    val light = socket?.light ?: PcbSocket.VPN.light
    Row(
        modifier.semantics { contentDescription = title }
            .background(Brush.linearGradient(listOf(Color(0xFF4B624B), Color(0xFF273E32), Color(0xFF1D3028))), boardEdge)
            .border((if (status.selected) 2 else 1).dp, if (status.selected) brass else Color(0xFF7D8F6E), boardEdge)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TerminalImage(socket, light, status)
        Column(Modifier.weight(1f)) {
            val mark = when (target) {
                is PolicyTarget.Profile -> "КОНФИГ"
                is PolicyTarget.Folder -> "ПАПКА"
                else -> socket?.mark ?: "Вход на плату"
            }
            LcdText(mark, light, 9.5f)
            val legend = when {
                target is PolicyTarget.Profile -> title.removePrefix("Конфиг: ")
                target is PolicyTarget.Folder -> title.removePrefix("Папка: ")
                socket == PcbSocket.BLOCK || socket == PcbSocket.DIRECT -> socket.caption
                else -> title
            }
            TerminalTitle(legend, socket)
        }
    }
}

private fun DrawScope.drawRuleFrame() {
    val screw = 3.dp.toPx()
    for (x in listOf(screw * 2, size.width - screw * 2)) {
        for (y in listOf(screw * 2, size.height - screw * 2)) {
            val at = Offset(x, y)
            drawCircle(Color(0xFF283730), screw + 1.dp.toPx(), at)
            drawCircle(pcbScrews, screw, at)
            drawLine(pcbLacquer, at - Offset(screw * .6f, screw * .45f), at + Offset(screw * .6f, screw * .45f), 1.dp.toPx())
        }
    }
    val contact = PCB_RULE_CONTACT_Y.dp.toPx()
    repeat(3) { pin ->
        val y = contact + (pin - 1) * 5.dp.toPx()
        val length = 8.dp.toPx()
        drawLine(brass, Offset(0f, y), Offset(length, y), 2.dp.toPx())
        drawLine(brass, Offset(size.width - length, y), Offset(size.width, y), 2.dp.toPx())
    }
}

@Composable
private fun RuleGlass(readout: PcbRuleReadout, label: Float, valueColumn: Float, modifier: Modifier) {
    val face = readout.face
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val glassShape = RoundedCornerShape(3.dp)
    Box(
        modifier.fillMaxHeight().background(
            Brush.linearGradient(listOf(Color(0xFF142D27), Color(0xFF0D201B))), glassShape
        )
            .border(1.dp, Color(0xFF9AA587), glassShape)
    ) {
        Canvas(Modifier.matchParentSize()) {
            var y = 2.dp.toPx()
            while (y < size.height - 2.dp.toPx()) {
                drawLine(
                    Color.Black.copy(alpha = .20f), Offset(2.dp.toPx(), y),
                    Offset(size.width - 2.dp.toPx(), y), 1f
                )
                y += 3.dp.toPx()
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = LCD_EDGE.dp, vertical = LCD_TOP.dp)) {
            Text(readout.logic, color = brass, style = plateLogic)
            Spacer(Modifier.height(ROW_SPACE.dp))
            for (condition in readout.rows) {
                val (key, value) = condition
                val line = Modifier.fillMaxWidth().padding(vertical = (ROW_SPACE / 2f).dp)
                if (putValueOnSeparateLine(value, valueColumn, measure, density)) {
                    Column(line) {
                        Text(key, color = Color(0xFFA8C6B9), style = plateLabel)
                        val accessible = if (condition.printed == value) {
                            Modifier
                        } else {
                            Modifier.clearAndSetSemantics { text = AnnotatedString(value) }
                        }
                        Text(condition.printed, accessible, color = face.phosphor, style = plateValue)
                    }
                } else {
                    Row(line, horizontalArrangement = Arrangement.spacedBy(LABEL_GAP.dp)) {
                        Text(key, Modifier.width(label.dp), color = Color(0xFFA8C6B9), style = plateLabel)
                        Text(value, Modifier.weight(1f), color = face.phosphor, style = plateValue)
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleChip(face: PcbRuleFace, exit: String, light: Color, status: PcbModuleState) {
    Column(Modifier.width(CHIP_SIDE.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
        Image(
            instrumentPlate("route-pcb-chip-" + face.plate), null, Modifier.fillMaxWidth().height(43.dp),
            contentScale = ContentScale.Fit
        )
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF182A24), RoundedCornerShape(3.dp))
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
        ) {
            Canvas(Modifier.size(6.dp)) {
                if (status.matched) {
                    drawCircle(
                        Brush.radialGradient(
                            listOf(brass, Color.Transparent),
                            center, size.width
                        ),
                        size.width
                    )
                }
                drawCircle(light.copy(alpha = if (status.enabled) .95f else .32f))
            }
            LcdText(exit, light, 9.5f)
        }
    }
}

@Composable
private fun TerminalImage(socket: PcbSocket?, light: Color, status: PcbModuleState) {
    Box(Modifier.width((if (socket == null) 69 else 38).dp).height(44.dp), contentAlignment = Alignment.Center) {
        Image(
            instrumentPlate(if (socket == null) "route-pcb-ingress" else "route-pcb-socket"), null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Fit
        )
        if (socket != null) {
            Canvas(Modifier.fillMaxSize()) {
                val radius = size.width * .115f
                if (status.matched) {
                    drawCircle(
                        Brush.radialGradient(listOf(light, Color.Transparent), center, radius * 3f),
                        radius * 3f, center
                    )
                }
                drawCircle(
                    light.copy(
                        alpha = if (status.matched) {
                            .96f
                        } else if (status.enabled) {
                            .50f
                        } else {
                            .17f
                        }
                    ),
                    radius
                )
            }
        }
    }
}

@Composable
private fun TerminalTitle(legend: String, socket: PcbSocket?) {
    // The label and its scale belong to the terminal, independent of camera zoom.
    BoxWithConstraints {
        val ink = LocalDensity.current
        val measure = rememberTextMeasurer()
        val defaultStyle = LocalTextStyle.current
        val width = constraints.maxWidth
        val sizes = if (socket != null && legend.none(Char::isWhitespace)) listOf(12, 11, 10) else listOf(14, 12, 11)
        val style = remember(ink, defaultStyle, measure, legend, sizes, width) {
            val options = sizes.map { size ->
                defaultStyle.copy(
                    fontSize = with(ink) { size.dp.toSp() }, lineHeight = with(ink) { 16.dp.toSp() },
                    fontWeight = FontWeight.SemiBold
                )
            }
            val lines = if (legend.none(Char::isWhitespace)) 1 else 2
            fun fits(test: TextStyle, count: Int) = !measure.measure(
                legend, test,
                constraints = Constraints(maxWidth = width), maxLines = count
            ).hasVisualOverflow
            options.firstOrNull { fits(it, lines) } ?: options.firstOrNull { fits(it, 2) } ?: options.last()
        }
        Text(legend, color = paper, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun PcbRuleFace.boardColor() = when (this) {
    PcbRuleFace.NETWORK -> Color(0xFF346852)
    PcbRuleFace.DOMAIN -> Color(0xFF2C5D65)
    PcbRuleFace.COUNTRY -> Color(0xFF634D62)
    PcbRuleFace.LOGIC -> Color(0xFF425849)
    PcbRuleFace.OTHERWISE -> Color(0xFF4F5751)
}
