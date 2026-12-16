package app.lernet.ui.controls

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardWirePortsTest {
    @Test fun projectedPreviewStartsAndEndsExactlyOnThePadsAtDifferentDensities() {
        for (scale in listOf(1f, 1.5f, 2.75f)) {
            fun box(x: Float, y: Float, w: Float, h: Float) = Rect(x * scale, y * scale, (x + w) * scale, (y + h) * scale)
            val source = box(215f, 70f, 96f, 64f)
            val target = box(110f, 190f, 78f, 36f)
            val neighbour = box(202f, 190f, 78f, 36f)
            val path = contactTrack(source, target, listOf(source, target, neighbour), scale)
            assertEquals(Offset(307f, 102f) * scale, path.first())
            assertEquals(Offset(114f, 208f) * scale, path.last())
            assertTrue(path[1].x > source.right)
            assertTrue(path[path.lastIndex - 1].x < target.left)
            for ((a, b) in path.zipWithNext()) {
                assertNotEquals(a, b)
                assertTrue(a.x == b.x || a.y == b.y)
                assertTrue(
                    "wire crosses neighbour",
                    maxOf(a.y, b.y) <= neighbour.top ||
                        minOf(a.y, b.y) >= neighbour.bottom ||
                        maxOf(a.x, b.x) <= neighbour.left ||
                        minOf(a.x, b.x) >= neighbour.right
                )
            }
        }
    }

    @Test fun dropIsOrderIndependentAndNeverGuessesWhenTwoPadsAreEquallyClose() {
        val left = "left" to Rect(20f, 20f, 52f, 64f)
        val right = "right" to Rect(60f, 20f, 92f, 64f)
        for (targets in listOf(mapOf(left, right), mapOf(right, left))) {
            fun hit(x: Float) = wireDropTarget(targets, Offset(x, 41f), 12f)
            assertNull(hit(0f))
            assertEquals("left", hit(55f))
            assertNull(hit(56f))
            assertEquals("right", hit(57f))
            assertEquals("right", hit(61f))
            assertNull(hit(120f))
        }
    }

    @Test fun aClearThirdFaceWinsEvenAfterAnAmbiguity() {
        val box = Rect(10f, 10f, 50f, 50f)
        val cards = mapOf("a" to box, "b" to box, "c" to Rect(54f, 10f, 88f, 50f))
        assertNull(wireDropTarget(cards, box.center, 9f))
        assertEquals("c", wireDropTarget(cards, Offset(55f, 36f), 9f))
    }
}
