package app.lernet.ui.routes

import androidx.compose.ui.geometry.Offset
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.pcbRuleReadout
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

    @Test
    fun legacyAbsoluteCoordinatesAndMountedPinsResolveOnceForBothEditors() {
        val legacy = RouteBoardLayout.legacyPlacement(order, null, 2, compact = true)
        val anchor = legacy.rules.getValue("child")
        val socket = legacy.outputs.first()
        for (keyOf in listOf(CanvasIds::rule, PolicyCanvasKeys::node)) {
            val plan = plan(keyOf)
            val key = keyOf("child")
            val start = plan.place(emptyMap()) { _, _ -> 100f }
            val pins = mapOf(key to CanvasPoint(anchor.x + 4f, anchor.y + 2f), "out" to CanvasPoint(socket.x - 3f, socket.y + 1f))
            val restored = plan.place(pins) { _, _ -> 100f }
            val child = start.cards.getValue(key)
            assertEquals(child.translate(Offset(4f, 2f)), restored.cards[key])
            assertEquals(start.cards.getValue("out").translate(Offset(-3f, 1f)), restored.cards["out"])
            assertEquals(start.cards[keyOf("first")], restored.cards[keyOf("first")])
            val moved = mutableListOf<CanvasPoint>()
            restored.placement(key) { moved.add(it) }.getValue(PcbDirection.LEFT).invoke()
            val next = pcbPositionStep(Offset.Zero, Offset(4f, 2f), PcbDirection.LEFT)
            assertEquals(BoardShift(next.x, next.y), moved.single().shift)
            val reopened = plan.place(mapOf(key to moved.single())) { _, _ -> 100f }
            assertEquals(child.translate(next), reopened.cards[key])
        }
    }

    @Test
    fun invalidSavedCoordinatesDoNotPoisonCardBoundsOrTheNextMovement() {
        val plan = plan(CanvasIds::rule)
        val key = CanvasIds.rule("child")
        val clean = plan.place(emptyMap()) { _, _ -> 100f }
        val invalid = CanvasPoint(Float.NaN, 8f)
        val board = plan.place(mapOf(key to invalid, "out" to invalid)) { _, _ -> 100f }
        assertEquals(clean.cards, board.cards)
        val moved = mutableListOf<CanvasPoint>()
        board.placement(key) { moved.add(it) }.getValue(PcbDirection.RIGHT).invoke()
        assertTrue(moved.single().isValid())
        assertTrue(board.placement("missing") { error("Unknown part") }.isEmpty())
    }

    private fun plan(key: (String) -> String): PcbBoardPlan {
        val panels = order.associate { node ->
            node.id to PcbRulePanel(node.id, pcbRuleReadout(RuleConditions(), false, emptyList()))
        }
        return PcbBoardPlan("root", order, panels, listOf("out", "spare"), emptySet(), key)
    }
}
