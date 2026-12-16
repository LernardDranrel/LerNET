package app.lernet.ui.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogListPositionTest {
    @Test fun noThumbBeforeLayoutAfterFilteringOrWhenAllRowsFit() {
        assertNull(DialogListPosition.from(0, 250, 0.0, 6.0, false, false))
        assertNull(DialogListPosition.from(12, 0, 1.0, 6.0, true, true))
        assertNull(DialogListPosition.from(2, 300, 0.0, 2.0, false, false))
        assertNull(DialogListPosition.from(2, 300, 6.0, 7.0, true, false))
    }

    @Test fun fractionsCaptureLongRowsAndEitherPhysicalEnd() {
        val first = requireNotNull(DialogListPosition.from(1, 200, 0.0, .25, false, true))
        assertEquals(600, first.maximum)
        assertEquals(0, first.offset)
        assertEquals(0.375, first.rowAt(300), .00001)
        val middle = requireNotNull(DialogListPosition.from(1, 200, .375, .625, true, true))
        val last = requireNotNull(DialogListPosition.from(1, 200, .75, .99, true, false))
        assertEquals(300, middle.offset)
        assertEquals(600, last.offset)
        assertEquals(1.0, middle.rowAt(600), .00001)
    }

    @Test fun positionRemainsMonotoneForSmallViewsAndVeryLargeCollections() {
        for (rows in listOf(10, 250, 2000, Int.MAX_VALUE - 1)) {
            val sample = requireNotNull(DialogListPosition.from(rows, 280, 2.75, 4.25, true, true))
            assertTrue(sample.maximum in 1 until Int.MAX_VALUE)
            var previous = 0.0
            for (step in 0..128) {
                val value = (step.toLong() * sample.maximum / 128).toInt()
                val row = sample.rowAt(value)
                assertTrue(row >= previous && row <= rows)
                previous = row
            }
        }
    }
}
