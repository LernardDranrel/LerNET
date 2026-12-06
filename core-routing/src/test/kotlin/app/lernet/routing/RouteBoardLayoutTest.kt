package app.lernet.routing

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RouteBoardLayoutTest {
    private val reference = listOf(
        RouteLayoutNode("office", null), RouteLayoutNode("media", null),
        RouteLayoutNode("country", null), RouteLayoutNode("otherwise", null),
        RouteLayoutNode("video", "media"), RouteLayoutNode("chat", "media"),
    )

    @Test
    fun `native placements use the approved board registration`() {
        val wide = RouteBoardLayout.arrange(reference, null, 3, compact = false)
        assertThat(wide.plate.width).isEqualTo(728f)
        assertThat(wide.input).isEqualTo(BoardPart(264f, 31f, 182f, 61f))
        assertThat(wide.rules.getValue("office").x).isEqualTo(42f)
        assertThat(wide.rules.getValue("media").x).isEqualTo(399f)
        assertThat(wide.rules.getValue("chat").x - wide.rules.getValue("video").x).isEqualTo(200f)
        assertThat(wide.rules.getValue("chat").y - wide.rules.getValue("video").y).isEqualTo(17f)

        val compact = RouteBoardLayout.arrange(reference, null, 3, compact = true)
        assertThat(compact.plate.width).isEqualTo(565f)
        assertThat(compact.rules.getValue("office").x).isEqualTo(36f)
        assertThat(compact.rules.getValue("media").x).isEqualTo(317f)
        assertThat(compact.rules.getValue("chat").x - compact.rules.getValue("video").x).isEqualTo(24f)
        assertThat(compact.rules.getValue("chat").y).isGreaterThan(compact.rules.getValue("video").y + 90f)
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
                assertThat(parts.drop(i + 1).none { other ->
                    part.x < other.x + other.width && part.x + part.width > other.x &&
                        part.y < other.y + other.height && part.y + part.height > other.y
                }).isTrue()
            }
        }
    }
}
