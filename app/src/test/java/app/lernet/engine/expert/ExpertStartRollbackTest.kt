package app.lernet.engine.expert

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertStartRollbackTest {
    @Test fun anUnconfirmedCloseKeepsRequestsPausedAndDoesNotMaskTheOriginalFailure() = runTest {
        val original = IllegalStateException("native start failed")
        val close = IllegalStateException("drain failed")
        val result = rollbackExpertStart(original, { throw close }, { true }, { error("must stay paused") }, { error("no release") })
        assertEquals(ExpertStartRollback.CLEANUP_UNCONFIRMED, result)
        assertPropagated(close, original.suppressed.single())
    }

    @Test fun timeoutAllowsRollbackOnlyAfterCleanupAndOnlyBeforeReleasingRequests() = runTest {
        val timeout = runCatching { withTimeout(1L) { awaitCancellation() } }.exceptionOrNull()!!
        val events = mutableListOf<String>()
        val result = rollbackExpertStart(
            timeout,
            { events += "close" },
            { true },
            {
                events += "restore"
                true
            },
            { events += "release" },
        )
        assertEquals(ExpertStartRollback.RESTORED, result)
        assertEquals(listOf("close", "restore", "release"), events)
    }

    @Test fun normalCancellationOrNewIntentCanNeverStartSimple() = runTest {
        for (failure in listOf(CancellationException(), IllegalStateException("native start failed"))) {
            val events = mutableListOf<String>()
            val result = rollbackExpertStart(
                failure, { events += "close" }, { failure is CancellationException },
                { error("superseded") }, { events += "release" },
            )
            assertEquals(ExpertStartRollback.NO_RESTORE, result)
            assertEquals(listOf("close", "release"), events)
            assertTrue(failure.suppressed.isEmpty())
        }
    }

    @Test fun cancelledRestoreStillReleasesTheHoldOnceTheLeaseIsClosed() = runTest {
        var released = 0
        val cancel = CancellationException()
        val failure = runCatching {
            rollbackExpertStart(IllegalStateException("native start failed"), {}, { true }, { throw cancel }, { released++ })
        }.exceptionOrNull()
        assertPropagated(cancel, requireNotNull(failure))
        assertEquals(1, released)
    }

    @Test fun failedRestoreKeepsTheOriginalFailureAndReleasesOnlyAfterClose() = runTest {
        val original = IllegalStateException("native start failed")
        val failedRestore = IllegalStateException("restore failed")
        val events = mutableListOf<String>()
        val result = rollbackExpertStart(
            original,
            { events += "close" },
            { true },
            {
                events += "restore"
                throw failedRestore
            },
            { events += "release" },
        )
        assertEquals(ExpertStartRollback.RESTORE_FAILED, result)
        assertEquals(listOf("close", "restore", "release"), events)
        assertPropagated(failedRestore, original.suppressed.single())
    }

    private fun assertPropagated(expected: Throwable, actual: Throwable) {
        // Coroutine stack-trace recovery may make a same-type copy with the original as its cause.
        assertEquals(expected.javaClass, actual.javaClass)
        assertEquals(expected.message, actual.message)
        assertSame(expected, if (expected === actual) actual else actual.cause)
    }
}
