package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyTarget
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class PcbRuleFace(val plate: String, val label: String, val phosphor: Color) {
    NETWORK("network", "Сеть", Color(0xFFB7EBBD)),
    DOMAIN("domain", "Домен", Color(0xFFC5EFFF)),
    COUNTRY("country", "Страна", Color(0xFFF7D1E5)),
    LOGIC("otherwise", "Условия", Color(0xFFFFE0A6)),
    OTHERWISE("otherwise", "Иначе", Color(0xFFF6E2B6));

    companion object {
        fun forRule(conditions: RuleConditions, otherwise: Boolean, hasChildren: Boolean): PcbRuleFace = when {
            otherwise -> OTHERWISE
            hasChildren || conditions.blocks.size != 1 -> LOGIC
            else -> when (conditions.blocks.single().kind) {
                ConditionKind.CONNECTION_NETWORK -> NETWORK
                ConditionKind.DOMAIN -> DOMAIN
                ConditionKind.GEOIP -> COUNTRY
                else -> LOGIC
            }
        }
    }
}

enum class PcbSocket(val mark: String, val caption: String, val light: Color) {
    DIRECT("ПРЯМО", "Напрямую", Color(0xFFA9E7BD)),
    VPN("VPN", "Через VPN", Color(0xFFF5CF90)),
    BLOCK("БЛОК", "Блокировка", Color(0xFFFFBA9B)),
    CHANNEL("КАНАЛ", "Канал", Color(0xFFA7D8F1));

    companion object {
        fun forTarget(target: PolicyTarget): PcbSocket = when (target) {
            PolicyTarget.Direct -> DIRECT
            PolicyTarget.Block -> BLOCK
            is PolicyTarget.Channel -> CHANNEL
            else -> VPN
        }
    }
}

data class PcbConditionRow(val label: String, val value: String)
data class PcbRuleReadout(val face: PcbRuleFace, val logic: String, val rows: List<PcbConditionRow>)
data class PcbRulePanel(val title: String, val readout: PcbRuleReadout)

fun pcbRuleReadout(
    conditions: RuleConditions,
    otherwise: Boolean,
    children: List<String>,
): PcbRuleReadout {
    val face = PcbRuleFace.forRule(conditions, otherwise, children.isNotEmpty())
    return when {
        otherwise -> PcbRuleReadout(face, "ИНАЧЕ", listOf(PcbConditionRow("Вход", "Остальной трафик")))
        conditions.blocks.isEmpty() && children.isNotEmpty() -> PcbRuleReadout(face, "ИЛИ · любая подветка",
            children.mapIndexed { index, name -> PcbConditionRow((index + 1).toString(), name) })
        conditions.blocks.isEmpty() -> PcbRuleReadout(face, "УСЛОВИЯ", listOf(PcbConditionRow("Правило", "Не задано")))
        else -> {
            val logic = when {
                conditions.blocks.size == 1 -> "УСЛОВИЕ"
                conditions.join == MatchJoin.AND -> "И · все условия"
                else -> "ИЛИ · любое условие"
            }
            PcbRuleReadout(face, logic, conditions.blocks.map { block ->
                val label = when (block.kind) {
                    ConditionKind.DOMAIN -> "Домен"
                    ConditionKind.GEOIP -> "Страна"
                    ConditionKind.PRIVATE -> "Частная"
                    ConditionKind.CIDR -> "Подсеть"
                    ConditionKind.APP -> "Прилож."
                    ConditionKind.PROCESS -> "Процесс"
                    ConditionKind.CONNECTION_NETWORK -> "Сеть"
                }
                val value = block.displayValues().joinToString(" · ").ifBlank { "Не задано" }
                PcbConditionRow(label, value)
            })
        }
    }
}

private val paper = Color(0xFFFFF3DC)
private val brass = Color(0xFFEBC786)
private val screws = Color(0xFFC7A576)
private val lacquer = Color(0xFF10241A)
private val darkenedBoard = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .40f, .20f, .10f, 0f, 0f,
    .18f, .42f, .10f, 0f, 0f,
    .18f, .20f, .32f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)))
private val logicBoard = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    1.03f, .15f, .06f, 0f, 0f,
    .11f, .95f, .04f, 0f, 0f,
    .08f, .10f, .78f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)))
private val boardEdge = RoundedCornerShape(6.dp)

/** The silk screen, glass and LEDs are registered to the corresponding features on the rendered plate. */
private const val PANEL_EDGE = 13f
private const val PANEL_VERTICAL = 11f
private const val TITLE_GAP = 7f
private const val CHIP_SIDE = 56f
private const val CHIP_GAP = 8f
private const val LCD_EDGE = 8f
private const val LCD_TOP = 7f
private const val ROW_SPACE = 4f
private const val LABEL_GAP = 5f
private const val FOLD_SPACE = 27f

private val plateTitle = TextStyle(fontSize = 17.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
private val plateLogic = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
private val plateLabel = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontFamily = FontFamily.Monospace)
private val plateValue = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)

private fun labelWidth(width: Float) = if (width >= 280f) 62f else 49f
private fun glassWidth(width: Float) = width - 2 * PANEL_EDGE - CHIP_SIDE - CHIP_GAP - 2 * LCD_EDGE

private fun putValueOnSeparateLine(value: String, available: Float, measure: TextMeasurer, density: Density): Boolean {
    val width = with(density) { available.dp.roundToPx() }
    return value.split(' ', '\n', '\t').any { word ->
        word.isNotEmpty() && measure.measure(word, plateValue, softWrap = false, maxLines = 1).size.width > width
    }
}

/** Height is calculated using the same styles and row widths as the LCD itself. */
@Composable
fun rememberPcbPanelHeight(): (PcbRulePanel, Float) -> Float {
    val measure = rememberTextMeasurer(cacheSize = 128)
    val density = LocalDensity.current
    return androidx.compose.runtime.remember(measure, density) {
        { panel, width ->
            fun measured(text: String, style: TextStyle, available: Float): Float = with(density) {
                measure.measure(text, style, constraints = Constraints(maxWidth = available.dp.roundToPx().coerceAtLeast(1)))
                    .size.height.toDp().value
            }
            val title = measured(panel.title, plateTitle, width - 2 * PANEL_EDGE - FOLD_SPACE)
            val glass = glassWidth(width)
            val label = labelWidth(width)
            val rows = panel.readout.rows.sumOf { (key, value) ->
                val valueColumn = glass - label - LABEL_GAP
                val lineHeight = if (putValueOnSeparateLine(value, valueColumn, measure, density)) {
                    measured(key, plateLabel, glass) + measured(value, plateValue, glass)
                } else {
                    maxOf(measured(key, plateLabel, label), measured(value, plateValue, valueColumn))
                }
                (lineHeight + ROW_SPACE + 2f).toDouble()
            }.toFloat()
            val lcd = measured(panel.readout.logic, plateLogic, glass) + 2 * LCD_TOP + ROW_SPACE + rows
            ceil(2 * PANEL_VERTICAL + TITLE_GAP + title + maxOf(lcd, 58f) + 3f)
        }
    }
}

@Composable
fun RoutePcbModule(
    panel: PcbRulePanel,
    exit: String,
    rank: String,
    enabled: Boolean,
    selected: Boolean,
    matched: Boolean,
    modifier: Modifier = Modifier,
    fold: @Composable (() -> Unit)? = null,
) {
    val readout = panel.readout
    val face = readout.face
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val light = PcbSocket.entries.firstOrNull { it.mark == exit }?.light ?: face.phosphor
    val board = when (face) {
        PcbRuleFace.NETWORK -> Color(0xFF346852)
        PcbRuleFace.DOMAIN -> Color(0xFF2C5D65)
        PcbRuleFace.COUNTRY -> Color(0xFF634D62)
        PcbRuleFace.LOGIC -> Color(0xFF425849)
        PcbRuleFace.OTHERWISE -> Color(0xFF4F5751)
    }
    BoxWithConstraints(modifier.semantics {
        val fallback = if (face == PcbRuleFace.OTHERWISE) "Если ни одно условие на этом уровне не подошло" else ""
        contentDescription = listOf(panel.title, readout.logic, exit, fallback, if (enabled) "" else "Отключено")
            .filter(String::isNotBlank).joinToString(". ")
    }.background(Brush.linearGradient(listOf(board.copy(alpha = .87f), board, Color(0xFF263D34))), boardEdge)
        .border((if (selected) 2 else 1).dp, if (selected) brass else Color(0xFF829B8B), boardEdge)) {
        val label = labelWidth(maxWidth.value)
        val valueColumn = glassWidth(maxWidth.value) - label - LABEL_GAP
        Canvas(Modifier.matchParentSize()) {
            val screw = 3.dp.toPx()
            for (x in listOf(screw * 2, size.width - screw * 2)) {
                for (y in listOf(screw * 2, size.height - screw * 2)) {
                    val at = Offset(x, y)
                    drawCircle(Color(0xFF283730), screw + 1.dp.toPx(), at)
                    drawCircle(screws, screw, at)
                    drawLine(lacquer, at - Offset(screw * .6f, screw * .45f), at + Offset(screw * .6f, screw * .45f), 1.dp.toPx())
                }
            }
            val contact = 51.dp.toPx()
            repeat(3) { pin ->
                val y = contact + (pin - 1) * 5.dp.toPx()
                drawLine(brass, Offset(0f, y), Offset(8.dp.toPx(), y), 2.dp.toPx(), StrokeCap.Round)
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = PANEL_EDGE.dp, vertical = PANEL_VERTICAL.dp)) {
            Text(panel.title, Modifier.fillMaxWidth().padding(end = FOLD_SPACE.dp), color = paper, style = plateTitle)
            Spacer(Modifier.height(TITLE_GAP.dp))
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP.dp)) {
                val glassShape = RoundedCornerShape(3.dp)
                Box(Modifier.weight(1f).fillMaxHeight().background(
                    Brush.linearGradient(listOf(Color(0xFF142D27), Color(0xFF0D201B))), glassShape)
                    .border(1.dp, Color(0xFF9AA587), glassShape)) {
                    Canvas(Modifier.matchParentSize()) {
                        var y = 2.dp.toPx()
                        while (y < size.height - 2.dp.toPx()) {
                            drawLine(Color.Black.copy(alpha = .20f), Offset(2.dp.toPx(), y),
                                Offset(size.width - 2.dp.toPx(), y), 1f)
                            y += 3.dp.toPx()
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = LCD_EDGE.dp, vertical = LCD_TOP.dp)) {
                        Text(readout.logic, color = brass, style = plateLogic)
                        Spacer(Modifier.height(ROW_SPACE.dp))
                        for ((key, value) in readout.rows) {
                            val line = Modifier.fillMaxWidth().padding(vertical = (ROW_SPACE / 2f).dp)
                            if (putValueOnSeparateLine(value, valueColumn, measure, density)) {
                                Column(line) {
                                    Text(key, color = Color(0xFFA8C6B9), style = plateLabel)
                                    Text(value, color = face.phosphor, style = plateValue)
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
                Column(Modifier.width(CHIP_SIDE.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    Image(instrumentPlate("route-pcb-chip-" + face.plate), null, Modifier.fillMaxWidth().height(43.dp),
                        contentScale = ContentScale.Fit)
                    Row(Modifier.fillMaxWidth().background(Color(0xFF182A24), RoundedCornerShape(3.dp))
                        .padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                        Canvas(Modifier.size(6.dp)) {
                            if (matched) drawCircle(Brush.radialGradient(listOf(brass, Color.Transparent),
                                center, size.width), size.width)
                            drawCircle(light.copy(alpha = if (enabled) .95f else .32f))
                        }
                        LcdText(exit, light, 9.5f)
                    }
                }
            }
        }
        if (fold != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp)) { fold() }
        else if (rank.isNotBlank()) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 7.dp)
                .background(Color(0xFF22392E), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 2.dp)) {
                LcdText(rank, paper, 9f)
            }
        }
    }
}

@Composable
private fun LcdText(text: String, ink: Color, size: Float, modifier: Modifier = Modifier) {
    val fit = size / LocalDensity.current.fontScale.coerceAtLeast(1f)
    Text(text, modifier, color = ink, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
        fontSize = fit.sp, lineHeight = (fit + .8f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun RoutePcbMini(face: PcbRuleFace, enabled: Boolean, modifier: Modifier = Modifier) {
    val filter = if (!enabled) darkenedBoard else if (face == PcbRuleFace.LOGIC) logicBoard else null
    Image(instrumentPlate("route-pcb-" + face.plate), null, modifier.size(34.dp, 21.dp),
        contentScale = ContentScale.Fit, colorFilter = filter)
}

@Composable
fun RoutePcbTerminal(
    title: String, socket: PcbSocket?, enabled: Boolean, selected: Boolean, matched: Boolean,
    modifier: Modifier = Modifier,
) {
    val light = socket?.light ?: PcbSocket.VPN.light
    Row(modifier.semantics { contentDescription = title }
        .background(Brush.linearGradient(listOf(Color(0xFF4B624B), Color(0xFF273E32), Color(0xFF1D3028))), boardEdge)
        .border((if (selected) 2 else 1).dp, if (selected) brass else Color(0xFF7D8F6E), boardEdge)
        .padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width((if (socket == null) 69 else 38).dp).height(44.dp), contentAlignment = Alignment.Center) {
            Image(instrumentPlate(if (socket == null) "route-pcb-ingress" else "route-pcb-socket"), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (socket != null) Canvas(Modifier.fillMaxSize()) {
                val radius = size.width * .115f
                if (matched) drawCircle(Brush.radialGradient(listOf(light, Color.Transparent), center, radius * 3f),
                    radius * 3f, center)
                drawCircle(light.copy(alpha = if (matched) .96f else if (enabled) .50f else .17f), radius)
            }
        }
        Column(Modifier.weight(1f)) {
            LcdText(socket?.mark ?: "Вход на плату", light, 9.5f)
            Text(title, color = paper, fontSize = 14.sp, lineHeight = 16.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun DrawScope.pcbVia(at: Offset, radius: Float, ink: Color, line: Float) {
    drawCircle(lacquer, radius, at)
    drawCircle(ink, radius, at, style = Stroke(line))
}

/** Plate decoration uses the same world coordinates as the modules and copper. */
fun DrawScope.drawRoutePcb(plate: Rect, unit: Float) {
    drawRect(Brush.radialGradient(listOf(Color(0xFF243D30), Color(0xFF102119)), center,
        max(size.width, size.height).coerceAtLeast(1f) * .75f))
    if (plate.width < 10f || plate.height < 10f) return
    val p = unit.coerceAtLeast(.05f)
    val rounded = CornerRadius(21f * p)
    val area = Size(plate.width, plate.height)
    drawRoundRect(Color(0xFF080C08), plate.topLeft + Offset(0f, 8f * p), area, rounded)
    drawRoundRect(Brush.linearGradient(0f to Color(0xFF426049), .42f to Color(0xFF294C39), 1f to Color(0xFF193D2D),
        start = plate.topLeft, end = plate.bottomRight), plate.topLeft, area, rounded)
    drawRoundRect(Color(0xFF10231A), plate.topLeft, area, rounded, style = Stroke(7f * p))
    drawRoundRect(Color(0x6BBD9861), plate.topLeft, area, rounded, style = Stroke(2.4f * p))
    val inner = plate.deflate(9f * p)
    if (inner.width >= 1f && inner.height >= 1f) drawRoundRect(Color(0x5C8E9760), inner.topLeft,
        Size(inner.width, inner.height), CornerRadius(12f * p), style = Stroke(p))
    val step = max(6f, 14f * p)
    val base = plate.topLeft + Offset(13f * p, 13f * p)
    var x = base.x + ceil(max(0f, -base.x) / step) * step
    while (x < min(size.width, plate.right - 13f * p)) {
        var y = base.y + ceil(max(0f, -base.y) / step) * step
        while (y < min(size.height, plate.bottom - 13f * p)) {
            drawRect(Color(0x7AA8C8A4), Offset(x, y), Size(p, p))
            y += step
        }
        x += step
    }
    for (cx in listOf(plate.left + 19f * p, plate.right - 19f * p)) {
        for (cy in listOf(plate.top + 19f * p, plate.bottom - 19f * p)) {
            val at = Offset(cx, cy)
            pcbVia(at, 7.8f * p, screws, 1.1f * p)
            drawCircle(Brush.linearGradient(listOf(Color(0xFFD7CDB5), Color(0xFF586B58)),
                at - Offset(4f, 4f) * p, at + Offset(4f, 4f) * p), 5.2f * p, at)
            drawLine(Color(0xFF29392C), at - Offset(3.7f, 1.6f) * p, at + Offset(3.7f, 1.6f) * p, 1.25f * p)
        }
    }
    for (i in 0..6) {
        val notch = i * 5.5f
        val upper = plate.topRight + Offset(-30f - notch, 40f) * p
        val lower = plate.bottomLeft + Offset(35f + notch, -27f) * p
        val topPath = listOf(upper, upper + Offset(-24f, 0f) * p, upper + Offset(-43f, 19f + notch) * p,
            upper + Offset(-100f, 19f + notch) * p)
        val lowerPath = listOf(lower, lower + Offset(17f, -19f - notch) * p, lower + Offset(66f, -19f - notch) * p)
        for (points in listOf(topPath, lowerPath)) {
            drawPath(pcbPath(points), Color(0x66D89D60), style = Stroke(1.6f * p, cap = StrokeCap.Round))
            pcbVia(points.last(), 2.1f * p, Color(0x90D1A96B), p)
        }
    }
}

fun pcbPath(points: List<Offset>, bevel: Float = 0f): Path = Path().apply {
    if (points.isEmpty()) return@apply
    moveTo(points.first().x, points.first().y)
    for (i in 1 until points.lastIndex) {
        val a = points[i - 1]
        val b = points[i]
        val c = points[i + 1]
        val before = (a - b).getDistance()
        val after = (c - b).getDistance()
        if (bevel > 0f && before > .01f && after > .01f) {
            val r = min(bevel, min(before, after) * .42f)
            val entry = b + (a - b) * (r / before)
            val exit = b + (c - b) * (r / after)
            lineTo(entry.x, entry.y)
            lineTo(exit.x, exit.y)
        } else lineTo(b.x, b.y)
    }
    lineTo(points.last().x, points.last().y)
}

fun pcbPointAt(points: List<Offset>, progress: Float): Offset? {
    val lengths = points.zipWithNext { a, b -> (a - b).getDistance() }
    var left = lengths.sum() * progress.coerceIn(0f, 1f)
    for (i in lengths.indices) {
        val length = lengths[i]
        if (left <= length && length > 0f) return points[i] + (points[i + 1] - points[i]) * (left / length)
        left -= length
    }
    return points.lastOrNull()
}

fun DrawScope.drawPcbPulse(path: List<Offset>, unit: Float, progress: Float) {
    val at = pcbPointAt(path, progress) ?: return
    val radius = max(4f * unit, 2.8f)
    val glow = Color(0xFFFFC371)
    drawCircle(Brush.radialGradient(listOf(glow, glow.copy(alpha = 0f)), at, radius * 2.8f), radius * 2.8f, at)
    drawCircle(Color(0xFFFFEDB9), radius, at)
}

fun DrawScope.drawPcbCopper(points: List<Offset>, unit: Float, lit: Boolean, tentative: Boolean = false) {
    if (points.size < 2) return
    val p = unit.coerceAtLeast(.07f)
    val path = pcbPath(points, 12f * p)
    val dash = if (tentative && lit) PathEffect.dashPathEffect(floatArrayOf(8f * p, 5f * p)) else null
    fun ink(color: Color, width: Float, pattern: PathEffect? = null) = drawPath(path, color,
        style = Stroke(width * p, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = pattern))
    if (lit) {
        ink(Color(0xED352F20), 7.4f)
        ink(Color(0x95F8B86D), 5f)
        ink(Color(0xFCFFD392), 2.6f, dash)
        ink(Color(0xD6FFECB7), .90f, dash)
    } else {
        ink(Color(0xDE192A1C), 6f)
        ink(Color(0xC7A97149), 3.65f)
        ink(Color(0xB0D9AA70), 1.1f)
    }
    for (end in listOf(points.first(), points.last())) {
        pcbVia(end, (if (lit) 3.7f else 3f) * p, if (lit) Color(0xFFFDDC9B) else Color(0xACC59255), 1.1f * p)
    }
}

/** Shortest unblocked candidate through the channels between components. Coordinates are in board units. */
fun routePcbCopper(from: Rect, to: Rect, others: List<Rect>, fromInput: Boolean, toSocket: Boolean): List<Offset> {
    if (from == to) return emptyList()
    val delta = to.center - from.center
    val right = delta.x > 0f
    val down = delta.y > 0f
    val vertical = fromInput || toSocket || abs(delta.y) >= abs(delta.x) * .8f
    val lead = 16f
    val a = if (vertical) Offset(from.center.x, if (down) from.bottom - 4f else from.top + 4f)
        else Offset(if (right) from.right - 4f else from.left + 4f, from.center.y)
    val b = if (vertical) Offset(to.center.x, if (down) to.top + 4f else to.bottom - 4f)
        else Offset(if (right) to.left + 4f else to.right - 4f, to.center.y)
    val q = a + if (vertical) Offset(0f, if (down) lead else -lead) else Offset(if (right) lead else -lead, 0f)
    val r = b + if (vertical) Offset(0f, if (down) -lead else lead) else Offset(if (right) -lead else lead, 0f)
    val walls = others.filter { it != from && it != to }.map { it.inflate(7f) }
    val frame = (walls + from + to).reduce { one, two ->
        Rect(min(one.left, two.left), min(one.top, two.top), max(one.right, two.right), max(one.bottom, two.bottom))
    }
    val xs = (listOf(q.x, r.x, (q.x + r.x) / 2f, frame.left - lead, frame.right + lead) +
        walls.flatMap { listOf(it.left, it.right) }).distinct().sortedBy { abs(it - (q.x + r.x) / 2f) }.take(18)
    val ys = (listOf(q.y, r.y, (q.y + r.y) / 2f, frame.top - lead, frame.bottom + lead) +
        walls.flatMap { listOf(it.top, it.bottom) }).distinct().sortedBy { abs(it - (q.y + r.y) / 2f) }.take(18)
    fun cost(points: List<Offset>): Float = points.zipWithNext().sumOf { (s, e) ->
        val loX = min(s.x, e.x)
        val hiX = max(s.x, e.x)
        val loY = min(s.y, e.y)
        val hiY = max(s.y, e.y)
        val hits = walls.count { w -> loX < w.right && hiX > w.left && loY < w.bottom && hiY > w.top }
        (abs(s.x - e.x) + abs(s.y - e.y) + hits * 10000f).toDouble()
    }.toFloat()
    val candidates = buildList {
        for (x in xs) add(listOf(q, Offset(x, q.y), Offset(x, r.y), r))
        for (y in ys) add(listOf(q, Offset(q.x, y), Offset(r.x, y), r))
        if (size <= 36) for (x in xs.take(6)) for (y in ys.take(6)) {
            add(listOf(q, Offset(x, q.y), Offset(x, y), Offset(r.x, y), r))
            add(listOf(q, Offset(q.x, y), Offset(x, y), Offset(x, r.y), r))
        }
    }
    return (listOf(a) + candidates.minBy(::cost) + b).fold(mutableListOf()) { path, next ->
        if (path.lastOrNull() != next) path.add(next)
        path
    }
}
