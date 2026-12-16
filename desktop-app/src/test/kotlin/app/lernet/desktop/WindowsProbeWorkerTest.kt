package app.lernet.desktop

import app.lernet.engine.RunMode
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsProbeWorkerTest {
    private fun session() = WindowsSimpleConnection(
        WindowsLaunchSnapshot(Path.of("fixture.exe"), "{}"), "p", RunMode.PROXY, StoredState(), 1L, 3L
    )

    @Test fun anOldLookupIgnoringInterruptionCannotHoldTheNextSessionOrPublishUnderItsName() {
        val old = session()
        val latest = session()
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val enteredNext = CountDownLatch(1)
        WindowsProbeWorker().use { worker ->
            try {
                assertTrue(
                    worker.start(old, 4L) {
                        stalledReply(started, finish)
                    }
                )
                assertTrue(started.await(3, TimeUnit.SECONDS))
                assertNull(worker.take(old, 4L))
                assertFalse(worker.start(old, 4L) { error("duplicate") })
                assertNull(worker.take(latest, 4L))
                assertFalse(worker.busy)
                val response = WindowsProbeWorker.Path(TunnelHealthResult(25L), null, 200)
                assertTrue(
                    worker.start(latest, 4L) {
                        enteredNext.countDown()
                        response
                    }
                )
                assertTrue(enteredNext.await(3, TimeUnit.SECONDS))
                finish.countDown()
                val result = awaitReply(worker, latest)
                assertSame(response, result)
                assertNull(worker.take(latest, 4L))
                assertTrue(worker.start(latest, 4L) { response })
                assertNull(worker.take(latest, 5L))
                assertFalse(worker.busy)
            } finally {
                finish.countDown()
            }
        }
    }

    private fun awaitReply(worker: WindowsProbeWorker, latest: WindowsSimpleConnection): WindowsProbeWorker.Result? {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        var result: WindowsProbeWorker.Result? = null
        while (result == null && System.nanoTime() < until) {
            result = worker.take(latest, 4L)
            if (result == null) Thread.sleep(5)
        }
        return result
    }

    private fun stalledReply(started: CountDownLatch, finish: CountDownLatch): WindowsProbeWorker.Node {
        started.countDown()
        try {
            finish.await(5, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            finish.await(5, TimeUnit.SECONDS)
        }
        return WindowsProbeWorker.Node(true, "old", 0L)
    }
}
