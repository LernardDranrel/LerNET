package app.lernet.desktop

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

/** Only in-memory tracert transcripts. Never look up a hostname, start a process or change a route. */
class WindowsTraceTest {
    private val address = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
    private class Transcript(text: String, val exit: Int = 0, encoding: String = "UTF-8") : Process() {
        private val data = ByteArrayInputStream(text.toByteArray(charset(encoding)))
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getInputStream() = data
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
        override fun waitFor() = exit
        override fun exitValue() = exit
        override fun destroy() = Unit
    }

    private fun WindowsTracer.done() = runBlocking { withTimeout(3_000) { state.first { !it.running } } }

    @Test fun resolvesOnceRetainsGapsAndReadsBothRussianConsoleEncodings() {
        for (encoding in listOf("windows-1251", "IBM866", "UTF-8")) {
            val resolutions = AtomicInteger()
            val source = " 1   3 мс   2 мс  10.1.1.1\n 2   *  *  *   Время истекло\n 3   17 мс 17 мс  8.8.8.8\n"
            WindowsTracer(
                resolve = {
                    resolutions.incrementAndGet()
                    address
                },
                start = { ip ->
                    check(ip == address)
                    Transcript(source, encoding = encoding)
                },
                country = { if (it == "8.8.8.8") "US" else null }
            ).use { trace ->
                trace.trace("fixture.example")
                val snapshot = trace.done()
                assertThat(resolutions.get()).isEqualTo(1)
                assertThat(snapshot.hops.map { it.number }).containsExactly(1, 2, 3).inOrder()
                assertThat(snapshot.hops[1].ip).isNull()
                assertThat(snapshot.hops[2].rttMs).isEqualTo(17)
                assertThat(snapshot.hops[2].country).isEqualTo("US")
                assertThat(snapshot.outcome).isEqualTo(TraceOutcome.REACHED)
                assertThat(snapshot.resolvedAddress).isEqualTo("8.8.8.8")
                assertThat(snapshot.finishedAt).isNotNull()
                trace.networkChanged()
                assertThat(trace.state.value.outcome).isEqualTo(TraceOutcome.NETWORK_CHANGED)
                assertThat(trace.state.value.hops).hasSize(3)
            }
        }
    }

    @Test fun distinguishesNoIcmpPartialRepliesAndToolFailures() {
        val fixtures = listOf(
            Transcript("1  *  *  *") to TraceOutcome.SILENT,
            Transcript("1  22 ms  192.0.2.1") to TraceOutcome.PARTIAL,
            Transcript("1  22 ms  8.8.8.8", 1) to TraceOutcome.FAILED,
        )
        for ((fake, verdict) in fixtures) {
            WindowsTracer({ address }, { fake }, { null }).use { trace ->
                trace.trace("fixture.example")
                assertThat(trace.done().outcome).isEqualTo(verdict)
            }
        }
    }

    @Test fun cancellationAndTimeoutBothFenceOffALateResolver() {
        for (cancel in listOf(true, false)) {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val starts = AtomicInteger()
            WindowsTracer(
                resolve = { host ->
                    if (host == "old.example") {
                        entered.countDown()
                        try {
                            release.await(3, TimeUnit.SECONDS)
                        } catch (_: InterruptedException) { }
                    }
                    address
                }, start = {
                    starts.incrementAndGet()
                    Transcript("1  1 ms  8.8.8.8")
                },
                country = { null }, limitMs = if (cancel) 3_000 else 450
            ).use { trace ->
                trace.trace("old.example")
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue()
                if (cancel) trace.cancel()
                assertThat(trace.done().outcome).isEqualTo(if (cancel) TraceOutcome.CANCELLED else TraceOutcome.TIMEOUT)
                release.countDown()
                trace.trace("new.example")
                assertThat(trace.done().outcome).isEqualTo(TraceOutcome.REACHED)
                assertThat(trace.state.value.target).isEqualTo("new.example")
                assertThat(starts.get()).isEqualTo(1)
            }
        }
    }
}
