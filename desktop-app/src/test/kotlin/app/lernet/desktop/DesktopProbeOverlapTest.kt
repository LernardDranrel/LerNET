package app.lernet.desktop

import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopProbeOverlapTest : DesktopConnectionFixture() {
    @Test fun aSlowNodeComparisonAfterTwoMissesCannotUndoRestoredTraffic() = runBlocking {
        val dir = Files.createTempDirectory("lernet-probe-confirmation")
        val store = DesktopStore(dir)
        saveSingleProxy(store)
        val frame = AtomicReference(CoreDiagnostics())
        val launches = AtomicInteger()
        val checks = AtomicInteger()
        val process = simulatedProcess(dir, launches)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val secret = UUID.randomUUID().toString()
        delayEndpoint(server, calls, secret, entered, release)
        server.start()
        try {
            DesktopController(
                store,
                process = process,
                runtime = WindowsRuntime(
                    coreApi = LocalCoreApi(server.address.port, secret),
                    readDiagnostics = frame::get,
                    coreExecutable = { it.resolve("controlled.exe") },
                ),
                checks = WindowsLinkChecks(
                    measureTunnel = { _, _, _ ->
                        checks.incrementAndGet()
                        TunnelHealthResult(error = "target")
                    },
                    networkSignature = { "fixture" },
                    physicalConnected = { true },
                    probeScheduleFactory = { TunnelProbeSchedule(firstMs = { 0L }, confirmMs = { 1_000L }) },
                ),
            ).use { controller ->
                try {
                    controller.connect()
                    check(entered.await(20, TimeUnit.SECONDS))
                    assertEquals(2, checks.get())
                    assertEquals(1, calls.get())
                    assertEquals(TunnelReachability.NO_REPLY, controller.state.value.reachability)
                    frame.set(
                        CoreDiagnostics(
                            200, 320,
                            listOf(
                                LiveConnection(
                                    "new", "paper.example", "", "", "",
                                    listOf("proxy"), 200, 320, "", "tcp", port = 443, inbound = "mixed-in"
                                )
                            )
                        )
                    )
                    val verified = TunnelReachability.VERIFIED
                    withTimeout(8_000) { controller.state.first { it.reachability == verified } }
                    release.countDown()
                    delay(3_300)
                    assertEquals(verified, controller.state.value.reachability)
                    assertNull(controller.state.value.hold)
                    assertEquals(1, launches.get())
                    assertEquals(1, calls.get())
                } finally {
                    release.countDown()
                    controller.disconnect()
                }
            }
        } finally {
            server.stop(0)
        }
        Unit
    }

    @Test fun slowHttpsDoesNotFreezeDiagnosticsOrMakeAMissStrongerThanLiveReplies() = runBlocking {
        val dir = Files.createTempDirectory("lernet-probe-overlap")
        val store = DesktopStore(dir)
        saveSingleProxy(store)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val frame = AtomicReference(CoreDiagnostics())
        val launches = AtomicInteger()
        val checks = AtomicInteger()
        val process = simulatedProcess(dir, launches)
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = frame::get,
                coreExecutable = { it.resolve("controlled.exe") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ ->
                    checks.incrementAndGet()
                    entered.countDown()
                    check(release.await(30, TimeUnit.SECONDS))
                    TunnelHealthResult(error = "Test endpoint unavailable")
                },
                networkSignature = { "fixture" },
                physicalConnected = { true },
            ),
        ).use { controller ->
            try {
                controller.connect()
                check(entered.await(22, TimeUnit.SECONDS))
                val flow = LiveConnection(
                    "id", "example.test", "", "", "", listOf("proxy"),
                    100, 130, "", "tcp", port = 443, inbound = "mixed-in"
                )
                frame.set(CoreDiagnostics(100, 130, listOf(flow)))
                withTimeout(8_000) {
                    controller.trafficLog.history.first { it.any { row -> row.primaryViaVpn && row.download == 130L } }
                    controller.state.first { it.reachability == TunnelReachability.VERIFIED }
                }
                repeat(6) { controller.checkPathNow() }
                release.countDown()
                val measurement = withTimeout(8_000) {
                    controller.pathReading.filterIsInstance<PathReading.Result>().first()
                }
                assertNull(measurement.latencyMs)
                assertNull(controller.state.value.tunnelLatencyMs)
                assertEquals(VpnStatus.ONLINE, controller.state.value.vpnStatus(controller.tunnel.state.value))
                assertEquals(1, checks.get())
                assertEquals(1, launches.get())
            } finally {
                release.countDown()
                controller.disconnect()
            }
        }
        Unit
    }

    @Test fun aRestoredPollAndPrivateControlBytesCannotClearARealPathWarning() = runBlocking {
        val dir = Files.createTempDirectory("lernet-probe-baseline")
        val store = DesktopStore(dir)
        saveSingleProxy(store)
        val frame = AtomicReference(CoreDiagnostics())
        val process = simulatedProcess(dir)
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = frame::get,
                coreExecutable = { it.resolve("controlled.exe") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ ->
                    TunnelHealthResult(error = "fixture path conflict", routeConflict = true)
                },
                networkSignature = { "fixture" },
                physicalConnected = { true },
            ),
        ).use { controller ->
            try {
                controller.connect()
                val miss = TunnelReachability.NO_REPLY
                withTimeout(22_000) { controller.state.first { it.reachability == miss } }
                frame.set(CoreDiagnostics(error = "interrupted"))
                withTimeout(8_000) { controller.trafficLog.diagnostics.first { it.error.isNotBlank() } }
                val flow = LiveConnection(
                    "old", "example.test", "", "", "", listOf("proxy"),
                    100, 130, "", "tcp", port = 443, inbound = "mixed-in"
                )
                frame.set(CoreDiagnostics(100, 130, listOf(flow)))
                withTimeout(8_000) { controller.trafficLog.diagnostics.first { it.downloadTotal == 130L } }
                val internal = flow.copy(id = "own", inbound = "mixed/app-in")
                frame.set(CoreDiagnostics(200, 260, listOf(flow, internal)))
                withTimeout(8_000) { controller.trafficLog.diagnostics.first { it.downloadTotal == 260L } }
                assertFalse(controller.trafficLog.diagnostics.value.connections.last().primaryViaVpn)
                assertEquals(miss, controller.state.value.reachability)
                frame.set(CoreDiagnostics(300, 390, listOf(flow.copy(download = 260), internal)))
                withTimeout(8_000) {
                    controller.state.first { it.reachability == TunnelReachability.VERIFIED }
                }
                assertEquals(TunnelStatus.RUNNING, controller.tunnel.state.value.status)
            } finally {
                controller.disconnect()
            }
        }
        Unit
    }

    private fun delayEndpoint(
        server: HttpServer,
        calls: AtomicInteger,
        secret: String,
        entered: CountDownLatch,
        release: CountDownLatch,
    ) {
        server.createContext("/proxies/proxy/delay") { exchange ->
            calls.incrementAndGet()
            val allowed = exchange.requestHeaders.getFirst("Authorization") == "Bearer $secret"
            entered.countDown()
            release.await(14, TimeUnit.SECONDS)
            val body = """{"delay":51}""".toByteArray()
            exchange.sendResponseHeaders(if (allowed) 200 else 403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
    }
}
