package app.lernet.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.ui.controls.branchFrame
import app.lernet.ui.controls.canStepPcbLane
import app.lernet.ui.controls.constrainPcbCamera
import app.lernet.ui.controls.fitPcbCamera
import app.lernet.ui.controls.pcbRect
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
        assertThat(topLeft.x).isAtLeast(29.99f)
        assertThat(topLeft.y).isAtLeast(29.99f)
        assertThat(bottomRight.x).isAtMost(970.01f)
        assertThat(bottomRight.y).isAtMost(670.01f)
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
    fun verticalPanReachesBothBoardEdgesWithTheBranchStillFocusedHorizontally() {
        val layout = twoShortBranches()
        val board = layout.plate.pcbRect()
        val lane = layout.branchFrame(layout.lanes.first())
        val viewport = Size(390f, 270f)
        val fitted = fitPcbCamera(board, lane, viewport, 1f, fitHeight = true)

        assertThat(lane.height * fitted.scale).isLessThan(viewport.height - 26f)
        assertThat(board.height * fitted.scale).isGreaterThan(viewport.height - 26f)
        val top = constrainPcbCamera(fitted.copy(offset = fitted.offset + Offset(0f, 800f)), board, lane, viewport, 1f)
        val bottom = constrainPcbCamera(fitted.copy(offset = fitted.offset - Offset(0f, 800f)), board, lane, viewport, 1f)

        assertThat(top.offset.y + board.top * top.scale).isWithin(.001f).of(13f)
        assertThat(bottom.offset.y + board.bottom * bottom.scale).isWithin(.001f).of(viewport.height - 13f)
        assertThat(top.offset.x).isEqualTo(fitted.offset.x)
        assertThat(bottom.offset.x).isEqualTo(fitted.offset.x)
        assertThat(canStepPcbLane(lane, bottom, viewport, 1f)).isTrue()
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
