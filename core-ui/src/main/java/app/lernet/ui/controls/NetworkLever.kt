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
            NetworkLeverLamp.OFF -> LightGuide.bevel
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
    val phases = listOf(instrumentPlate("lever"), instrumentPlate("lever-6"),
        instrumentPlate("lever-12"), instrumentPlate("lever-18"))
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
                    Key.DirectionUp -> false
                    Key.DirectionDown -> true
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
            val travel = position.coerceIn(0f, 1f) * phases.lastIndex
            val lower = travel.toInt()
            val height = (size.height * .93f).toInt()
            val width = height * phases.first().width / phases.first().height
            val dest = androidx.compose.ui.unit.IntSize(width, height)
            val origin = androidx.compose.ui.unit.IntOffset((size.width.toInt() - width) / 2,
                (size.height * .06f + depth * size.height * .006f).toInt())
            drawImage(phases[lower], dstOffset = origin, dstSize = dest)
            if (lower < phases.lastIndex && travel > lower) {
                drawImage(phases[lower + 1], dstOffset = origin, dstSize = dest, alpha = travel - lower)
            }
            val lit = lamp != NetworkLeverLamp.OFF
            val x = center.x
            val y = size.height * (18.5f / 122f)
            drawRoundRect(LightGuide.well, Offset(x - size.width * .105f, y - size.height * .025f),
                Size(size.width * .21f, size.height * .05f), CornerRadius(size.height * .022f))
            drawRoundRect(if (lit) lampColor else LightGuide.bevel, Offset(x - size.width * .077f, y - size.height * .012f),
                Size(size.width * .154f, size.height * .024f), CornerRadius(size.height * .012f))
        }
        Text(
            stateLabel,
            color = if (lamp == NetworkLeverLamp.OFF) MaterialTheme.colorScheme.onSurfaceVariant else lampColor,
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        )
    }
}
