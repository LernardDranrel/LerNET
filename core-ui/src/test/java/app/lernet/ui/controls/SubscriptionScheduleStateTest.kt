package app.lernet.ui.controls

import app.lernet.config.subscription.RefreshReceipt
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

    @Test fun aRefreshKeepsHistoryAndItsNoticeOnTheSameRead() = runBlocking {
        val state = SubscriptionScheduleState()
        assertTrue(state.reading is SubscriptionReading.Loading)
        state.load { error("book is unreadable") }
        assertTrue(state.reading is SubscriptionReading.Failed)
        state.load { null }
        assertTrue(state.reading is SubscriptionReading.Ready)
        assertEquals(null, state.reading.record)
        val event = RefreshReceipt(1_744_951_370_000, needsReview = true, reviewCounts = mapOf("TLS_DISABLED" to 1))
        state.load { saved.withReceipt(event) }
        val completed = state.reading
        assertTrue(completed is SubscriptionReading.Ready)
        state.load { error("book changed") }
        assertTrue(state.reading is SubscriptionReading.Failed)
        assertEquals(null, state.reading.record)
        assertTrue(completed.record?.needsReview == true)
        assertEquals(event, completed.record?.history?.single())
    }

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
                assertEquals(3, state.reading.record?.localHours)
            } finally {
                release.countDown()
            }
            read.join()
            assertEquals(3, state.reading.record?.localHours)
            assertFalse(state.reading is SubscriptionReading.Failed)
            assertFalse(state.saving)
            assertFalse(state.reading is SubscriptionReading.Loading)
        }
    }

    @Test fun failedSaveKeepsThePreviousValueAndLetsTheNextAttemptSucceed() = runBlocking {
        val state = SubscriptionScheduleState()
        state.load { saved }
        state.edit()
        coroutineScope { state.save(this) { error("write failed") } }
        assertTrue(state.saveFailed)
        assertEquals(saved, state.reading.record)
        state.edit()
        coroutineScope { state.save(this) { saved.copy(waitForLerNet = true) } }
        assertFalse(state.saveFailed)
        assertTrue(state.reading.record?.waitForLerNet == true)
    }
}
