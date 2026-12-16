package app.lernet.engine.site

import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.LoopbackTls
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only an in-process test client trusts the ephemeral leaf. Nothing binds outside loopback. */
class SiteProbeClientTest {
    private val address = requireNotNull(SiteAddress.parse("https://video.example/watch/sensitive?token=redacted"))
    private val stages = mutableListOf<SiteProbeStage>()
    private val tls = LoopbackTls()
    private val serverContext = tls.serverContext
    private val client = tls.client().dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            error("A proxied host must never resolve on the test machine")
    }).build()

    @Test fun oneHeadUsesTheBareHostAndFollowsNoRedirects() = runBlocking {
        val reading = exchange { socket ->
            secure(socket) { peer ->
                val request = headers(peer)
                assertEquals("HEAD / HTTP/1.1", request.first())
                assertTrue(request.any { it.equals("Host: video.example", true) })
                assertFalse(request.any { it.contains("token=") || it.contains("Authorization", ignoreCase = true) })
                send(peer, "HTTP/1.1 302 Found\r\nLocation: https://other.example/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            }
        }
        assertEquals(SiteProbeOutcome.REPLY, reading.outcome)
        assertEquals(302, reading.statusCode)
        assertEquals(SiteProbeStage.HTTP, reading.reached)
        assertEquals(listOf(SiteProbeStage.CONNECT, SiteProbeStage.TLS), stages)
        val timings = requireNotNull(reading.timings)
        val samples = listOfNotNull(timings.connectMs, timings.tlsMs, timings.httpMs)
        assertEquals(3, samples.size)
        assertTrue(samples.all { it >= 0L })
        assertEquals(reading.elapsedMs, samples.sum())
    }

    @Test fun aRejectedCertificateStopsBeforeAnyHead() = runBlocking {
        val reading = exchange(SiteProbeClient(OkHttpClient(), 4_000L)) { socket ->
            try {
                secure(socket) { assertTrue(it.inputStream.read() < 0) }
            } catch (_: IOException) { /* expected TLS alert from the client */ }
        }
        assertEquals(SiteProbeOutcome.ERROR, reading.outcome)
        assertEquals(SiteProbeIssue.CERTIFICATE, reading.issue)
        assertEquals(SiteProbeStage.CONNECT, reading.reached)
        assertNotNull(reading.timings?.connectMs)
        assertNull(reading.timings?.tlsMs)
        assertNull(reading.statusCode)
        assertEquals(listOf(SiteProbeStage.CONNECT), stages)
    }

    @Test fun establishedTlsDoesNotProveAnHttpAnswer() = runBlocking {
        val reading = exchange { socket -> secure(socket) { assertEquals("HEAD / HTTP/1.1", headers(it).first()) } }
        assertEquals(SiteProbeOutcome.ERROR, reading.outcome)
        assertEquals(SiteProbeIssue.NO_HTTP, reading.issue)
        assertEquals(SiteProbeStage.TLS, reading.reached)
        assertNotNull(reading.timings?.tlsMs)
        assertNull(reading.timings?.httpMs)
        assertNull(reading.statusCode)
    }

    @Test fun hangingTlsHasATimeoutAndNoFabricatedLaterStage() = runBlocking {
        val reading = exchange(SiteProbeClient(client, 1_200L)) { socket ->
            assertEquals(22, socket.getInputStream().read())
            try {
                while (socket.getInputStream().read() >= 0) Unit
            } catch (_: IOException) { }
        }
        assertEquals(SiteProbeOutcome.TIMEOUT, reading.outcome)
        assertEquals(SiteProbeStage.CONNECT, reading.reached)
        assertNull(reading.timings?.tlsMs)
        assertTrue(requireNotNull(reading.elapsedMs) >= 900L)
    }

    @Test fun aLocalListenerRefusalCannotBeMisreportedAsAReplyFromTheWebsite() = runBlocking {
        val reading = exchange(acceptConnect = false) { socket ->
            send(socket, "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
        }
        assertEquals(SiteProbeOutcome.ERROR, reading.outcome)
        assertEquals(SiteProbeIssue.NO_TUNNEL, reading.issue)
        assertTrue(stages.isEmpty())
        assertNull(reading.statusCode)
        assertNull(reading.reached)
        assertNull(reading.timings?.connectMs)
    }

    private fun send(socket: Socket, text: String) {
        socket.getOutputStream().write(text.toByteArray(Charsets.US_ASCII))
        socket.getOutputStream().flush()
    }

    private fun headers(socket: Socket): List<String> {
        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
        return generateSequence { input.readLine() }.takeWhile(String::isNotBlank).take(100).toList()
    }

    private fun secure(socket: Socket, serve: (Socket) -> Unit) {
        val peer = serverContext.socketFactory.createSocket(socket, "127.0.0.1", socket.port, true) as SSLSocket
        peer.use {
            it.useClientMode = false
            it.startHandshake()
            serve(it)
        }
    }

    private suspend fun exchange(
        client: SiteProbeClient = SiteProbeClient(this.client, 4_000L),
        acceptConnect: Boolean = true,
        serve: (Socket) -> Unit
    ): SiteReading = coroutineScope {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 5_000
            val access = LocalProxyAccess.random(listener.localPort)
            val server = async(Dispatchers.IO) {
                listener.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val request = headers(socket)
                    assertEquals("CONNECT video.example:443 HTTP/1.1", request.first())
                    val login = Credentials.basic(access.username, access.password)
                    assertTrue(request.any { it == "Proxy-Authorization: $login" })
                    if (acceptConnect) send(socket, "HTTP/1.1 200 Connection established\r\n\r\n")
                    serve(socket)
                }
            }
            val result = withTimeout(8_000L) { client.measure(access, address) { stages.add(it) } }
            server.await()
            result
        }
    }
}
