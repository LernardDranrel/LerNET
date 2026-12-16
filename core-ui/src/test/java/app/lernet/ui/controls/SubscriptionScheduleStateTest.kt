package app.lernet.ui.controls

import app.lernet.config.subscription.SubscriptionEntry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionScheduleStateTest {
    private val saved = SubscriptionEntry("https://example.test/updates", localHours = 24)

    @Test fun delayedReadAndDelayedFailureBothLoseToTheCompletedSave() = runBlocking {
        for (fail in listOf(false, true)) {
            val state = SubscriptionScheduleState()
            state.load { saved }
            val started = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val read = launch {
                state.load {
                    started.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                    if (fail) error("old read")
                    saved
                }
            }
            try {
                withTimeout(5_000) { started.await() }
                state.edit()
                coroutineScope { state.save(this) { saved.copy(localHours = 3) } }
                assertEquals(3, state.record?.localHours)
            } finally {
                release.countDown()
            }
            read.join()
            assertEquals(3, state.record?.localHours)
            assertFalse(state.failed)
            assertFalse(state.saving)
            assertFalse(state.loading)
        }
    }

    @Test fun failedSaveKeepsThePreviousValueAndLetsTheNextAttemptSucceed() = runBlocking {
        val state = SubscriptionScheduleState()
        state.load { saved }
        state.edit()
        coroutineScope { state.save(this) { error("write failed") } }
        assertTrue(state.saveFailed)
        assertEquals(saved, state.record)
        state.edit()
        coroutineScope { state.save(this) { saved.copy(waitForLerNet = true) } }
        assertFalse(state.saveFailed)
        assertTrue(state.record?.waitForLerNet == true)
    }
}
