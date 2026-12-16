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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Dragging previews the mechanism; only acknowledged engine state lights the lamp. */
@Composable
fun NetworkLever(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    reading: LeverReading,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    reducedMotion: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    // Replacing the state holder cancels a preview when the caller changes state or disables input.
    val preview = remember(checked, enabled) { mutableStateOf<Float?>(null) }
    val position by animateFloatAsState(
        preview.value ?: if (checked) 1f else 0f,
        tween(if (reducedMotion || preview.value != null) 0 else 260, easing = FastOutSlowInEasing),
        label = "network-lever-position",
    )
    val depth by animateFloatAsState(
        if (enabled && (pressed || preview.value != null)) {
            1f
        } else if (enabled && hovered) {
            .35f
        } else {
            0f
        },
        tween(if (reducedMotion) 0 else 100), label = "network-lever-grip",
    )
    val shape = RoundedCornerShape(10.dp)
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
            .leverGestures(checked, enabled, preview, position, onCheckedChange)
            .toggleable(
                value = checked, enabled = enabled, role = Role.Switch,
                interactionSource = interaction, indication = null, onValueChange = onCheckedChange,
            )
            .semantics {
                contentDescription = reading.accessibleName
                stateDescription = "${reading.stateLabel}. ${reading.lampDescription}"
            }
            .padding(bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LeverFace(checked, reading, position, depth, reducedMotion)
    }
}

@Composable
private fun Modifier.leverGestures(
    checked: Boolean,
    enabled: Boolean,
    preview: MutableState<Float?>,
    position: Float,
    onCheckedChange: (Boolean) -> Unit,
): Modifier {
    val callback by rememberUpdatedState(onCheckedChange)
    val currentPosition by rememberUpdatedState(position)
    val travelPx = with(LocalDensity.current) { 68.dp.toPx() }
    return this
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
                    onDragStart = { preview.value = currentPosition },
                    onDragCancel = { preview.value = null },
                    onDragEnd = {
                        val target = NetworkLeverTravel.target(preview.value ?: currentPosition, checked)
                        preview.value = null
                        if (target != checked) callback(target)
                    },
                    onVerticalDrag = { change, delta ->
                        change.consume()
                        preview.value = NetworkLeverTravel.move(preview.value ?: currentPosition, -delta, travelPx)
                    },
                )
            }
        }
}

@Composable
private fun LeverFace(checked: Boolean, reading: LeverReading, position: Float, depth: Float, reducedMotion: Boolean) {
    val lamp = reading.lamp
    val lampColor by animateColorAsState(
        when (lamp) {
            NetworkLeverLamp.OFF -> LightGuide.bevel
            NetworkLeverLamp.PENDING -> LightGuide.warning
            NetworkLeverLamp.HEALTHY -> LightGuide.success
            NetworkLeverLamp.ERROR -> LightGuide.problem
        },
        tween(if (reducedMotion) 0 else 180), label = "network-lever-lamp",
    )
    val bed = instrumentPlate("breaker-well")
    val handle = instrumentPlate("breaker-handle")
    Canvas(Modifier.size(103.dp, 140.dp)) {
        drawImage(bed, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
        val handleWidth = size.width * (.54f - .013f * depth)
        val handleHeight = size.height * .24f
        val top = size.height * (.68f - .53f * position.coerceIn(0f, 1f))
        drawImage(
            handle, dstOffset = IntOffset((center.x - handleWidth / 2f).roundToInt(), top.roundToInt()),
            dstSize = IntSize(handleWidth.roundToInt(), handleHeight.roundToInt())
        )
        val lampX = size.width * .8115f
        for ((on, y) in listOf(true to .236f, false to .578f)) {
            val point = Offset(lampX, size.height * y)
            val radius = size.width * .020f
            val lit = on == checked && lamp != NetworkLeverLamp.OFF
            drawCircle(LightGuide.well, radius * 1.50f, point)
            drawCircle(if (lit) lampColor.copy(alpha = .31f) else LightGuide.outlineMuted, radius * 1.27f, point)
            drawCircle(if (lit) lampColor else LightGuide.bevel, radius * .75f, point)
        }
    }
    Text(
        reading.stateLabel,
        color = if (lamp == NetworkLeverLamp.OFF) MaterialTheme.colorScheme.onSurfaceVariant else lampColor,
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
    )
}
