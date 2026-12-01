package app.lernet.ui.controls

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class NetworkLeverLamp { OFF, PENDING, HEALTHY, ERROR }

/** Dragging previews the mechanism; only acknowledged engine state lights the lamp. */
@Composable
fun NetworkLever(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accessibleName: String,
    stateLabel: String,
    lamp: NetworkLeverLamp,
    lampDescription: String,
    enabled: Boolean = true,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    // Replacing the state holder cancels a preview when the caller changes state or disables input.
    var preview by remember(checked, enabled) { mutableStateOf<Float?>(null) }
    val callback by rememberUpdatedState(onCheckedChange)
    val position by animateFloatAsState(
        preview ?: if (checked) 1f else 0f,
        tween(if (reducedMotion || preview != null) 0 else 260, easing = FastOutSlowInEasing),
        label = "network-lever-position",
    )
    val currentPosition by rememberUpdatedState(position)
    val travelPx = with(LocalDensity.current) { 44.dp.toPx() }
    val lampColor by animateColorAsState(
        when (lamp) {
            NetworkLeverLamp.OFF -> Color(0xFF667597)
            NetworkLeverLamp.PENDING -> LightGuide.warning
            NetworkLeverLamp.HEALTHY -> LightGuide.success
            NetworkLeverLamp.ERROR -> LightGuide.problem
        },
        tween(if (reducedMotion) 0 else 180), label = "network-lever-lamp",
    )
    val depth by animateFloatAsState(
        if (enabled && (pressed || preview != null)) {
            1f
        } else if (enabled && hovered) {
            .35f
        } else {
            0f
        },
        tween(if (reducedMotion) 0 else 100), label = "network-lever-grip",
    )
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.width(120.dp).clip(shape)
            .background(Brush.verticalGradient(listOf(LightGuide.elevated, LightGuide.background)))
            .border(
                1.dp,
                if (focused) {
                    MaterialTheme.colorScheme.primary
                } else if (hovered && enabled) {
                    LightGuide.outline
                } else {
                    LightGuide.outlineMuted
                },
                shape,
            )
            .hoverable(interaction, enabled)
            .onPreviewKeyEvent { key ->
                val target = when (key.key) {
                    Key.DirectionUp -> true
                    Key.DirectionDown -> false
                    else -> return@onPreviewKeyEvent false
                }
                if (!enabled) return@onPreviewKeyEvent false
                if (key.type == KeyEventType.KeyUp && target != checked) callback(target)
                true
            }
            .pointerInput(checked, enabled, travelPx) {
                if (enabled) {
                    detectVerticalDragGestures(
                        onDragStart = { preview = currentPosition },
                        onDragCancel = { preview = null },
                        onDragEnd = {
                            val target = NetworkLeverTravel.target(preview ?: currentPosition, checked)
                            preview = null
                            if (target != checked) callback(target)
                        },
                        onVerticalDrag = { change, delta ->
                            change.consume()
                            preview = NetworkLeverTravel.move(preview ?: currentPosition, delta, travelPx)
                        },
                    )
                }
            }
            .toggleable(
                value = checked, enabled = enabled, role = Role.Switch,
                interactionSource = interaction, indication = null, onValueChange = onCheckedChange,
            )
            .semantics {
                contentDescription = accessibleName
                stateDescription = "$stateLabel. $lampDescription"
            }
            .padding(bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(116.dp, 122.dp)) {
            drawLever(position, depth, lampColor, lamp != NetworkLeverLamp.OFF)
        }
        Text(
            stateLabel,
            color = if (lamp == NetworkLeverLamp.OFF) MaterialTheme.colorScheme.onSurfaceVariant else lampColor,
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        )
    }
}

private fun DrawScope.drawLever(position: Float, depth: Float, lamp: Color, lit: Boolean) {
    val sx = size.width / 116f
    val sy = size.height / 122f
    fun point(x: Float, y: Float) = Offset(x * sx, y * sy)
    fun area(w: Float, h: Float) = Size(w * sx, h * sy)
    fun rect(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float = 3f) =
        drawRoundRect(color, point(x, y), area(w, h), CornerRadius(r * sx))
    val dark = Color(0xFF0A1020)
    val copper = Color(0xFFD79C70)
    val copperLight = Color(0xFFFFD4AC)
    val copperDark = Color(0xFF77533C)
    val panel = point(7f, 6f)
    val panelSize = area(102f, 109f)
    drawRoundRect(dark.copy(alpha = .6f), point(7f, 9f), panelSize, CornerRadius(12f * sx))
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFF38486B), LightGuide.surface)),
        panel, panelSize, CornerRadius(12f * sx),
    )
    drawRoundRect(Color(0xFF596B96), panel, panelSize, CornerRadius(12f * sx), style = Stroke(sx))
    drawLine(Color(0xFF9BAACF).copy(alpha = .33f), point(20f, 7f), point(96f, 7f), sx)
    listOf(16f to 15f, 100f to 15f, 16f to 106f, 100f to 106f).forEach { (x, y) ->
        drawCircle(dark, 3.7f * sx, point(x, y + 1f))
        drawCircle(Color(0xFF687B93), 2.8f * sx, point(x, y))
        drawLine(Color(0xFF223044), point(x - 1.3f, y + 1.3f), point(x + 1.3f, y - 1.3f), sx)
    }
    // The diffuser follows feedback from the engine. Moving the grip only previews its position.
    rect(dark, 42f, 13f, 32f, 12f, 6f)
    drawRoundRect(Color(0xFF7384AF), point(43f, 13f), area(30f, 11f), CornerRadius(5.5f * sx),
        style = Stroke(.7f * sx))
    if (lit) {
        drawRoundRect(
            lamp.copy(alpha = .16f),
            point(43f, 14f), area(30f, 10f), CornerRadius(5f * sx),
        )
    }
    drawRoundRect(
        Brush.verticalGradient(
            listOf(if (lit) Color(0xFFE5F3FF) else lamp.copy(alpha = .58f), lamp, lamp.copy(alpha = .42f)),
            startY = 16f * sy,
            endY = 21f * sy,
        ),
        point(46f, 16f), area(24f, 5f), CornerRadius(2.5f * sx),
    )

    // Vertical guide slots and end stops make the travel direction explicit.
    listOf(19f, 97f).forEach { x ->
        rect(dark, x - 2f, 38f, 4f, 57f, 2f)
        drawLine(Color(0xFF52637B), point(x - 4f, 37f), point(x + 4f, 37f), sx)
        drawLine(Color(0xFF52637B), point(x - 4f, 96f), point(x + 4f, 96f), sx)
    }
    val barY = 89f - 44f * position + depth
    listOf(34f, 58f, 82f).forEach { x ->
        rect(dark, x - 7f, 35f, 14f, 18f)
        rect(copperDark, x - 5f, 35f, 10f, 16f, 2f)
        drawLine(copperLight, point(x - 3f, 36f), point(x - 3f, 48f), 1.5f * sx)
        rect(copperDark, x - 5f, 100f, 10f, 9f, 2f)
        drawLine(dark.copy(alpha = .8f), point(x + 2f, 105f), point(x + 2f, barY + 3f), 8f * sx)
        drawLine(
            Brush.horizontalGradient(listOf(copperDark, copperLight, copper)),
            point(x, 104f), point(x, barY), 6f * sx, StrokeCap.Round,
        )
        drawLine(copperLight.copy(alpha = .6f), point(x - 1.5f, 102f), point(x - 1.5f, barY + 4f), sx)
        drawCircle(copperLight, 3f * sx, point(x, 104f))
        drawCircle(copperDark, 1.2f * sx, point(x, 104f))
    }
    rect(dark.copy(alpha = .65f), 23f, barY + 2f, 74f, 11f, 4f)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFFA8B5D3), Color(0xFF53648B), Color(0xFF283550))),
        point(22f, barY - 2f), area(72f, 9f), CornerRadius(3f * sx),
    )
    drawLine(Color(0xFFC2CDDB), point(26f, barY - 1f), point(90f, barY - 1f), sx)
    // A broad, bevelled grip rather than a small icon: the entire control is draggable.
    rect(dark, 29f, barY - 12f + depth, 58f, 21f, 6f)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFF687BA8), Color(0xFF2E4064), Color(0xFF141E37))),
        point(29f, barY - 14f + depth), area(58f, 21f), CornerRadius(6f * sx),
    )
    drawRoundRect(
        Color(0xFF8496C0), point(29f, barY - 14f + depth), area(58f, 21f), CornerRadius(6f * sx), style = Stroke(sx),
    )
    drawLine(Color(0xFF9AACBE).copy(alpha = .6f), point(35f, barY - 12f + depth), point(81f, barY - 12f + depth), sx)
    listOf(48f, 53f, 58f, 63f, 68f).forEach { x ->
        drawLine(dark.copy(alpha = .7f), point(x, barY - 7f + depth), point(x, barY + 1f + depth), sx)
        drawLine(Color(0xFF677D99).copy(alpha = .6f), point(x + 1f, barY - 7f + depth), point(x + 1f, barY + depth), sx)
    }
}
