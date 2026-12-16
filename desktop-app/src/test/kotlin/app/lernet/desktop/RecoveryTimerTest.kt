package app.lernet.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTimerTest {
    @Test fun aGenerationHasOneOwnerAndLateCallbacksCannotConsumeItsSuccessor() {
        val timer = RecoveryTimer()
        val first = requireNotNull(timer.reserve(10))
        assertNull(timer.reserve(10))
        assertNull(timer.reserve(9))
        val second = requireNotNull(timer.reserve(11))
        assertFalse(timer.consume(first))
        assertTrue(timer.consume(second))
        assertFalse(timer.consume(second))
        val pending = requireNotNull(timer.reserve(12))
        timer.cancel()
        assertFalse(timer.consume(pending))
        assertNull(timer.pending)
    }
}
