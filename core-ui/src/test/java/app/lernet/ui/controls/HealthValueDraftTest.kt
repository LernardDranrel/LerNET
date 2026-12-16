package app.lernet.ui.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HealthValueDraftTest {
    @Test fun secondsAllowPartialInputAndRoundOnlyOnAnExplicitStep() {
        val draft = HealthValueDraft("1,2345", 10, true)
        assertEquals("1,", draft.accept(" 1, "))
        assertNull(draft.accept("2e2"))
        assertNotNull(draft.issue)
        assertEquals("1.235", draft.step(-1))
        assertEquals("1.235", draft.step(1))
        assertEquals("2.235", HealthValueDraft("1.235", 10, true).step(1))
    }

    @Test fun integerStepsRepairOutOfRangeInputAndClampAtBothEnds() {
        val high = HealthValueDraft("100", 8, false)
        assertNull(high.accept("2.5"))
        assertFalse(high.canIncrease)
        assertEquals("8", high.step(-1))
        assertEquals("1", HealthValueDraft("", 8, false).step(1))
        val low = HealthValueDraft("1", 1, false)
        assertFalse(low.canDecrease)
        assertFalse(low.canIncrease)
        assertEquals(0f, low.progress, 0f)
        assertEquals("1", low.step(-1))
    }
}
