package app.lernet.desktop.observation

import app.lernet.config.net.AppTraffic
import app.lernet.desktop.ObservationExternalIp
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory connection only. Never performs DNS, HTTPS or native calls. */
class ObservationExternalIpTest {
    private class Connection(val text: String = "203.0.113.2", val code: Int = 200) :
        HttpURLConnection(URI("https://api.ipify.org").toURL()) {
        var disconnected = false
        var reads = 0
        override fun disconnect() {
            disconnected = true
        }
        override fun connect() {
            error("Test must not open a real connection")
        }
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getInputStream() = ByteArrayInputStream(text.toByteArray()).also { reads++ }
    }

    @Test fun aPolicyReadingDescribesItsOwnPathAndCannotBeReusedAfterApply() {
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.host == "api.ipify.org")
            calls.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("Fixture").body("8.8.8.8".toResponseBody()).build()
        }.build()
        val handover = AppTraffic.Handover()
        AppTraffic.set(AppTraffic.Route.Direct)
        try {
            handover.begin()
            handover.ready()
            val path = AppTraffic.bind()
            val result = ObservationExternalIp.read(path, routedClient = client)
            assertTrue(result.contains("8.8.8.8"))
            assertTrue(result.contains("по правилам Эксперта"))
            assertFalse(result.contains("напрямую"))
            handover.revised()
            val rejected = runCatching { ObservationExternalIp.read(path, routedClient = client) }
            assertTrue(rejected.exceptionOrNull() is AppTraffic.PathChangedException)
            assertEquals(1, calls.get())
        } finally {
            handover.finish()
        }
    }

    @Test fun reconnectedDuringRegistrationOrCountryLookupCannotLeaveAStaleAddress() {
        for (duringOpen in listOf(true, false)) {
            val connection = Connection()
            AppTraffic.set(AppTraffic.Route.Direct)
            val path = AppTraffic.bind()
            fun reconnect() {
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
            }
            val result = runCatching {
                ObservationExternalIp.read(
                    path.proxy(),
                    openConnection = {
                        if (duringOpen) reconnect()
                        connection
                    },
                    countryLookup = {
                        reconnect()
                        null
                    },
                    guard = path::requireCurrent,
                )
            }
            assertTrue(result.exceptionOrNull() is AppTraffic.PathChangedException)
            assertEquals(if (duringOpen) 0 else 1, connection.reads)
            assertTrue(connection.disconnected)
        }
    }

    @Test fun freshDirectRequestDisablesCacheAndUsesNoHiddenProxy() {
        val connection = Connection()
        val result = ObservationExternalIp.read(null, openConnection = { proxy ->
            assertEquals(Proxy.NO_PROXY, proxy)
            connection
        }, countryLookup = { null })
        assertFalse(connection.useCaches)
        assertEquals("no-cache", connection.getRequestProperty("Cache-Control"))
        assertFalse(connection.instanceFollowRedirects)
        assertEquals(30_000, connection.connectTimeout)
        assertTrue(connection.disconnected)
        assertTrue(result.contains("203.0.113.2"))
        assertFalse(result.contains("IPtoASN"))
    }

    @Test fun bundledNetworkIsFoundFromOneConfirmedReplyOnly() {
        for (ip in listOf("8.8.8.8", "2001:4860:4860::8888")) {
            val connection = Connection(ip)
            val result = ObservationExternalIp.read(null, openConnection = { connection })
            assertTrue(result.contains("Сеть выхода · AS15169"))
            assertTrue(result.contains("IPtoASN · 01.11.2026"))
            assertEquals(1, connection.reads)
            assertTrue(connection.disconnected)
        }
    }

    @Test fun redirectOrOversizedResponseCannotBecomeAnIp() {
        for (connection in listOf(Connection(code = 302), Connection("203.0.113.2" + " ".repeat(70)))) {
            val result = runCatching { ObservationExternalIp.read(null, openConnection = { connection }, countryLookup = { null }) }
            assertTrue(result.isFailure)
            assertTrue(connection.disconnected)
        }
    }

    @Test fun lateRegistrationAfterWindowCloseIsCancelledBeforeReading() {
        val slot = ObservationConnectionSlot()
        val request = slot.beginRequest()
        slot.close()
        val connection = Connection()
        val result = runCatching {
            ObservationExternalIp.read(
                null,
                onConnection = { slot.attach(it, request) },
                openConnection = { connection },
                countryLookup = { null }
            )
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(0, connection.reads)
        assertTrue(connection.disconnected)
    }

    @Test fun staleWorkerCannotReplaceOrReleaseNewRequestAfterRefresh() {
        val slot = ObservationConnectionSlot()
        val old = slot.beginRequest()
        slot.cancelRequest()
        val current = slot.beginRequest()
        val active = Connection()
        slot.attach(active, current)
        slot.release(old)
        val late = Connection()
        assertTrue(runCatching { slot.attach(late, old) }.exceptionOrNull() is CancellationException)
        assertTrue(late.disconnected)
        assertFalse(slot.isCurrent(old))
        assertTrue(slot.isCurrent(current))
        slot.close()
        assertTrue(active.disconnected)
    }

    @Test fun closingWindowDisconnectsItsRegisteredConnection() {
        val slot = ObservationConnectionSlot()
        val connection = Connection()
        slot.attach(connection, slot.beginRequest())
        slot.close()
        slot.close()
        assertTrue(connection.disconnected)
    }
}
