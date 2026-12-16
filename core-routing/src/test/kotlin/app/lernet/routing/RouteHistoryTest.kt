package app.lernet.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RouteHistoryTest {
    @Test fun navigationAndAutomaticLayoutDoNotConsumeAnEditAndNewIntentDropsOnlyTheFuture() {
        val history = RouteHistory<String>(3)
        history.record("A", "A")
        assertFalse(history.steps("A").available)
        history.record("A", "B")
        history.record("B", "C")
        history.amend("C", "C at a pin")
        assertEquals(RouteSteps(2, 0), history.steps("C at a pin"))
        assertEquals("B", history.move("C at a pin", RouteStep.UNDO))
        history.record("B", "B")
        assertEquals(RouteSteps(1, 1), history.steps("B"))
        assertEquals("C at a pin", history.move("B", RouteStep.REDO))
        assertEquals("B", history.move("C at a pin", RouteStep.UNDO))
        history.record("B", "D")
        assertNull(history.move("D", RouteStep.REDO))
        assertEquals("B", history.move("D", RouteStep.UNDO))
        assertEquals("A", history.move("B", RouteStep.UNDO))
        assertNull(history.move("A", RouteStep.UNDO))
        assertEquals("B", history.move("A", RouteStep.REDO))
    }

    @Test fun capacityIsBoundedAndAnExternalChangeCannotBeUndoneAcrossDrafts() {
        val history = RouteHistory<Int>(3)
        for (i in 0 until 1_000) history.record(i, i + 1)
        assertEquals(RouteSteps(3, 0), history.steps(1_000))
        for (i in 1_000 downTo 998) assertEquals(i - 1, history.move(i, RouteStep.UNDO))
        assertNull(history.move(997, RouteStep.UNDO))
        assertEquals(RouteSteps(0, 3), history.steps(997))
        assertFalse(history.steps(22).available)
        assertNull(history.move(22, RouteStep.REDO))
        assertFalse(history.steps(997).available)
        history.record(12, 14)
        history.record(1, 2)
        assertEquals(RouteSteps(1, 0), history.steps(2))
        history.clear()
        assertFalse(history.steps(2).available)
    }
}
