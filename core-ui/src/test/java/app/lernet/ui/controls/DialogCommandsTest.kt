package app.lernet.ui.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DialogCommandsTest {
    @Test fun matchingKeysKeepTheirSeatsAndOddPixelsAreAssignedToTheSecondKey() {
        assertEquals(157, commandBoundary(315, CapWidth(61, 93), CapWidth(80, 135)))
    }

    @Test fun aLongSingleWordCanGrowInEitherDirection() {
        val short = CapWidth(70, 70)
        val long = CapWidth(182, 182)
        assertEquals(96, commandBoundary(278, short, long))
        assertEquals(182, commandBoundary(278, long, short))
    }

    @Test fun keepWordsTogetherEvenWhenBothCaptionsCannotFitOneLine() {
        assertEquals(115, commandBoundary(257, CapWidth(88, 123), CapWidth(142, 189)))
        assertNull(commandBoundary(229, CapWidth(88, 123), CapWidth(142, 189)))
    }
}
