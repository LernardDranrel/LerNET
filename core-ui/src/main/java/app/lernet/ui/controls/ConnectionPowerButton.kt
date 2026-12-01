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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp

/**
 * The guide stays attached to the socket while the face of the power button travels into it.
 * The caller supplies the measured connection state and owns any action the press requests.
 */
@Composable
fun ConnectionPowerButton(
    action: String,
    status: String,
    signal: Color,
    lit: Boolean,
    pending: Boolean,
    enabled: Boolean,
    diameter: Dp,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val depth by animateFloatAsState(
        when {
            !enabled -> 0f
            pressed -> 1f
            hovered -> .27f
            else -> 0f
        },
        tween(if (reducedMotion) 0 else if (pressed) 75 else 155, easing = FastOutSlowInEasing),
        label = "power-face-travel",
    )
    val color by animateColorAsState(signal, tween(if (reducedMotion) 0 else 210), label = "power-signal")
    val illumination by animateFloatAsState(
        if (lit) 1f else 0f,
        tween(if (reducedMotion) 0 else 210),
        label = "power-guide",
    )
    val sweep = remember { Animatable(-127f) }
    LaunchedEffect(pending, status, reducedMotion) {
        sweep.snapTo(-127f)
        if (pending && !reducedMotion) sweep.animateTo(201f, tween(700, easing = FastOutSlowInEasing))
    }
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
                contentDescription = action
                stateDescription = status
            },
    ) {
        drawLightGuidePower(color, illumination, depth, pending, sweep.value)
        if (focused && enabled) {
            drawCircle(focusColor, radius = size.minDimension * .462f, style = Stroke(size.minDimension * .012f))
        }
    }
}

private val SocketRecess = Color(0xFF080C18)
private val SocketTop = Color(0xFF63739E)
private val SocketMid = Color(0xFF293752)
private val GuideCover = Color(0xFFCFDAFA)
private val FaceShadow = Color(0xFF0C1123)

private fun DrawScope.drawLightGuidePower(signal: Color, lit: Float, depth: Float, pending: Boolean, sweep: Float) {
    val unit = size.minDimension / 180f
    val socket = center + Offset(0f, -2f * unit)
    val rim = 73f * unit
    val guide = 66f * unit
    val face = (61f - 1.8f * depth) * unit
    val faceCenter = socket + Offset(0f, (0.25f + 3.8f * depth) * unit)
    val guideTop = socket.y - rim
    fun ring(radius: Float, color: Color, width: Float = 1f) =
        drawCircle(color, radius, socket, style = Stroke(width * unit))
    fun path(radius: Float, start: Float, length: Float, color: Color, width: Float) =
        drawArc(color, start, length, false, socket - Offset(radius, radius), Size(2 * radius, 2 * radius),
            style = Stroke(width * unit, cap = StrokeCap.Round))

    // The light pipe is in the stationary rim. The face and its shadow can move independently.
    drawCircle(
        Brush.radialGradient(listOf(signal.copy(alpha = .17f * lit), signal.copy(alpha = 0f)), socket, 89f * unit),
        89f * unit,
        socket,
    )
    drawCircle(SocketRecess.copy(alpha = .73f), rim + 2.4f * unit, socket + Offset(0f, 4f * unit))
    drawCircle(
        Brush.verticalGradient(
            0f to SocketTop, .16f to SocketMid, .56f to SocketRecess, .88f to SocketMid, 1f to SocketRecess,
            startY = guideTop, endY = socket.y + rim,
        ),
        rim,
        socket,
    )
    ring(rim - 1.3f * unit, SocketTop.copy(alpha = .65f), .85f)
    ring(guide, SocketRecess, 8f)
    ring(guide, signal.copy(alpha = .10f + .18f * lit), 7f)
    ring(guide, signal.copy(alpha = .44f + .48f * lit), 3.2f)
    path(guide + .55f * unit, 215f, 114f, GuideCover.copy(alpha = .32f + .41f * lit), 1f)
    if (pending) path(rim + 4f * unit, sweep, 45f, signal.copy(alpha = .91f), 1.8f)

    drawCircle(SocketRecess, face + .9f * unit, faceCenter + Offset(0f, (2.1f - 1.5f * depth) * unit))
    val faceHighlight = faceCenter - Offset(13f * unit, 25f * unit)
    drawCircle(
        Brush.radialGradient(
            0f to Color(0xFF485888), .37f to Color(0xFF273657), .75f to LightGuide.surface, 1f to SocketRecess,
            center = faceHighlight, radius = 86f * unit,
        ),
        face,
        faceCenter,
    )
    drawCircle(GuideCover.copy(alpha = .36f - .16f * depth), face, faceCenter, style = Stroke(.85f * unit))
    drawCircle(
        Brush.radialGradient(listOf(signal.copy(alpha = .25f * lit), signal.copy(alpha = 0f)), faceCenter, 40f * unit),
        40f * unit,
        faceCenter,
    )
    val markCenter = faceCenter + Offset(0f, 6f * unit)
    val markRadius = 19f * unit
    val markerBounds = Size(2 * markRadius, 2 * markRadius)
    val markerStroke = 3.65f * unit
    fun symbol(color: Color, offset: Offset, width: Float) {
        drawArc(color, -42f, 264f, false, markCenter + offset - Offset(markRadius, markRadius), markerBounds,
            style = Stroke(width, cap = StrokeCap.Round))
        drawLine(color, faceCenter + offset - Offset(0f, 21f * unit), markCenter + offset,
            strokeWidth = width, cap = StrokeCap.Round)
    }
    symbol(FaceShadow.copy(alpha = .87f), Offset(0f, 1f * unit), markerStroke + 1.3f * unit)
    symbol(signal, Offset.Zero, markerStroke)
}
