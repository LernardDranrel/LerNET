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
import androidx.compose.ui.text.style.TextOverflow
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

data class PcbRuleReadout(val face: PcbRuleFace, val condition: String, val value: String)

fun pcbRuleReadout(conditions: RuleConditions, otherwise: Boolean, children: Int, firstType: String?): PcbRuleReadout {
    val face = PcbRuleFace.forRule(conditions, otherwise, children > 0)
    val network = conditions.blocks.singleOrNull()?.connection
    val condition = when {
        otherwise -> "Правило"
        network?.transport == "wifi" -> "Wi-Fi"
        network?.transport == "ethernet" -> "Ethernet"
        network?.transport == "cellular" -> "SIM"
        conditions.blocks.size > 1 -> face.label
        conditions.blocks.isEmpty() && children > 0 -> "Развилка"
        else -> firstType ?: face.label
    }
    val value = when {
        otherwise -> "Ост. трафик"
        network != null -> network.ssid.ifBlank { network.profileName }.ifBlank { network.adapterName }
            .ifBlank { network.subscriptionName }.ifBlank { network.simSlot?.let { "Слот $it" }.orEmpty() }
            .ifBlank { network.caption() }
        conditions.blocks.size > 1 -> "${conditions.blocks.size} усл. · " +
            if (conditions.join == MatchJoin.AND) "И" else "ИЛИ"
        conditions.blocks.size == 1 -> conditions.blocks.single().displayValues().joinToString(", ").ifBlank { "Не задано" }
        children > 0 -> "ИЛИ · $children"
        else -> "Не задано"
    }
    return PcbRuleReadout(face, condition, value)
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
@Composable
fun RoutePcbModule(
    title: String, condition: String, value: String, exit: String, face: PcbRuleFace,
    rank: String, enabled: Boolean, selected: Boolean, matched: Boolean, zoom: Float,
    modifier: Modifier = Modifier,
    fold: @Composable (() -> Unit)? = null,
) {
    val overview = zoom < .67f
    val light = when (exit) {
        PcbSocket.BLOCK.mark -> PcbSocket.BLOCK.light
        PcbSocket.DIRECT.mark -> PcbSocket.DIRECT.light
        else -> face.phosphor
    }
    BoxWithConstraints(modifier.semantics {
        val fallback = if (face == PcbRuleFace.OTHERWISE) "Если ни одно условие на этом уровне не подошло" else ""
        contentDescription = listOf(title, condition, value, exit, fallback, if (enabled) "" else "Отключено")
            .filter(String::isNotBlank).joinToString(". ")
    }) {
        val w = maxWidth
        val h = maxHeight
        val ratio = (w.value / RouteBoardLayout.RULE_WIDTH).coerceIn(.65f, 1f)
        if (selected) {
            Box(Modifier.offset(w * .01f, h * .03f).size(w * .98f, h * .93f)
                .background(brass.copy(alpha = .14f), boardEdge).border(2.dp, brass, boardEdge))
        }
        val filter = if (!enabled) darkenedBoard else if (face == PcbRuleFace.LOGIC) logicBoard else null
        Image(instrumentPlate("route-pcb-" + face.plate), null, Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds, colorFilter = filter)
        if (!overview) {
            Text(title, Modifier.offset(w * .12047f, h * .132f).size(w * .49f, h * .19f),
                color = paper, fontWeight = FontWeight.Bold, fontSize = (17f * ratio).sp,
                lineHeight = (18f * ratio).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.offset(w * .10945f, h * .37433f).size(w * .4937f, h * .31931f)
                .background(Brush.verticalGradient(listOf(Color(0xFF1A3432), Color(0xFF0B201D))), RoundedCornerShape(2.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val step = 3.dp.toPx()
                var y = 2.dp.toPx()
                while (y < size.height) {
                    drawLine(Color.Black.copy(alpha = .19f), Offset(0f, y), Offset(size.width, y), 1f)
                    y += step
                }
            }
            if (overview) {
                val quick = when (face) {
                    PcbRuleFace.NETWORK -> condition
                    PcbRuleFace.COUNTRY -> value.substringBefore(',').take(6)
                    PcbRuleFace.DOMAIN -> face.label
                    PcbRuleFace.LOGIC -> when {
                        "· ИЛИ" in value || value.startsWith("ИЛИ") -> "ИЛИ"
                        value.endsWith("· И") -> "И"
                        else -> "УСЛОВИЕ"
                    }
                    PcbRuleFace.OTHERWISE -> exit.ifBlank { face.label }
                }
                LcdText(if (enabled) quick else "ПАУЗА", light, 19.5f * ratio, Modifier.padding(horizontal = 2.dp))
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = w * .022f), verticalArrangement = Arrangement.Center) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        LcdText(condition, Color(0xFFC6D6C3), 10f * ratio, Modifier.weight(1f))
                        if (enabled) LcdText(exit, light, 10f * ratio)
                    }
                    LcdText(value, face.phosphor, 13f * ratio)
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            fun lamp(x: Float, color: Color, on: Boolean) {
                val center = Offset(size.width * x, size.height * .72744f)
                val radius = size.width * .020f
                if (on) drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .66f), color.copy(alpha = 0f)),
                    center, radius * 2.45f), radius * 2.45f, center)
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF7DD), color, Color(0xFF70563A)),
                    center - Offset(radius * .28f, radius * .32f), radius * 1.4f),
                    radius, center, alpha = if (on) .98f else .24f)
            }
            lamp(.76614f, light, enabled)
            lamp(.84173f, Color(0xFFFFE195), matched)
        }
        if (rank.isNotBlank()) {
            Box(Modifier.background(Color(0xFF21372C), boardEdge).border(1.dp, Color(0xFF758B72), boardEdge)
                .padding(horizontal = 4.dp, vertical = 1.dp)) { LcdText(rank, paper, 12f) }
        }
        if (overview) RoutePcbCaption(title, selected, zoom, Modifier.align(Alignment.TopCenter).offset(y = h + 1.dp).width(w * .96f))
        if (fold != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 7.dp)) { fold() }
    }
}

@Composable
private fun LcdText(text: String, ink: Color, size: Float, modifier: Modifier = Modifier) {
    val fit = size / LocalDensity.current.fontScale.coerceAtLeast(1f)
    Text(text, modifier, color = ink, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
        fontSize = fit.sp, lineHeight = (fit + .8f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun RoutePcbCaption(title: String, selected: Boolean, zoom: Float, modifier: Modifier) {
    val labelSize = (11f / zoom.coerceAtLeast(.27f)).coerceAtMost(35f)
    Box(modifier.background(Color(0xFF152B22), boardEdge)
        .border(1.dp, if (selected) brass else Color(0xFF6F826B), boardEdge)
        .padding(horizontal = 3.dp, vertical = 1.dp), contentAlignment = Alignment.Center) {
        Text(title, color = if (selected) brass else paper, fontSize = labelSize.sp, lineHeight = (labelSize + 1f).sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun RoutePcbMini(face: PcbRuleFace, enabled: Boolean, modifier: Modifier = Modifier) {
    val filter = if (!enabled) darkenedBoard else if (face == PcbRuleFace.LOGIC) logicBoard else null
    Image(instrumentPlate("route-pcb-" + face.plate), null, modifier.size(34.dp, 21.dp),
        contentScale = ContentScale.Fit, colorFilter = filter)
}

@Composable
fun RoutePcbTerminal(
    title: String, socket: PcbSocket?, enabled: Boolean, selected: Boolean, matched: Boolean, zoom: Float,
    modifier: Modifier = Modifier,
) {
    val light = socket?.light ?: PcbSocket.VPN.light
    val overview = zoom < .67f
    val far = zoom < .46f
    BoxWithConstraints(modifier.semantics { contentDescription = title }) {
      Row(Modifier.fillMaxSize()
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
        if (far) {
            LcdText(socket?.mark ?: "ВХОД", light, if (socket == null) 23f else 20f)
        } else if (!overview) {
            Text(title, color = paper, fontSize = 14.sp, lineHeight = 16.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        }
      }
      if (overview && !far) RoutePcbCaption(title, selected, zoom,
          Modifier.align(Alignment.TopCenter).offset(y = maxHeight + 1.dp).width(maxWidth * .97f))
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

fun DrawScope.drawPcbCopper(points: List<Offset>, unit: Float, lit: Boolean) {
    if (points.size < 2) return
    val p = unit.coerceAtLeast(.07f)
    val path = pcbPath(points, 12f * p)
    fun ink(color: Color, width: Float) = drawPath(path, color,
        style = Stroke(width * p, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (lit) {
        ink(Color(0xED352F20), 7.4f)
        ink(Color(0x95F8B86D), 5f)
        ink(Color(0xFCFFD392), 2.6f)
        ink(Color(0xD6FFECB7), .90f)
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
