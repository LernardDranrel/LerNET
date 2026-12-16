package app.lernet.config.net

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class AppTrafficTest {
    private val base = OkHttpClient.Builder().build()

    @After fun reset() = AppTraffic.set(AppTraffic.Route.Direct)

    @Test
    fun aPolicyCannotInheritAnIdleHttpConnectionFromThePhysicalLink() {
        val client = base.newBuilder().proxy(Proxy.NO_PROXY).build()
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            fun sequence(): Int {
                server.enqueue(MockResponse().setBody("ok"))
                val request = Request.Builder().url("http://127.0.0.1:${server.port}/sample").build()
                AppTraffic.client(client).newCall(request).execute().use { response ->
                    assertThat(response.body!!.string()).isEqualTo("ok")
                }
                return checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)).sequenceNumber
            }
            val firstNetwork = AppTraffic.bind()
            assertThat(sequence()).isEqualTo(0)
            assertThat(sequence()).isEqualTo(1)
            val change = AppTraffic.Handover()
            try {
                change.begin()
                change.ready()
                assertThat(sequence()).isEqualTo(0)
                assertThat(sequence()).isEqualTo(1)
                val stale = AppTraffic.client(client)
                val first = AppTraffic.bind()
                AppTraffic.set(AppTraffic.Route.Direct)
                assertThat(AppTraffic.bind()).isSameInstanceAs(first)
                change.revised()
                assertThat(first.current).isFalse()
                val request = Request.Builder().url("http://127.0.0.1:${server.port}/stale").build()
                assertThrows(AppTraffic.PathChangedException::class.java) {
                    stale.newCall(request).execute().close()
                }
                assertThat(server.requestCount).isEqualTo(4)
                assertThat(sequence()).isEqualTo(0)
                assertThat(sequence()).isEqualTo(1)
            } finally {
                change.finish()
            }
            assertThat(firstNetwork.current).isFalse()
            assertThat(sequence()).isEqualTo(0)
            assertThat(sequence()).isEqualTo(1)
        }
    }

    @Test
    fun aSwitchHoldsEverySourceAndReleasesOnlyTheLatestDecision() {
        val before = AppTraffic.bind()
        val older = AppTraffic.Handover()
        val newer = AppTraffic.Handover()
        var direct = 0
        try {
            older.begin()
            assertThat(before.current).isFalse()
            val blocked = AppTraffic.bind()
            newer.begin()
            AppTraffic.set(AppTraffic.Route.Direct)
            older.finish()
            older.ready()
            assertThat(AppTraffic.bind()).isSameInstanceAs(blocked)
            assertThrows(AppTraffic.ClosedException::class.java) {
                AppTraffic.tcpConnect("example.test", 443, 1000) { _, _, _ -> direct++ }
            }
            val access = LocalProxyAccess(34523, "app", "fixture")
            AppTraffic.set(AppTraffic.Route.Through(access))
            newer.interrupt()
            newer.ready()
            assertThrows(AppTraffic.ClosedException::class.java) { AppTraffic.client(base) }
            newer.finish()
            assertThat(AppTraffic.bind().proxy()).isEqualTo(access)
            assertThat(blocked.current).isFalse()
            older.interrupt()
            newer.interrupt()
            assertThat(AppTraffic.bind().proxy()).isEqualTo(access)
            assertThat(direct).isEqualTo(0)
        } finally {
            older.finish()
            newer.finish()
        }
    }

    @Test
    fun aConfirmedVpnAndTheNextUnprotectedNetworkNeverShareADirectBinding() {
        val switch = AppTraffic.Handover()
        try {
            val outside = AppTraffic.bind()
            switch.begin()
            assertThrows(AppTraffic.PathChangedException::class.java) { outside.proxy() }
            switch.ready()
            val inside = AppTraffic.bind()
            assertThat(inside.route).isInstanceOf(AppTraffic.Route.Policy::class.java)
            switch.interrupt()
            assertThat(inside.current).isFalse()
            switch.ready()
            assertThat(AppTraffic.route).isEqualTo(AppTraffic.Route.Closed)
            switch.finish()
            assertThat(AppTraffic.route).isEqualTo(AppTraffic.Route.Direct)
            assertThrows(AppTraffic.PathChangedException::class.java) { inside.proxy() }
        } finally {
            switch.finish()
        }
    }

    @Test
    fun onlyAStatusRequestedAfterTheLastChangeCanRestoreTheExpertPath() {
        val transfer = AppTraffic.Handover()
        try {
            transfer.begin()
            assertThat(transfer.observe()).isNull()
            transfer.ready()
            val active = AppTraffic.bind()
            val first = requireNotNull(transfer.observe())
            assertThat(first.paused).isFalse()
            first.resolve(true)
            assertThat(active.current).isTrue()
            val old = requireNotNull(transfer.observe())
            transfer.pause()
            assertThat(active.current).isFalse()
            old.resolve(true)
            val blocked = AppTraffic.bind()
            assertThrows(AppTraffic.ClosedException::class.java) { blocked.client(base) }
            val waiting = requireNotNull(transfer.observe())
            assertThat(waiting.paused).isTrue()
            transfer.revised()
            waiting.resolve(true, changed = true)
            assertThat(blocked.current).isTrue()
            val obsolete = requireNotNull(transfer.observe())
            val latest = requireNotNull(transfer.observe())
            obsolete.resolve(true)
            assertThat(blocked.current).isTrue()
            latest.resolve(true)
            latest.resolve(false)
            assertThat(AppTraffic.route).isInstanceOf(AppTraffic.Route.Policy::class.java)
            val restored = AppTraffic.bind()
            requireNotNull(transfer.observe()).resolve(true, changed = true)
            assertThat(restored.current).isFalse()
            requireNotNull(transfer.observe()).resolve(false)
            assertThat(AppTraffic.route).isEqualTo(AppTraffic.Route.Closed)
            val late = requireNotNull(transfer.observe())
            transfer.interrupt()
            late.resolve(true)
            assertThat(transfer.observe()).isNull()
            assertThat(AppTraffic.route).isEqualTo(AppTraffic.Route.Closed)
        } finally {
            transfer.finish()
        }
    }

    @Test
    fun aBindingSurvivesOnlyEquivalentListenerNotifications() {
        val direct = AppTraffic.bind()
        fun through(key: String) = AppTraffic.Route.Through(LocalProxyAccess(34523, "app", key))
        AppTraffic.set(through("test-a"))
        val listener = AppTraffic.bind()
        AppTraffic.set(through("test-a"))
        assertThat(listener.current).isTrue()
        AppTraffic.set(through("test-b"))
        assertThat(listener.current).isFalse()
        AppTraffic.set(AppTraffic.Route.Direct)
        assertThrows(AppTraffic.PathChangedException::class.java) { listener.client(base) }
        assertThrows(AppTraffic.PathChangedException::class.java) { direct.proxy() }
        assertThat(AppTraffic.bind().client(base).proxy).isEqualTo(base.proxy)
    }

    @Test
    fun aNewNetworkRetiresDirectAndListenerApprovalsWithoutReopeningExpert() {
        val direct = AppTraffic.bind()
        AppTraffic.directLinkChanged()
        assertThat(direct.current).isFalse()
        val path = AppTraffic.Route.Through(LocalProxyAccess(34523, "app", "fixture"))
        AppTraffic.set(path)
        val before = AppTraffic.bind()
        AppTraffic.directLinkChanged()
        assertThat(before.current).isTrue()
        AppTraffic.set(path, networkChanged = true)
        assertThat(before.current).isFalse()
        assertThat(AppTraffic.route).isSameInstanceAs(path)
        val expert = AppTraffic.Handover()
        try {
            expert.begin()
            AppTraffic.set(AppTraffic.Route.Direct)
            expert.ready()
            val active = AppTraffic.bind()
            AppTraffic.set(AppTraffic.Route.Direct, networkChanged = true)
            AppTraffic.directLinkChanged()
            assertThat(active.current).isTrue()
            expert.pause()
            AppTraffic.set(AppTraffic.Route.Direct, networkChanged = true)
            assertThat(AppTraffic.route).isEqualTo(AppTraffic.Route.Closed)
        } finally {
            expert.finish()
        }
    }

    @Test
    fun anOldCheckCannotUseANewlyAvailableDirectPathOrReportAfterTheRouteChanges() {
        AppTraffic.set(AppTraffic.Route.Through(LocalProxyAccess(34523, "app", "test")))
        val saved = AppTraffic.bind()
        AppTraffic.set(AppTraffic.Route.Direct)
        var calls = 0
        assertThrows(AppTraffic.PathChangedException::class.java) {
            saved.tcpConnect("example.invalid", 443, 1000) { _, _, _ -> calls++ }
        }
        assertThat(calls).isEqualTo(0)
        val direct = AppTraffic.bind()
        assertThrows(AppTraffic.PathChangedException::class.java) {
            direct.tcpConnect("example.invalid", 443, 1000) { _, _, _ ->
                calls++
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
            }
        }
        assertThat(calls).isEqualTo(1)
        assertThat(AppTraffic.bind().lifetime).isNotSameInstanceAs(direct.lifetime)
    }

    @Test
    fun connectionOffKeepsNormalDirectRequests() {
        AppTraffic.set(AppTraffic.Route.Direct)
        val direct = AppTraffic.client(base)
        assertThat(direct.connectionPool).isNotSameInstanceAs(base.connectionPool)
        assertThat(direct.proxy).isEqualTo(base.proxy)
        assertThat(direct.proxySelector).isSameInstanceAs(base.proxySelector)
        assertThat(direct.dns).isSameInstanceAs(base.dns)
        assertThat(direct.hostnameVerifier).isSameInstanceAs(base.hostnameVerifier)
        assertThat(direct.readTimeoutMillis).isEqualTo(base.readTimeoutMillis)
        assertThat(AppTraffic.routed).isFalse()
    }

    @Test
    fun recoveringConnectionRefusesInsteadOfGoingDirect() {
        AppTraffic.set(AppTraffic.Route.Closed)
        assertThrows(AppTraffic.ClosedException::class.java) { AppTraffic.client(base) }
        var directCalled = false
        assertThrows(AppTraffic.ClosedException::class.java) {
            AppTraffic.tcpConnect("example.com", 443, 1_000) { _, _, _ -> directCalled = true }
        }
        assertThat(directCalled).isFalse()
        assertThat(AppTraffic.routed).isTrue()
    }

    @Test
    fun runningConnectionSendsRequestsOnlyThroughTheInternalListener() {
        MockWebServer().use { listener ->
            listener.enqueue(MockResponse().setResponseCode(407).addHeader("Proxy-Authenticate", "Basic"))
            listener.enqueue(MockResponse().setBody("ok"))
            listener.start()
            AppTraffic.set(AppTraffic.Route.Through(LocalProxyAccess(listener.port, "app", "secret")))
            val client = AppTraffic.client(base)
            assertThat(client.proxy).isEqualTo(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", listener.port)))
            client.newCall(Request.Builder().url("http://subscription.invalid/list").build()).execute().use {
                assertThat(it.body!!.string()).isEqualTo("ok")
            }
            listener.takeRequest(5, TimeUnit.SECONDS)
            val authed = listener.takeRequest(5, TimeUnit.SECONDS)!!
            assertThat(authed.getHeader("Proxy-Authorization")).isEqualTo(Credentials.basic("app", "secret"))
            assertThat(authed.requestLine).startsWith("GET http://subscription.invalid/list")
        }
    }

    @Test
    fun tcpCheckThroughListenerUsesAuthenticatedConnectAndNoLocalDns() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            var request = ""
            val worker = thread {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    request = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.joinToString("\n")
                    socket.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                }
            }
            AppTraffic.set(AppTraffic.Route.Through(LocalProxyAccess(server.localPort, "app", "secret")))
            AppTraffic.tcpConnect("host.invalid", 8443, 3_000) { _, _, _ -> error("must not dial directly") }
            worker.join(3_000)
            assertThat(request).startsWith("CONNECT host.invalid:8443 HTTP/1.1")
            assertThat(request).contains("Proxy-Authorization: " + Credentials.basic("app", "secret"))
        }
    }

    @Test
    fun tcpCheckFailsWhenListenerRejectsPassword() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val worker = thread {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.count()
                    socket.getOutputStream().write("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n".toByteArray())
                }
            }
            AppTraffic.set(AppTraffic.Route.Through(LocalProxyAccess(server.localPort, "app", "wrong")))
            assertThrows(IOException::class.java) {
                AppTraffic.tcpConnect("host.invalid", 443, 3_000) { _, _, _ -> error("must not dial directly") }
            }
            worker.join(3_000)
        }
    }
}
