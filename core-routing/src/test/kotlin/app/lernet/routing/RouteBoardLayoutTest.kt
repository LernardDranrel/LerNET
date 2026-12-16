package app.lernet.routing

import app.lernet.routing.policy.PolicyCanvasPoint
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RouteBoardLayoutTest {
    @Test fun legacyPlacementKeepsAnOverdeepDraftAndADetachedLoopVisibleForRepair() {
        val chain = List(10_000) { i -> RouteLayoutNode("n$i", if (i == 0) null else "n${i - 1}") }
        val loop = chain.drop(1) + RouteLayoutNode("n0", "n9999")
        for (compact in listOf(true, false)) {
            for (nodes in listOf(chain, loop)) {
                val previous = RouteBoardLayout.legacyPlacement(nodes, null, 2, compact)
                val current = RouteBoardLayout.arrange(nodes, null, 2, compact)
                assertThat(previous.rules.size).isEqualTo(nodes.size)
                assertThat(previous.rules.keys).containsExactlyElementsIn(current.rules.keys)
                assertThat(previous.plate.height.isFinite()).isTrue()
                assertThat(previous.outputs.first().y).isGreaterThan(previous.rules.getValue("n9999").y)
            }
        }
    }

    private val reference = listOf(
        RouteLayoutNode("office", null), RouteLayoutNode("media", null),
        RouteLayoutNode("country", null), RouteLayoutNode("otherwise", null),
        RouteLayoutNode("video", "media"), RouteLayoutNode("chat", "media"),
    )

    @Test
    fun `roots share a horizontal rail and each subtree has its own area`() {
        for (compact in listOf(false, true)) {
            val board = RouteBoardLayout.arrange(reference, null, 3, compact)
            assertThat(board.lanes.map { it.rootId }).containsExactly("office", "media", "country", "otherwise").inOrder()
            assertThat(board.input.y + board.input.height).isLessThan(board.inputRailY)
            assertThat(board.lanes.map { it.plate.y }.distinct()).hasSize(1)
            board.lanes.zipWithNext().forEach { (left, right) ->
                assertThat(left.plate.x + left.plate.width).isLessThan(right.plate.x)
            }
            val media = board.laneFor("media")
            for (id in listOf("video", "chat")) {
                assertThat(board.laneFor(id)).isEqualTo(media)
                assertThat(board.rules.getValue(id).x).isGreaterThan(board.rules.getValue("media").x)
            }
        }
    }

    @Test
    fun `new condition rows move same lane descendants without shuffling other branches`() {
        val short = RouteBoardLayout.arrange(reference, null, 3, compact = true) { _, _ -> 100f }
        val tall = RouteBoardLayout.arrange(reference, null, 3, compact = true) { id, _ -> if (id == "media") 172f else 100f }
        assertThat(tall.rules.getValue("media").height - short.rules.getValue("media").height).isEqualTo(72f)
        assertThat(tall.rules.getValue("video").y - short.rules.getValue("video").y).isEqualTo(72f)
        assertThat(tall.rules.getValue("chat").y - short.rules.getValue("chat").y).isEqualTo(72f)
        assertThat(tall.rules.getValue("country")).isEqualTo(short.rules.getValue("country"))
        assertThat(tall.laneFor("office")).isEqualTo(short.laneFor("office"))
    }

    @Test
    fun `saved manual placement expands its section while respecting sibling space`() {
        fun place(mounts: Map<String, BoardShift>) =
            RouteBoardLayout.arrange(reference, null, 2, compact = true, mounted = mounts) { _, _ -> 100f }
        val initial = place(emptyMap())
        val moved = place(mapOf("video" to BoardShift(150f, 60f)))
        assertThat(moved.rules.getValue("video").x - initial.rules.getValue("video").x).isEqualTo(150f)
        assertThat(moved.rules.getValue("video").y - initial.rules.getValue("video").y).isEqualTo(60f)
        val media = requireNotNull(moved.laneFor("video")).plate
        val next = requireNotNull(moved.laneFor("country")).plate
        assertThat(media.x + media.width).isLessThan(next.x)
        assertThat(moved.rules.getValue("chat").y).isGreaterThan(moved.rules.getValue("video").y + 100f)
    }

    @Test
    fun mountedPlatesUseWorldAxesAcrossPlatformsAndKeepTheirNeighboursInPlace() {
        val raw = PolicyCanvasPoint(48f, 210f)
        assertThat(raw.displacement(40f, 212f)).isEqualTo(BoardShift(8f, -2f))
        assertThat(raw.displacement(40f, 212f, swapped = true)).isEqualTo(BoardShift(-2f, 8f))
        val desktop = PolicyCanvasPoint.mounted(600f, 794f, 8f, -4f, swapped = true)
        val android = PolicyCanvasPoint.mounted(36f, 143f, 8f, -4f)
        assertThat(desktop.x).isEqualTo(596f)
        assertThat(desktop.y).isEqualTo(802f)
        assertThat(android.x).isEqualTo(44f)
        assertThat(android.y).isEqualTo(139f)
        for (compact in listOf(true, false)) {
            val point = if (compact) desktop else android
            val shift = point.displacement(341f, 432f, swapped = !compact)
            fun board(mounts: Map<String, BoardShift>) =
                RouteBoardLayout.withMounts(reference, null, 2, compact, mounts) { _, _ -> 100f }
            val initial = board(emptyMap())
            val before = initial.rules.getValue("video")
            val moved = board(mapOf("video" to shift))
            assertThat(moved.rules).isEqualTo(initial.rules + ("video" to before.copy(x = before.x + 8f, y = before.y - 4f)))
            assertThat(moved.lanes).isEqualTo(initial.lanes)
            assertThat(moved.outputs).isEqualTo(initial.outputs)
        }
    }

    @Test
    fun `a broad and deep board keeps every part inside its bounds without overlapping`() {
        val many = (0 until 95).map { i ->
            RouteLayoutNode("node-$i", if (i < 9) null else "node-${(i - 9) / 3}")
        }
        for (compact in listOf(false, true)) {
            val layout = RouteBoardLayout.arrange(many, null, 17, compact)
            assertThat(layout.rules.keys).containsExactlyElementsIn(many.map(RouteLayoutNode::id))
            val parts = listOf(layout.input) + layout.rules.values + layout.outputs
            for ((i, part) in parts.withIndex()) {
                assertThat(part.x).isAtLeast(layout.plate.x)
                assertThat(part.y).isAtLeast(layout.plate.y)
                assertThat(part.x + part.width).isAtMost(layout.plate.x + layout.plate.width)
                assertThat(part.y + part.height).isAtMost(layout.plate.y + layout.plate.height)
                assertThat(
                    parts.drop(i + 1).none { other ->
                        part.x < other.x + other.width &&
                            part.x + part.width > other.x &&
                            part.y < other.y + other.height &&
                            part.y + part.height > other.y
                    }
                ).isTrue()
            }
        }
    }
}
