package app.lernet.ui.routes

import androidx.compose.ui.geometry.Offset
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcbPlacementTest {
    private val order = listOf(RouteLayoutNode("first", null), RouteLayoutNode("child", "first"), RouteLayoutNode("second", null))

    @Test
    fun `arrows move only the selected board part inside its lane`() {
        val start = arrangeAndroidPcb(order, 2, emptyMap()) { _, _ -> 100f }
        val legacy = RouteBoardLayout.legacyPlacement(order, null, 2, compact = true).rules.getValue("first")
        val origin = Offset(legacy.x, legacy.y)
        val right = pcbPositionStep(origin, origin, PcbDirection.RIGHT)
        val down = pcbPositionStep(origin, right, PcbDirection.DOWN)
        val delta = down - origin
        val moved = arrangeAndroidPcb(order, 2, mapOf("first" to BoardShift(delta.x, delta.y))) { _, _ -> 100f }
        val first = start.rules.getValue("first")

        assertTrue(delta.x > 0 && delta.y > 0)
        assertEquals(first.copy(x = first.x + delta.x, y = first.y + delta.y), moved.rules.getValue("first"))
        assertEquals(start.rules - "first", moved.rules - "first")
        assertEquals(start.lanes, moved.lanes)
        assertEquals(start.outputs, moved.outputs)
        assertEquals(origin, pcbPositionStep(origin, pcbPositionStep(origin, down, PcbDirection.LEFT), PcbDirection.UP))
    }

    @Test
    fun `arrows stop at the edge and older wide positions can only move inward`() {
        val origin = Offset(80f, 60f)
        val atRight = (1..3).fold(origin) { point, _ -> pcbPositionStep(origin, point, PcbDirection.RIGHT) }
        assertEquals(origin.x + RouteBoardLayout.MOUNT_TRAVEL_X, atRight.x, 0f)
        assertEquals(atRight, pcbPositionStep(origin, atRight, PcbDirection.RIGHT))
        val old = origin + Offset(70f, 50f)
        assertEquals(old, pcbPositionStep(origin, old, PcbDirection.RIGHT))
        assertEquals(old, pcbPositionStep(origin, old, PcbDirection.DOWN))
        assertTrue(pcbPositionStep(origin, old, PcbDirection.LEFT).x < old.x)
        assertTrue(pcbPositionStep(origin, old, PcbDirection.UP).y < old.y)
    }

    @Test
    fun `large stored offsets still expand the original layout`() {
        val mounts = mapOf("first" to BoardShift(150f, 60f))
        val expected = RouteBoardLayout.arrange(order, null, 2, compact = true, mounted = mounts) { _, _ -> 100f }
        assertEquals(expected, arrangeAndroidPcb(order, 2, mounts) { _, _ -> 100f })
    }
}
