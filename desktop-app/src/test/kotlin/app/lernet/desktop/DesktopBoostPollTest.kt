package app.lernet.desktop

import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.site.SiteAddress
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopBoostPollTest : DesktopConnectionFixture() {
    @Test fun windowsBoostOnlyAcceptsStructuredDelayResponsesAndRecognisedCauses() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val response = AtomicReference(503 to """{"message":"certificate verification failed"}""")
        server.createContext("/proxies/exit/delay") { exchange ->
            val (code, message) = response.get()
            val bytes = message.toByteArray()
            val local = exchange.requestHeaders.getFirst("Authorization") == "Bearer fixture" &&
                "url=https%3A%2F%2Fvideo.example%2F" in exchange.requestURI.rawQuery
            exchange.sendResponseHeaders(if (local) code else 403, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val controller = LocalCoreApi(server.address.port, "fixture")
            fun checkExit() = controller.probeBoost("exit", "https://video.example/", 1_500)
            assertEquals(BoostIssue.CERTIFICATE, checkExit()?.issue)
            response.set(503 to """{"message":"timeout.example/private-token"}""")
            assertEquals(BoostOutcome.ERROR, checkExit()?.outcome)
            assertNull(checkExit()?.issue)
            response.set(503 to "invalid")
            assertEquals(BoostOutcome.ERROR, checkExit()?.outcome)
            response.set(504 to "{}")
            assertEquals(BoostOutcome.TIMEOUT, checkExit()?.outcome)
            response.set(200 to """{"delay":18}""")
            assertEquals(BoostProbe.reply(18), checkExit())
            response.set(200 to "{}")
            assertNull(checkExit())
        } finally {
            server.stop(0)
        }
    }

    @Test fun realLocalPollRestoresBoostAfterMalformedOrMissingSnapshotsWithoutRestart() = runBlocking {
        val dir = Files.createTempDirectory("lernet-proxy-polls")
        val store = DesktopStore(dir)
        saveBoostLibrary(store)
        val launches = AtomicInteger()
        val forbidden = AtomicInteger()
        val process = simulatedProcess(dir, launches)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val result = AtomicReference("""{"uploadTotal":0,"downloadTotal":0,"connections":[]}""")
        val secret = UUID.randomUUID().toString()
        serveSnapshots(server, secret, result, forbidden)
        server.start()
        try {
            val api = LocalCoreApi(server.address.port, secret)
            verifyPollContract(api, result)
            DesktopController(
                store,
                process = process,
                runtime = WindowsRuntime(coreApi = api, coreExecutable = { it.resolve("controlled.exe") }),
                checks = WindowsLinkChecks(
                    measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 10) },
                    networkSignature = { "fixture" },
                    physicalConnected = { true },
                ),
            ).use { controller ->
                try {
                    verifyRecovery(controller, result)
                    assertEquals(1, launches.get())
                    assertEquals(0, forbidden.get())
                    assertTrue(controller.boostRuntime.journal.observations.value.isEmpty())
                    assertEquals(TunnelStatus.RUNNING, controller.tunnel.state.value.status)
                } finally {
                    controller.disconnect()
                }
            }
        } finally {
            server.stop(0)
        }
        Unit
    }

    private fun saveBoostLibrary(store: DesktopStore) {
        fun member(id: String, port: Int) = StoredProfile(
            id, "Площадка", "JSON_PASTE",
            listOf(
                StoredOutbound(
                    id, "proxy", "socks",
                    """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":$port,"version":"5"}"""
                )
            ),
            id, groupId = "base"
        )
        store.save(
            StoredState(
                profiles = listOf(member("de", 39001), member("nl", 39002)),
                groups = listOf(
                    StoredGroup(
                        "base", "База",
                        connection = FolderConnection(
                            boost = FolderBoost(enabled = true)
                        )
                    )
                ),
                mode = "PROXY", selectedProfileId = "de", selectedFolderId = "base", crashGuard = false
            )
        )
    }

    private fun serveSnapshots(
        server: HttpServer,
        secret: String,
        result: AtomicReference<String>,
        forbidden: AtomicInteger,
    ) {
        server.createContext("/") { exchange ->
            val allowed = exchange.requestMethod == "GET" &&
                exchange.requestURI.path == "/connections" &&
                exchange.requestHeaders.getFirst("Authorization") == "Bearer $secret"
            if (!allowed) forbidden.incrementAndGet()
            val body = result.get().toByteArray()
            exchange.sendResponseHeaders(if (allowed) 200 else 403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
    }

    private suspend fun verifyPollContract(api: LocalCoreApi, result: AtomicReference<String>) {
        for (bad in listOf(
            "{}", """{"uploadTotal":0,"downloadTotal":0,"connections":{}}""",
            """{"uploadTotal":-1,"downloadTotal":0,"connections":[]}""",
            """{"uploadTotal":1,"downloadTotal":1,"connections":[{}]}"""
        )) {
            result.set(bad)
            assertTrue(runCatching { api.poll() }.isFailure)
        }
        result.set(
            """{"uploadTotal":1,"downloadTotal":1,"connections":[{
            "id":"ip","upload":1,"download":1,
            "metadata":{"destinationIP":"2001:db8::7","destinationPort":8443,"host":"radio.example"}
        }]}"""
        )
        val actual = api.poll().connections.single()
        assertEquals("[2001:db8::7]:8443", actual.destination)
        assertEquals("radio.example", actual.siteObservation()?.address?.host)
        assertEquals(8443, actual.port)
        assertEquals(
            SiteAddress.parse("2001:db8::7"),
            actual.copy(host = "").siteObservation()?.address
        )
        val bare = actual.copy(host = "", destination = "2001:db8::8443").siteObservation()
        assertEquals(SiteAddress.parse("2001:db8::8443"), bare?.address)
        assertEquals(8443, bare?.port)
        assertEquals(8443, actual.copy(host = "", port = 0).siteObservation()?.port)
        result.set("""{"uploadTotal":0,"downloadTotal":0,"connections":null}""")
        assertEquals(CoreDiagnostics(), api.poll())
    }

    private suspend fun verifyRecovery(controller: DesktopController, result: AtomicReference<String>) {
        val runtime = controller.boostRuntime
        suspend fun awaitState(state: BoostFeedState, count: Long) = withTimeout(24_000) {
            runtime.activity.first { it.coverage?.feed == state && it.traffic?.evaluated == count }
        }
        controller.connect()
        val live = BoostFeedState.LIVE
        val restoring = BoostFeedState.RESTORING
        awaitState(live, 0)
        val captions = checkNotNull(controller.sites.exitNames())
        assertEquals("Площадка · №1", captions.mainName)
        assertEquals(setOf("Площадка · №1", "Площадка · №2"), captions.boostByTag.values.toSet())
        val at = Instant.now().toString()
        fun frame(n: Int): String {
            val entries = (1..n).joinToString(",") {
                """{"id":"id-$it","start":"$at","upload":21,"download":80,"chains":["proxy"],""" +
                    """"metadata":{"host":"healthy.example","destinationPort":"443",""" +
                    """"network":"tcp","type":"mixed/mixed-in"}}"""
            }
            return """{"uploadTotal":${21 * n},"downloadTotal":${80 * n},"connections":[$entries]}"""
        }
        result.set(frame(120))
        assertEquals(120L, awaitState(live, 120).traffic!!.replied)
        result.set("""{"uploadTotal":0,"downloadTotal":0}""")
        assertEquals(120L, awaitState(restoring, 120).traffic!!.replied)
        assertTrue(controller.trafficLog.diagnostics.value.error.isNotEmpty())
        assertEquals(120, controller.trafficLog.history.value.size)
        assertTrue(controller.trafficLog.history.value.all { it.observedExit == "Площадка · №1" })
        assertTrue(controller.trafficLog.history.value.all { it.observationEnded && !it.active && !journalSilent(it) })
        result.set(frame(121))
        val next = awaitState(live, 121)
        assertTrue(next.coverage!!.interrupted)
        assertEquals(121L, next.traffic!!.replied)
        assertEquals(121, controller.trafficLog.history.value.count { it.active })
        val reserve = captions.boostByTag.entries.single { it.value == "Площадка · №2" }.key
        verifyExitLabels(controller, result, reserve)
    }

    private suspend fun verifyExitLabels(controller: DesktopController, result: AtomicReference<String>, reserve: String) {
        val runtime = controller.boostRuntime
        val marker = Instant.now().toString()
        result.set(
            """{
            "uploadTotal":21,"downloadTotal":80,"connections":[
             {"id":"direct","start":"$marker","upload":10,"download":30,"chains":["direct","$reserve"],
              "metadata":{"host":"local.example","destinationPort":"443","network":"tcp","type":"mixed/mixed-in"}},
             {"id":"vpn","start":"$marker","upload":11,"download":50,"chains":["$reserve"],
              "metadata":{"host":"back.example","destinationPort":"443","network":"tcp","type":"mixed/mixed-in"}}
            ]
        }"""
        )
        val paths = withTimeout(12_000) {
            controller.trafficLog.history.first { connections -> connections.any { it.host == "local.example" } }
        }
        assertEquals("Площадка · №2", paths.single { it.host == "back.example" }.observedExit)
        assertEquals(null, paths.single { it.host == "local.example" }.observedExit)
        result.set(
            """{
            "uploadTotal":21,"downloadTotal":80,"connections":[
                {"id":"outside-1","start":"$marker","upload":10,"download":30,"chains":["proxy"],
                 "metadata":{"host":"excluded.example","destinationPort":"443","network":"udp","type":"mixed/mixed-in"}},
                {"id":"outside-2","start":"$marker","upload":11,"download":50,"chains":["proxy","selector"],
                 "metadata":{"host":"excluded.example","destinationPort":"443","network":"tcp","type":"mixed/mixed-in"}}
            ]
        }"""
        )
        val observed = withTimeout(12_000) {
            runtime.activity.first { it.coverage?.exclusions?.size == 2 }
        }
        assertEquals(
            setOf(
                BoostExclusion.UDP_443,
                BoostExclusion.UNKNOWN_EXIT
            ),
            observed.coverage!!.exclusions
        )
        assertEquals(121L, observed.traffic!!.evaluated)
        assertTrue(controller.trafficLog.diagnostics.value.error.isEmpty())
    }
}
