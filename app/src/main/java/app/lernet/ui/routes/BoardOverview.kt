package app.lernet.ui.routes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.pcbOverviewControl
import app.lernet.ui.controls.pcbOverviewScale
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasState

/** The miniature and the main camera read the same bounds, including manually moved blocks. */
@Composable
internal fun BoardOverview(
    state: InfiniteCanvasState,
    cards: List<Rect>,
    viewport: IntSize,
    navigation: AndroidPcbNavigation,
    modifier: Modifier = Modifier
) {
    if (cards.isEmpty()) return
    val bounds =
        remember(cards) { Rect(cards.minOf { it.left }, cards.minOf { it.top }, cards.maxOf { it.right }, cards.maxOf { it.bottom }) }
    val camera = state.viewport
    val label = stringResource(R.string.branch_map_overview)
    val fit = stringResource(R.string.branch_map_fit)
    val shape = RoundedCornerShape(4.dp)
    fun projection(size: Size) = BranchMapCamera(
        minOf(
            size.width / bounds.width.coerceAtLeast(1f),
            size.height / bounds.height.coerceAtLeast(1f)
        ) * .87f,
        bounds.center
    )
    val density = LocalDensity.current.density
    val center = Offset(viewport.width / 2f, viewport.height / 2f)
    fun aim(target: Offset) {
        camera.scale = pcbOverviewScale(camera.scale, viewport.width / density)
        camera.offset = center - target * camera.scale
        navigation.constrain()
    }
    Canvas(
        modifier.size(51.dp, 44.dp).clip(shape).background(Color(0xFF172E24))
            .border(1.dp, Color(0xFF658273), shape)
            .pcbOverviewControl(label, fit, { navigation.show(null) }, step = { delta ->
                aim((center - camera.offset + delta * (48f * density)) / camera.scale)
            }) { point, screen ->
                aim(projection(screen).world(point, screen))
            }
    ) {
        val mini = projection(size)
        for (card in cards) {
            drawRect(
                LightGuide.muted, mini.screen(card.topLeft, size),
                Size(maxOf(1f, card.width * mini.scale), maxOf(1f, card.height * mini.scale))
            )
        }
        val top = mini.screen(-camera.offset / camera.scale, size)
        drawRect(
            LightGuide.accent, top, Size(viewport.width * mini.scale / camera.scale, viewport.height * mini.scale / camera.scale),
            style = Stroke(1.dp.toPx())
        )
    }
}
