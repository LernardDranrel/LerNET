package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val idleSteel = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            .31f, 0f, 0f, 0f, 5f,
            0f, .34f, 0f, 0f, 8f,
            0f, 0f, .36f, 0f, 10f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)
private val warmBrass = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1.07f, 0f, 0f, 0f, 2f,
            0f, .99f, 0f, 0f, 0f,
            0f, 0f, .89f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)

/** The outer rail stays put. Each label travels on the face photographed at the matching depth. */
@Composable
fun <T> InstrumentTabs(
    items: List<T>,
    selected: T,
    title: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    tag: (T) -> String = { title(it) },
    enabled: (T) -> Boolean = { true },
    minKeyHeight: Dp = 48.dp,
    reducedMotion: Boolean = LocalInstrumentMotionReduced.current,
    reactivateSelected: Boolean = false,
    accessibilityTitle: (T) -> String = title,
    minKeyWidth: Dp = 54.dp,
    glyph: (T) -> KeyGlyph? = { null },
    scrollWhenNarrow: Boolean = true,
    wrapWhenNarrow: Boolean = false,
) {
    if (items.isEmpty()) return
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val labels = items.map(title)
    val natural = remember(labels, style, density, measure, minKeyWidth) {
        with(density) {
            maxOf(minKeyWidth, labels.maxOf { measure.measure(it, style).size.width }.toDp() + 22.dp)
        }
    }
    val wordWidths = remember(labels, style, density, measure) {
        labels.map { label -> label.split(' ').maxOf { measure.measure(it, style).size.width } }
    }
    val edge = RoundedCornerShape(5.dp)
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val gap = 1.dp
        // With a small, fixed list it is useful to see every option without a sideways gesture.
        val columns = if (!wrapWhenNarrow) {
            items.size
        } else {
            // Prefer a second row to squeezing or splitting a legend in a short, fixed set.
            val minimum = maxOf(48.dp, natural)
            val across = ((maxWidth - 8.dp + gap) / (minimum + gap)).toInt().coerceIn(1, items.size)
            val rows = (items.size + across - 1) / across
            (items.size + rows - 1) / rows
        }
        val room = ((maxWidth - 8.dp - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
        val legendWidth = 19.dp
        val showGlyphs = items.any { glyph(it) != null } && room >= natural + legendWidth
        val regular = if (columns < items.size) room else minOf(natural + (if (showGlyphs) legendWidth else 0.dp), room)
        val legendSpace = if (showGlyphs) legendWidth else 0.dp
        // Compose rounds the key and each padding edge separately. Keep one extra dp of ink clearance on both sides.
        val faceWidth = with(density) {
            ((regular - legendSpace).roundToPx() - 2 * 6.dp.roundToPx() - 2 * 1.dp.roundToPx()).coerceAtLeast(1)
        }
        val legends = remember(wordWidths, faceWidth, style) {
            wordWidths.map { longestWord ->
                val scale = ((faceWidth - 2f) / longestWord.coerceAtLeast(1)).coerceIn(.80f, 1f)
                style.copy(textGeometricTransform = TextGeometricTransform(scaleX = scale))
            }
        }
        val fit = remember(labels, legends, faceWidth, measure) {
            labels.indices.all { i ->
                wordWidths[i] * .80f + 2 <= faceWidth &&
                    (
                        ' ' !in labels[i] ||
                            !measure.measure(
                                labels[i], legends[i],
                                maxLines = 2, constraints = Constraints(maxWidth = faceWidth)
                            ).hasVisualOverflow
                        )
            }
        }
        val keyWidth = if (!scrollWhenNarrow || room >= 44.dp && fit) regular else natural
        val scrolls = keyWidth > room
        val labelHeight = with(density) {
            labels.indices.maxOf { i ->
                measure.measure(
                    labels[i], if (scrolls || ' ' !in labels[i]) style else legends[i], softWrap = ' ' in labels[i],
                    constraints = Constraints(maxWidth = (keyWidth - legendSpace - 12.dp).roundToPx().coerceAtLeast(1))
                ).size.height
            }.toDp()
        }
        val keyHeight = maxOf(minKeyHeight, labelHeight * 1.65f + 6.dp)
        val scroll = rememberScrollState()
        val focus = remember(items) { items.map { FocusRequester() } }
        val rail = Modifier.widthIn(max = maxWidth)
            .background(Brush.verticalGradient(listOf(Color(0xff425251), Color(0xff131f22), Color(0xff263436))), edge)
            .border(1.dp, LightGuide.rim, edge).padding(horizontal = 4.dp, vertical = 2.dp)
            .then(if (scrolls) Modifier.horizontalScroll(scroll) else Modifier).selectableGroup()
        val face: @Composable (Int) -> Unit = { index ->
            val item = items[index]
            key(item) {
                val reveal = remember { BringIntoViewRequester() }
                val active = item == selected
                LaunchedEffect(active, scrolls) { if (active && scrolls) reveal.bringIntoView() }
                val arrows = Modifier.focusRequester(focus[index]).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val available = items.indices.filter { enabled(items[it]) }
                    if (available.isEmpty()) return@onPreviewKeyEvent false
                    val current = available.indexOf(index)
                    val next = when (event.key) {
                        Key.DirectionLeft -> available[(current - 1 + available.size) % available.size]
                        Key.DirectionRight -> available[(current + 1) % available.size]
                        Key.DirectionUp -> (index - columns).takeIf { it in available } ?: return@onPreviewKeyEvent false
                        Key.DirectionDown -> (index + columns).takeIf { it in available } ?: return@onPreviewKeyEvent false
                        Key.MoveHome -> available.first()
                        Key.MoveEnd -> available.last()
                        else -> return@onPreviewKeyEvent false
                    }
                    focus[next].requestFocus()
                    if (items[next] != selected) onSelect(items[next])
                    true
                }
                val accessible = accessibilityTitle(item)
                val legend = if (accessible == labels[index]) Modifier else Modifier.semantics { contentDescription = accessible }
                RadioKey(
                    labels[index],
                    active, enabled(item), reducedMotion, if (scrolls || ' ' !in labels[index]) style else legends[index],
                    arrows.width(keyWidth).height(keyHeight).bringIntoViewRequester(reveal).then(legend).testTag(tag(item)), keyHeight,
                    glyph(item).takeIf { showGlyphs && !scrolls }
                ) {
                    if (!active || reactivateSelected) onSelect(item)
                }
            }
        }
        if (columns == items.size) {
            Row(rail, horizontalArrangement = Arrangement.spacedBy(gap)) {
                items.indices.forEach { face(it) }
            }
        } else {
            Column(rail, verticalArrangement = Arrangement.spacedBy(gap)) {
                items.indices.chunked(columns).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) { group.forEach { face(it) } }
                }
            }
        }
    }
}

/** Fixed lower rail for the primary pages in either workspace. */
@Composable
fun <T> WorkspaceSectionKeys(
    items: List<T>,
    selected: T,
    title: (T) -> String,
    onSelect: (T) -> Unit,
    glyph: (T) -> KeyGlyph,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    tag: (T) -> String = title,
    reactivateSelected: Boolean = false
) {
    BoxWithConstraints(modifier.fillMaxWidth().instrumentRail().testTag("workspace_footer")) {
        val fullSize = !compact && maxWidth >= 740.dp
        InstrumentTabs(
            items, selected, title, onSelect,
            Modifier.padding(vertical = if (fullSize) 9.dp else 3.dp), tag = tag,
            minKeyHeight = if (fullSize) 54.dp else 48.dp, minKeyWidth = if (fullSize) 115.dp else 89.dp,
            reactivateSelected = reactivateSelected, glyph = glyph, scrollWhenNarrow = false
        )
    }
}

@Composable
internal fun RadioKey(
    label: String,
    latched: Boolean,
    enabled: Boolean,
    reducedMotion: Boolean,
    style: TextStyle,
    modifier: Modifier,
    height: Dp,
    glyph: KeyGlyph?,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressing by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val keyFocus = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val depth by animateFloatAsState(
        if (latched || pressing) 1f else 0f,
        tween(
            if (reducedMotion) {
                0
            } else if (latched || pressing) {
                100
            } else {
                145
            }
        ),
        label = "radio-key-travel"
    )
    val strip = instrumentPlate("radio-keys")
    val ink = when {
        !enabled -> LightGuide.muted
        depth >= .58f -> Color(0xff292722)
        else -> LightGuide.ink
    }
    Box(
        modifier.selectable(latched, source, indication = null, enabled = enabled, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.matchParentSize().padding(1.dp)) {
            val frameHeight = strip.height / 7
            val frame = (depth * 6).roundToInt()
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (h < 1 || w < 3) return@Canvas
            // Only the middle stretches: the machined sides retain their radius at every window width.
            val edge = 20
            val side = (edge * h.toFloat() / frameHeight).roundToInt().coerceIn(1, w / 2)
            fun slice(src: Int, sw: Int, dst: Int, dw: Int) {
                if (dw <= 0) return
                val origin = IntOffset(src, frame * frameHeight)
                val portion = IntSize(sw, frameHeight)
                val offset = IntOffset(dst, 0)
                val face = IntSize(dw, h)
                drawImage(strip, origin, portion, offset, face, colorFilter = idleSteel, filterQuality = FilterQuality.Medium)
                if (depth > 0f) {
                    drawImage(
                        strip, origin, portion, offset, face, alpha = depth,
                        colorFilter = warmBrass, filterQuality = FilterQuality.Medium
                    )
                }
            }
            slice(0, edge, 0, side)
            slice(edge, strip.width - edge * 2, side, w - side * 2)
            slice(strip.width - edge, edge, w - side, side)
        }
        if (keyFocus) {
            Canvas(Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp).size(28.dp, 2.dp)) {
                drawRoundRect(LightGuide.accent, cornerRadius = CornerRadius(size.height / 2))
            }
        }
        val wrap = ' ' in label
        Layout(modifier = Modifier.matchParentSize().padding(horizontal = 6.dp), content = {
            Text(label, color = ink, style = style, softWrap = wrap, maxLines = if (wrap) 2 else 1, textAlign = TextAlign.Center)
            if (glyph != null) KeyIcon(glyph, Modifier.size(14.dp), tint = ink)
        }) { children, face ->
            // Measure the actual platform glyphs before centring the engraving. A single word stays intact.
            val type = children.first()
            val icon = children.getOrNull(1)?.measure(Constraints(maxWidth = face.maxWidth, maxHeight = face.maxHeight))
            val iconSpace = if (icon != null) icon.width + 5.dp.roundToPx() else 0
            val available = (face.maxWidth - iconSpace).coerceAtLeast(1)
            val printWidth = if (wrap) available else type.maxIntrinsicWidth(Constraints.Infinity).coerceAtLeast(1)
            val printed = type.measure(Constraints.fixedWidth(printWidth))
            val inkWidth = (available - 2.dp.roundToPx()).coerceAtLeast(1)
            val occupied = minOf(printed.width, inkWidth)
            val start = (face.maxWidth - occupied - iconSpace) / 2
            val drop = height.toPx() * (-.155f + .115f * depth)
            layout(face.maxWidth, face.maxHeight) {
                icon?.placeWithLayer(start, (face.maxHeight - icon.height) / 2) { translationY = drop }
                printed.placeWithLayer(start + iconSpace + (occupied - printed.width) / 2, (face.maxHeight - printed.height) / 2) {
                    scaleX = minOf(1f, inkWidth.toFloat() / printed.width.coerceAtLeast(1))
                    translationY = drop
                }
            }
        }
        Canvas(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).size(width = 10.dp, height = 3.dp)) {
            drawRoundRect(Color(0xff101b1c), cornerRadius = CornerRadius(size.height / 2))
            drawRoundRect(
                if (latched) Color(0xffffcc83) else Color(0xff516057),
                Offset(1.dp.toPx(), .7.dp.toPx()),
                Size(
                    (size.width - 2.dp.toPx()).coerceAtLeast(0f),
                    (size.height - 1.dp.toPx()).coerceAtLeast(0f)
                ),
                CornerRadius(size.height / 2)
            )
        }
    }
}

enum class RoutePresentation(val title: String, val tag: String) {
    LIST("Список", "branch-list-open"),
    MAP("Схема", "branch-map-open");

    companion object {
        /** The old independent layout screen resumes on the editable board. */
        val default = MAP
        fun restore(saved: String?) = if (saved == LIST.name) LIST else default
    }
}
