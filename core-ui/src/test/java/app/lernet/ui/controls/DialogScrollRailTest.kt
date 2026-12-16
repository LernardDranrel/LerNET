package app.lernet.ui.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogScrollRailTest {
    @Test fun noRailForAnUnmeasuredSheetOrContentThatFits() {
        assertNull(DialogGrip.fit(Int.MAX_VALUE, 0, 340f, 1f))
        assertNull(DialogGrip.fit(0, 0, 340f, 1f))
        assertNull(DialogGrip.fit(12, 0, 10f, 1f))
    }

    @Test fun dragUsesOneOriginAndClampsAfterResizingOrLeavingThePlate() {
        for (scale in listOf(1f, 1.5f, 3f)) {
            for (height in listOf(12f, 30f, 310f, 1100f)) {
                for (limit in listOf(1, 23, 3_580, 1_000_000)) {
                    fun grip(at: Int) = requireNotNull(DialogGrip.fit(limit, at, height * scale, scale))
                    val first = grip(-10)
                    val last = grip(limit + 10)
                    val middle = grip(limit / 2)
                    assertTrue(last.top > first.top && first.length > 0)
                    assertEquals(first.inset, first.top, .01f)
                    assertEquals(height * scale - last.inset, last.bottom, .01f)
                    assertEquals(limit / 2, middle.draggedBy(0f))
                    assertEquals(limit, first.draggedBy(height * scale))
                    assertEquals(0, last.draggedBy(-height * scale))
                    assertNull(middle.page((middle.top + middle.bottom) / 2))
                    assertTrue(requireNotNull(last.page(0f)) in 0 until limit)
                    assertTrue(requireNotNull(first.page(height * scale)) in 1..limit)
                }
            }
        }
    }

    @Test fun pagingLeavesContextEvenNearTheEndOfALargeDocument() {
        val maximum = Int.MAX_VALUE - 1
        val grip = requireNotNull(DialogGrip.fit(maximum, maximum - 40, 200f, 1f))
        assertEquals(maximum, grip.page(200f))
        assertEquals(maximum - 220, grip.page(0f))
    }
}
