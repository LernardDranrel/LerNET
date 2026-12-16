package app.lernet.ui.controls

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabDestinationTest {
    private val enabled = listOf(0, 2, 3, 5)

    @Test fun horizontalJumpSkipsDisabledKeysAndWraps() {
        assertEquals(2, tabDestination(Key.DirectionRight, 0, enabled, 3))
        assertEquals(5, tabDestination(Key.DirectionLeft, 0, enabled, 3))
        assertEquals(0, tabDestination(Key.DirectionRight, 5, enabled, 3))
    }

    @Test fun verticalJumpStaysInTheColumnOrYieldsToThePage() {
        assertEquals(5, tabDestination(Key.DirectionDown, 2, enabled, 3))
        assertEquals(2, tabDestination(Key.DirectionUp, 5, enabled, 3))
        assertNull(tabDestination(Key.DirectionDown, 3, enabled, 3))
        assertNull(tabDestination(Key.DirectionDown, 0, enabled, 4))
        assertNull(tabDestination(Key.MoveHome, 0, emptyList(), 3))
    }
}
