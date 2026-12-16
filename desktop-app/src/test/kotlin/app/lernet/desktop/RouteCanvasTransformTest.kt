package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.branchFrame
import app.lernet.ui.controls.constrainPcbCamera
import app.lernet.ui.controls.fitPcbCamera
import app.lernet.ui.controls.openingPcbCamera
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.pcbZoomLabel
import app.lernet.ui.controls.readablePcbCamera
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RouteCanvasTransformTest {
    @Test
    fun zoomKeepsThePointUnderTheCursorAtNonDefaultDensity() {
        val density = 1.5f
        val before = RouteCanvasTransform(.7f, Offset(180f, 90f))
        val point = Offset(320f, 210f)
        val cursor = before.project(point, density)
        val after = before.zoomAt(1.25f, cursor)
        assertPoint(after.project(point, density), cursor)
    }

    @Test
    fun zoomLimitsStillKeepTheCursorAnchor() {
        val before = RouteCanvasTransform(1f, Offset(-80f, 32f))
        val point = Offset(50f, 70f)
        val cursor = before.project(point, 2f)
        val smallest = before.zoomAt(-10f, cursor)
        val largest = before.zoomAt(100f, cursor)
        assertThat(smallest.zoom).isEqualTo(.35f)
        assertThat(largest.zoom).isEqualTo(1.5f)
        assertPoint(smallest.project(point, 2f), cursor)
        assertPoint(largest.project(point, 2f), cursor)
    }

    @Test
    fun savedNegativeCoordinatesFitWithoutChangingTheLayout() {
        val bounds = Rect(-340f, -160f, 560f, 240f)
        val viewport = IntSize(1000, 700)
        val fitted = RouteCanvasTransform.fit(bounds, viewport, 1.25f)
        val topLeft = fitted.project(bounds.topLeft, 1.25f)
        val bottomRight = fitted.project(bounds.bottomRight, 1.25f)
        val margin = 13f * 1.25f
        assertThat(topLeft.x).isAtLeast(margin - .01f)
        assertThat(topLeft.y).isAtLeast(margin - .01f)
        assertThat(bottomRight.x).isAtMost(viewport.width - margin + .01f)
        assertThat(bottomRight.y).isAtMost(viewport.height - 64f * 1.25f - margin + .01f)
        val actual = fitPcbCamera(bounds, null, Size(1000f, 700f), 1.25f, fitHeight = true)
        assertThat(fitted).isEqualTo(RouteCanvasTransform(actual.scale, actual.offset))
    }

    @Test
    fun fullBoardLeavesTheLowestOutletAboveTheControlsAndNeverReadsZeroPercent() {
        for (density in listOf(1f, 1.25f, 2.5f)) {
            for (width in listOf(320f, 800f)) {
                for (height in listOf(198f, 540f, 1080f)) {
                    val view = Size(width * density, height * density)
                    for (b in listOf(Rect(-20f, -300f, 320f, 684f), Rect(10f, 18f, 150000f, 940f))) {
                        val frame = fitPcbCamera(b, null, view, density, fitHeight = true)
                        val margin = 13f * density
                        val top = b.topLeft * (frame.scale * density) + frame.offset
                        val bottom = b.bottomRight * (frame.scale * density) + frame.offset
                        assertThat(top.x).isAtLeast(margin - .02f)
                        assertThat(top.y).isAtLeast(margin - .02f)
                        assertThat(bottom.x).isAtMost(view.width - margin + .02f)
                        assertThat(bottom.y).isAtMost(view.height - 64f * density - margin + .02f)
                        assertThat((top.y + bottom.y) / 2).isWithin(.025f).of((view.height - 64f * density) / 2f)
                        assertThat(constrainPcbCamera(frame, b, view, density, true)).isEqualTo(frame)
                        if (frame.scale < .01f) assertThat(pcbZoomLabel(frame.scale)).isEqualTo("<1%")
                    }
                }
            }
        }
        assertThat(pcbZoomLabel(1.06f)).isEqualTo("106%")
    }

    @Test
    fun openedCardWhoseHeadingFitsButItsDetailsWouldHideUnderTheToolbarIsReframed() {
        val board = Rect(0f, 0f, 1000f, 1300f)
        val view = Size(390f, 356f)
        val lane = Rect(500f, 100f, 844f, 1210f)
        val part = Rect(508f, 312f, 832f, 454f)
        val entry = openingPcbCamera(board, lane, part, view, 1f)
        assertThat(entry.offset.y + part.top * entry.scale).isGreaterThan(0f)
        assertThat(entry.offset.y + part.bottom * entry.scale).isAtMost(view.height - 64f)
    }

    @Test
    fun screenDragUsesTheSameCanvasDistanceAtEveryZoom() {
        val distance = Offset(25f, -18f)
        for (zoom in listOf(.35f, .7f, 1f, 1.5f)) {
            val transform = RouteCanvasTransform(zoom, Offset(12f, 34f))
            assertPoint(transform.canvasDelta(distance * (2f * zoom), 2f), distance)
        }
    }

    @Test
    fun aShortBranchShowsTheSharedInputAndOutputsWhenTheBoardFitsVertically() {
        val layout = twoShortBranches()
        val board = layout.plate.pcbRect()
        val viewport = Size(390f, 620f)
        val lane = layout.branchFrame(layout.lanes.first())
        val fitted = fitPcbCamera(board, lane, viewport, 1f, fitHeight = true)

        assertThat(layout.input.y * fitted.scale + fitted.offset.y).isAtLeast(13f)
        val outputBottom = layout.outputs.last().let { it.y + it.height }
        assertThat(outputBottom * fitted.scale + fitted.offset.y).isAtMost(viewport.height - 13f)
    }

    @Test
    fun readingADeepPlateAndAnOutletKeepsThemClearOfTheInstrumentKeys() {
        for (density in listOf(1f, 1.5f, 2.75f)) {
            val board = Rect(3f, 3f, 29200f, 8750f)
            val viewport = Size(320f * density, 470f * density)
            val lane = Rect(18360f, 90f, 18712f, 8600f)
            val part = Rect(18392f, 8390f, 18688f, 8580f)
            val all = fitPcbCamera(board, null, viewport, density, true)
            assertThat(all.scale).isLessThan(.02f)
            val reading = openingPcbCamera(board, lane, part, viewport, density)
            assertThat(reading.scale).isAtLeast(.9f)
            assertThat(
                (part.center * (density * reading.scale) + reading.offset - Offset(160f, 203f) * density)
                    .getDistance()
            ).isLessThan(.01f)
            val tall = Rect(18390f, 300f, 18698f, 2400f)
            val top = readablePcbCamera(board, tall, viewport, density)
            assertThat(tall.top * top.scale * density + top.offset.y).isWithin(.01f).of(12f * density)
            val last = Rect(29048f, 8672f, 29184f, 8731f)
            val bottom = readablePcbCamera(board, last, viewport, density)
            assertThat(last.bottom * bottom.scale * density + bottom.offset.y).isLessThan(viewport.height - 64f * density)
            val dragged = constrainPcbCamera(bottom, board, viewport, density, clearControls = true)
            assertThat(dragged).isEqualTo(bottom)
        }
    }

    @Test
    fun verticalPanReachesBothBoardEdgesWithTheBranchStillFocusedHorizontally() {
        val layout = twoShortBranches()
        val board = layout.plate.pcbRect()
        val lane = layout.branchFrame(layout.lanes.first())
        val viewport = Size(390f, 270f)
        val fitted = fitPcbCamera(board, lane, viewport, 1f, fitHeight = true)

        assertThat(lane.height * fitted.scale).isLessThan(viewport.height - 26f)
        assertThat(board.height * fitted.scale).isGreaterThan(viewport.height - 26f)
        val top = constrainPcbCamera(fitted.copy(offset = fitted.offset + Offset(0f, 800f)), board, viewport, 1f)
        val bottom = constrainPcbCamera(fitted.copy(offset = fitted.offset - Offset(0f, 800f)), board, viewport, 1f)

        assertThat(top.offset.y + board.top * top.scale).isWithin(.001f).of(13f)
        assertThat(bottom.offset.y + board.bottom * bottom.scale).isWithin(.001f).of(viewport.height - 13f)
        assertThat(top.offset.x).isEqualTo(fitted.offset.x)
        assertThat(bottom.offset.x).isEqualTo(fitted.offset.x)
    }

    @Test
    fun fittingABranchStillAllowsTravelAcrossTheWholeBoardAtAnyZoom() {
        val layout = twoShortBranches()
        val bounds = layout.plate.pcbRect()
        val first = layout.branchFrame(layout.lanes.first())
        val view = Size(390f, 620f)
        val fitted = fitPcbCamera(bounds, first, view, 1f, fitHeight = true)
        for (scale in listOf(.7f, fitted.scale, 1.6f)) {
            val start = constrainPcbCamera(fitted.copy(scale = scale), bounds, view, 1f)
            val panned = start.copy(offset = start.offset - Offset(48f, 0f))
            assertPoint(constrainPcbCamera(panned, bounds, view, 1f).offset, panned.offset)
            val right = constrainPcbCamera(start.copy(offset = Offset(-4000f, 0f)), bounds, view, 1f)
            assertThat(right.offset.x + bounds.right * scale).isWithin(.001f).of(view.width - 13f)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun desktopDragMovesImmediatelyAndKeepsTheSamePositionOnRelease() {
        val layout = twoShortBranches()
        var transform = RouteCanvasTransform()
        val selections = mutableListOf<String>()
        val overview = RouteMapOverview(
            emptyMap(), emptyList(), "", false, layout,
            listOf(PcbBranchKey("media", "Медиа", "1"), PcbBranchKey("office", "Офис", "2")),
            "media", null, null, selections::add
        )
        val scene = ImageComposeScene(390, 430, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors) {
                RouteEditorCanvas(
                    "route-camera", layout.plate.pcbRect(), Modifier.fillMaxSize(),
                    overview = overview, connections = {}
                ) { transform = it }
            }
        }
        var time = 0L
        fun render() {
            time += 25
            scene.render(time * 1_000_000L).close()
        }
        fun pointer(event: PointerEventType, at: Offset, pressed: Boolean) {
            scene.sendPointerEvent(event, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = pressed))
            render()
        }
        try {
            repeat(4) { render() }
            val initial = transform
            val start = Offset(280f, 228f)
            pointer(PointerEventType.Press, start, true)
            repeat(5) { pointer(PointerEventType.Move, start - Offset(22f * (it + 1), 0f), true) }
            val held = transform
            assertThat(initial.pan.x - held.pan.x).isGreaterThan(80f)
            pointer(PointerEventType.Release, start - Offset(110f, 0f), false)
            assertThat(transform).isEqualTo(held)
            assertThat(selections).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun expandingACardAtTheEdgeRevealsItsChildWithoutChangingZoom() {
        val viewport = IntSize(600, 400)
        val camera = RouteCanvasTransform(1.2f, Offset(20f, 10f))
        val child = Rect(570f, 320f, 786f, 382f)
        val revealed = camera.reveal(child, viewport, 1f)
        assertThat(revealed.zoom).isEqualTo(camera.zoom)
        assertPoint(revealed.project(child.bottomRight, 1f), Offset(584f, 336f))
        assertThat(revealed.reveal(child, viewport, 1f)).isEqualTo(revealed)
        assertThat(camera.reveal(Rect(45f, 50f, 261f, 112f), viewport, 1f)).isEqualTo(camera)
    }

    @Test
    fun unmeasuredViewportDoesNotProduceInvalidCoordinates() {
        assertThat(RouteCanvasTransform.fit(Rect(-20f, -30f, 80f, 90f), IntSize.Zero, 1f))
            .isEqualTo(RouteCanvasTransform())
    }

    private fun twoShortBranches() = RouteBoardLayout.arrange(
        listOf(RouteLayoutNode("media", null), RouteLayoutNode("office", null)),
        inputId = null, outputCount = 3, compact = true,
    )

    private fun assertPoint(actual: Offset, expected: Offset) {
        assertThat(actual.x).isWithin(.001f).of(expected.x)
        assertThat(actual.y).isWithin(.001f).of(expected.y)
    }
}
