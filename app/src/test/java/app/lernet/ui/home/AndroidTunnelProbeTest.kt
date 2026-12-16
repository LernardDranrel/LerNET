package app.lernet.ui.home

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidTunnelProbeTest {
    @Test fun stoppingAProbeReleasesTheProxySocketBeforeItsReadTimeout() = verifyCancellation(false)

    @Test fun reconnectingToTheSamePortAlsoInterruptsTheOldCheck() = verifyCancellation(true)

    /** The listener accepts CONNECT but never answers. No remote destination is contacted. */
    private fun verifyCancellation(reconnect: Boolean) = runBlocking {
        val before = AppTraffic.route
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
                listener.soTimeout = 8_000
                val access = LocalProxyAccess(listener.localPort, "review", "fixture")
                AppTraffic.set(AppTraffic.Route.Through(access))
                val pending = async(Dispatchers.IO) {
                    AndroidTunnelProbe.measure("https://check.invalid/status", access, 1)
                }
                listener.accept().use { socket ->
                    socket.soTimeout = 3_000
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    assertTrue(input.readLine().startsWith("CONNECT check.invalid:443 "))
                    while (requireNotNull(input.readLine()).isNotEmpty()) { /* drain headers */ }
                    assertTrue(pending.isActive)
                    if (reconnect) {
                        AppTraffic.set(AppTraffic.Route.Closed)
                        AppTraffic.set(AppTraffic.Route.Through(access))
                    } else {
                        pending.cancel()
                    }
                    val closed = try {
                        input.read() == -1
                    } catch (_: SocketException) {
                        true
                    }
                    assertTrue("The previous path still has a pending request", closed)
                    withTimeout(3_000) { pending.join() }
                    if (reconnect) assertTrue(pending.await().isFailure) else assertTrue(pending.isCancelled)
                }
            }
        } finally {
            AppTraffic.set(before)
        }
    }
}
