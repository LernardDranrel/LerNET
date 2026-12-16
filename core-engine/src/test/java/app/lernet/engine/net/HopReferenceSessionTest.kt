package app.lernet.engine.net

import app.lernet.config.net.AppTraffic
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

class HopReferenceSessionTest {
    @Before fun startOnDirectLink() = AppTraffic.set(AppTraffic.Route.Direct)

    @After fun reset() = AppTraffic.set(AppTraffic.Route.Direct)

    @Test fun onlyMeasuredPublicLiteralsReachTheReaderOnceAcrossBothFamilies() = runTest {
        val sent = ConcurrentLinkedQueue<String>()
        val reading = HopReferenceSession(AppTraffic.bind()) { endpoint, value ->
            if (endpoint == "network-info") sent.add(value)
            when (endpoint) {
                "network-info" -> """{"data":{"asns":[15169]}}"""
                "as-overview" -> """{"data":{"holder":"Test"}}"""
                else -> null
            }
        }
        val ignored = listOf(
            "127.0.0.1", "localhost", "0.0.0.0", "169.254.1.1", "10.0.0.1", "192.0.2.1",
            "198.18.1.10", "203.0.113.1", "fe80::1%12", "::1", "2001:db8::1", "1.1.1.1%tag", "::ffff:10.0.0.1"
        )
        val addresses = listOf("8.8.8.8", "2001:4860:4860::8888")
        val data = reading.collect(ignored + addresses + addresses) { completed, found ->
            assertThat(completed).isEqualTo(2)
            assertThat(found).hasSize(2)
        }
        assertThat(data.keys).containsExactlyElementsIn(addresses)
        assertThat(sent).containsExactlyElementsIn(addresses)
        assertThat(data.values.all { it.holder == "Test" }).isTrue()
    }

    @Test fun aChangedPathDoesNotFetchTheNextFieldOrPublishTheOldResult() = runTest {
        val calls = AtomicInteger()
        val reading = HopReferenceSession(AppTraffic.bind()) { _, _ ->
            calls.incrementAndGet()
            AppTraffic.set(AppTraffic.Route.Closed)
            AppTraffic.set(AppTraffic.Route.Direct)
            """{"data":{"asns":[15169]}}"""
        }
        val result = runCatching { reading.collect(listOf("8.8.8.8")) { _, _ -> error("stale") } }
        assertThat(result.exceptionOrNull()).isInstanceOf(AppTraffic.PathChangedException::class.java)
        assertThat(calls.get()).isEqualTo(1)
    }

    @Test fun anExplicitStopSkipsRemainingBatches() = runTest {
        val calls = AtomicInteger()
        val reading = HopReferenceSession(AppTraffic.bind()) { endpoint, _ ->
            if (endpoint == "network-info") calls.incrementAndGet()
            "{}"
        }
        val result = runCatching {
            reading.collect(listOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "8.8.4.4")) { _, _ -> reading.close() }
        }
        assertThat(calls.get()).isEqualTo(3)
        assertThat(result.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
    }

    @Test fun closedPathAndUntrustedFieldsStayOutOfTheResult() = runTest {
        AppTraffic.set(AppTraffic.Route.Closed)
        val reading = HopReferenceSession(AppTraffic.bind()) { _, _ -> error("closed") }
        val result = runCatching { reading.collect(listOf("8.8.8.8")) { _, _ -> error("published") } }
        assertThat(result.exceptionOrNull()).isInstanceOf(AppTraffic.ClosedException::class.java)
        val registry = RipeStatHopDetails { _, _ ->
            """{"data":{"holder":"fake\u202e","result":"name with spaces","asns":[-1],"prefix":"host.invalid/3"}}"""
        }
        assertThat(registry.lookup("8.8.8.8")).isNull()
    }
}
