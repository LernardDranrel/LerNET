package app.lernet.ui.controls

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * The guide stays attached to the socket while the face of the power button travels into it.
 * The caller supplies the measured connection state and owns any action the press requests.
 */
@Composable
fun ConnectionPowerButton(
    reading: PowerReading,
    enabled: Boolean,
    diameter: Dp,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pending = reading.pending
    val status = reading.status
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val depth = interaction.powerDepth(enabled, reducedMotion)
    val color by animateColorAsState(reading.signal, tween(if (reducedMotion) 0 else 210), label = "power-signal")
    val illumination by animateFloatAsState(
        if (reading.lit) 1f else 0f,
        tween(if (reducedMotion) 0 else 210),
        label = "power-guide",
    )
    val sweep = remember { Animatable(-127f) }
    LaunchedEffect(pending, status, reducedMotion) {
        sweep.snapTo(-127f)
        if (pending && !reducedMotion) sweep.animateTo(201f, tween(700, easing = FastOutSlowInEasing))
    }
    val ring = instrumentPlate("switch-ring")
    val cap = instrumentPlate("switch-cap")
    val focusColor = MaterialTheme.colorScheme.primary
    Canvas(
        modifier.size(diameter).clip(CircleShape)
            .hoverable(interaction, enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = reading.action
                stateDescription = status
            },
    ) {
        drawPowerCap(ring, cap, depth)
        val radius = size.minDimension * .357f
        val line = size.minDimension * .016f
        drawCircle(color.copy(alpha = .14f * illumination), radius = radius, style = Stroke(line * 2.6f))
        drawCircle(color, radius = radius, style = Stroke(line * (.48f + .52f * illumination)))
        if (pending) {
            val diameter = size.minDimension * .89f
            val offset = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            drawArc(
                color, sweep.value, 45f, false, offset, Size(diameter, diameter),
                style = Stroke(line * .55f, cap = StrokeCap.Round)
            )
        }
        if (focused && enabled) {
            drawCircle(focusColor, radius = size.minDimension * .462f, style = Stroke(size.minDimension * .012f))
        }
    }
}

@Composable
private fun MutableInteractionSource.powerDepth(enabled: Boolean, reducedMotion: Boolean): Float {
    val pressed by collectIsPressedAsState()
    val hovered by collectIsHoveredAsState()
    val depth by animateFloatAsState(
        when {
            !enabled -> 0f
            pressed -> 1f
            hovered -> .27f
            else -> 0f
        },
        tween(
            if (reducedMotion) {
                0
            } else if (pressed) {
                75
            } else {
                155
            },
            easing = FastOutSlowInEasing
        ),
        label = "power-face-travel",
    )
    return depth
}

private fun DrawScope.drawPowerCap(ring: ImageBitmap, cap: ImageBitmap, depth: Float) {
    val pixels = IntSize(size.width.roundToInt(), size.height.roundToInt())
    drawImage(ring, dstSize = pixels)
    val inset = (size.minDimension * .016f * depth).roundToInt()
    val capSize = IntSize((pixels.width - 2 * inset).coerceAtLeast(1), (pixels.height - 2 * inset).coerceAtLeast(1))
    drawImage(cap, dstOffset = IntOffset(inset, inset + depth.roundToInt()), dstSize = capSize)
}
