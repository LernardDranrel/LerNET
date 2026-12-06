package app.lernet.desktop

import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.RunMode
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import com.google.common.truth.Truth.assertThat
import com.sun.nio.file.ExtendedOpenOption
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.net.ServerSocket
import java.net.Socket
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.Assume.assumeTrue

class WindowsConfigTest {
    @Test
    fun processDiscoveryIsEnabledOnlyForTun() {
        val api = LocalCoreApi()
        val tun = Json.parseToJsonElement(api.inject("""{"inbounds":[{"type":"tun"}],"route":{}}""")).jsonObject
        val proxy = Json.parseToJsonElement(api.inject("""{"inbounds":[{"type":"mixed"}],"route":{}}""")).jsonObject
        assertThat(tun["route"]!!.jsonObject["find_process"]!!.jsonPrimitive.content).isEqualTo("true")
        assertThat(proxy["route"]!!.jsonObject.containsKey("find_process")).isFalse()
    }

    @Test
    fun delayTimeoutKeepsApiReasonAndIsWrittenToJournal() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/proxies/probe/delay") { exchange ->
            val body = """{"message":"Request timeout"}""".toByteArray()
            exchange.sendResponseHeaders(504, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val directory = Files.createTempDirectory("lernet-preflight-journal-test")
        try {
            val failure = runCatching {
                LocalCoreApi(port = server.address.port).delay("probe", "https://example.com")
            }.exceptionOrNull()
            assertThat(failure).isNotNull()
            assertThat(failure!!.message).contains("HTTP 504 · истёк лимит 30000 мс")
            assertThat(failure.message).contains("Request timeout")

            val tunnel = WindowsBoxProcess(directory)
            tunnel.logDiagnostic("Конфиг «test»: ${failure.message}")
            assertThat(Files.readString(directory.resolve("session.log"))).contains("Request timeout")
            assertThat(tunnel.state.value.logs.last()).contains("HTTP 504")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun windowsHealthChecksTheApplicationPath() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/health") { exchange ->
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/health"
        try {
            assertThat(WindowsTunnelHealth.check(url, RunMode.FULL_VPN, routeCheck = { null }).latencyMs).isNotNull()
        } finally {
            server.stop(0)
        }
        assertThat(WindowsTunnelHealth.check(url, RunMode.FULL_VPN, 1_000, routeCheck = { null }).latencyMs).isNull()
    }

    @Test
    fun aDnsFailureDoesNotSendHttpOrReportACompetingRouteAndCanRecover() {
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/health") { exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/health"
            val failed = WindowsTunnelHealth.check(url, RunMode.FULL_VPN, routeCheck = { target ->
                WindowsRouteInspector.check(target) { throw java.net.UnknownHostException("probe.invalid") }
            })
            assertThat(failed.routeConflict).isFalse()
            assertThat(failed.latencyMs).isNull()
            assertThat(failed.error).contains("DNS")
            assertThat(requests.get()).isEqualTo(0)
            val recovered = WindowsTunnelHealth.check(url, RunMode.FULL_VPN, routeCheck = { null })
            assertThat(recovered.latencyMs).isNotNull()
            assertThat(requests.get()).isEqualTo(1)
        } finally {
            WindowsTunnelHealth.drop()
            server.stop(0)
        }
    }

    @Test
    fun aConfirmedReadTimeoutIsRecheckedEvenWhenTheTunnelIsIdle() {
        val release = java.util.concurrent.CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/health") { exchange ->
            release.await(5, TimeUnit.SECONDS)
            try { exchange.sendResponseHeaders(204, -1) } finally { exchange.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/health"
            val schedule = TunnelProbeSchedule(firstMs = { 0 }, confirmMs = { 1 })
            schedule.onStart(0)
            for (time in 0L..1L) {
                assertThat(schedule.takeDue(time)).isNotNull()
                val timedOut = WindowsTunnelHealth.check(url, RunMode.FULL_VPN, 200, routeCheck = { null })
                assertThat(timedOut.latencyMs).isNull()
                assertThat(timedOut.routeConflict).isFalse()
                val verdict = timedOut.updateSchedule(schedule, time)
                assertThat(verdict).isEqualTo(if (time == 0L) TunnelProbeSchedule.Verdict.CONFIRM else TunnelProbeSchedule.Verdict.FAILED)
            }
            release.countDown()
            val retry = checkNotNull(schedule.nextCheckAt())
            assertThat(retry - 1).isIn(com.google.common.collect.Range.closed(RecheckJitter.MIN_MS, RecheckJitter.MAX_MS))
            assertThat(schedule.takeDue(retry)).isEqualTo(TunnelProbeSchedule.Reason.HOLD)
            val recovered = WindowsTunnelHealth.check(url, RunMode.FULL_VPN, 2000, routeCheck = { null })
            assertThat(recovered.updateSchedule(schedule, retry)).isEqualTo(TunnelProbeSchedule.Verdict.HEALTHY)
            assertThat(schedule.nextCheckAt()).isNull()
        } finally {
            release.countDown()
            WindowsTunnelHealth.drop()
            server.stop(0)
        }
    }

    @Test
    fun windowsHealthReusesTheOpenConnectionWithoutMarkerHeader() {
        val agents = java.util.Collections.synchronizedList(mutableListOf<String>())
        val peers = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/health") { exchange ->
            agents += exchange.requestHeaders.getFirst("User-Agent").orEmpty()
            peers += exchange.remoteAddress.port
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/health"
        try {
            repeat(3) {
                assertThat(WindowsTunnelHealth.check(url, RunMode.FULL_VPN, routeCheck = { null }).latencyMs).isNotNull()
            }
        } finally {
            server.stop(0)
            WindowsTunnelHealth.drop()
        }
        assertThat(agents).hasSize(3)
        agents.forEach { assertThat(it).doesNotContain("LerNET") }
        assertThat(peers).hasSize(1)
    }

    @Test
    fun competingVpnRouteCannotPassTheWindowsHealthCheck() {
        val result = WindowsTunnelHealth.check("https://example.com", RunMode.FULL_VPN,
            routeCheck = { "Маршрут Windows идёт через другой VPN" })
        assertThat(result.latencyMs).isNull()
        assertThat(result.routeConflict).isTrue()
        assertThat(result.error).contains("другой VPN")
        assertThat(WindowsRouteInspector.isLerNetInterface("LerNET")).isTrue()
        assertThat(WindowsRouteInspector.isLerNetInterface("TampleVPN")).isFalse()
    }

    @Test
    fun fullVpnFallsBackToProxyWithoutElevation() {
        assertThat(DesktopRunMode.effective("FULL_VPN", elevated = false)).isEqualTo(RunMode.PROXY)
        assertThat(DesktopRunMode.effective("FULL_VPN", elevated = true)).isEqualTo(RunMode.FULL_VPN)
        assertThat(DesktopRunMode.effective("PROXY", elevated = true)).isEqualTo(RunMode.PROXY)
    }

    @Test
    fun windowsRequestsElevationForVpnDefaultAndHonorsProxyChoice() {
        assertThat(StoredState().mode).isEqualTo(RunMode.FULL_VPN.name)
        assertThat(DesktopStartup.needsElevation(StoredState(), elevated = false)).isTrue()
        assertThat(DesktopStartup.needsElevation(StoredState(), elevated = true)).isFalse()
        assertThat(DesktopStartup.needsElevation(StoredState(mode = "PROXY"), elevated = false)).isFalse()
        val profile = StoredProfile("profile", "proxy", "test", emptyList(), "", modeOverride = "PROXY")
        assertThat(DesktopStartup.needsElevation(StoredState(
            profiles = listOf(profile), selectedProfileId = profile.id,
        ), elevated = false)).isFalse()
    }

    @Test
    fun vpnChoiceIsSavedBeforeElevationRelaunch() {
        val directory = java.nio.file.Files.createTempDirectory("lernet-elevation-choice")
        val profile = StoredProfile("profile", "VPN", "test", emptyList(), "", modeOverride = "PROXY")
        val store = DesktopStore(directory)
        store.save(StoredState(profiles = listOf(profile), selectedProfileId = profile.id, mode = "PROXY"))
        val controller = DesktopController(store)
        try {
            assertThat(controller.prepareVpnElevation(profile)).isTrue()
            val persisted = DesktopStore(directory).load()
            assertThat(persisted.profiles.single().modeOverride).isEqualTo(RunMode.FULL_VPN.name)
            assertThat(DesktopStartup.needsElevation(persisted, elevated = false)).isTrue()
        } finally {
            controller.close()
        }
    }

    @Test
    fun tunPermissionFailureIsDistinguishedFromEndpointFailure() {
        val denied = "FATAL[0000] start service: start inbound/tun[tun-in]: configure tun interface: Access is denied."
        assertThat(WindowsBoxProcess.isTunPermissionFailure(denied)).isTrue()
        assertThat(WindowsBoxProcess.isTunPermissionFailure("FATAL[0000] dial tcp: connection timed out")).isFalse()
    }

    @Test
    fun preflightMeasuresHttpThroughOutboundBeforeTunStarts() {
        assumeNativeIntegration()
        val adapter = NetworkInterface.getByIndex(WindowsPhysicalNetwork.select().index)
        val address = adapter.inetAddresses.toList().filterIsInstance<Inet4Address>().first()
        val server = HttpServer.create(InetSocketAddress(address, 0), 0)
        server.createContext("/generate_204") { exchange ->
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val directory = Files.createTempDirectory("lernet-preflight-test")
        try {
            val binary = BundledCore.install(directory)
            val profile = StoredProfile(
                id = "local", name = "Local direct", source = "test",
                outbounds = listOf(StoredOutbound("out", "probe", "direct", """{"type":"direct","tag":"probe"}""")),
                selectedOutboundId = "out", dnsPolicy = "UNDERLAY",
            )
            val saved = StoredState(healthUrl = "http://${address.hostAddress}:${server.address.port}/generate_204")
            val result = OutboundProbe.check(profile, saved, binary, directory)
            assertThat(result.message).isEqualTo("HTTP через выбранный узел")
            assertThat(result.latencyMs).isNotNull()
            assertThat(Files.list(directory).use { stream -> stream.noneMatch { it.fileName.toString().startsWith("preflight-") } }).isTrue()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun parsesWindowsTracerouteWithoutInventingSilentHop() {
        val first = WindowsTracer.parseLine("  1    <1 мс     1 мс     1 мс  192.168.1.1")
        val silent = WindowsTracer.parseLine("  2     *        *        *     Превышен интервал ожидания")
        val ipv6 = WindowsTracer.parseLine("  3     17 ms    19 ms     *     2001:4860:4860::8888")
        assertThat(first?.ip).isEqualTo("192.168.1.1")
        assertThat(first?.rttMs).isEqualTo(1)
        assertThat(silent?.number).isEqualTo(2)
        assertThat(silent?.ip).isNull()
        assertThat(ipv6?.ip).isEqualTo("2001:4860:4860::8888")
        assertThat(ipv6?.rttMs).isEqualTo(17)
    }

    @Test
    fun readsLiveConnectionsApiFromBundledCore() {
        assumeNativeIntegration()
        val directory = Files.createTempDirectory("lernet-windows-api")
        val binary = BundledCore.install(directory)
        val port = ServerSocket(0).use { it.localPort }
        val api = LocalCoreApi()
        val config = api.inject("""{"log":{"level":"warn"},"inbounds":[{"type":"mixed","tag":"in","listen":"127.0.0.1","listen_port":$port}],"outbounds":[{"type":"direct","tag":"direct"}],"route":{"final":"direct"}}""")
        val tunnel = WindowsBoxProcess(directory)
        try {
            tunnel.start(binary, config)
            val until = System.currentTimeMillis() + 10_000
            while (tunnel.state.value.status != TunnelStatus.RUNNING &&
                tunnel.state.value.status != TunnelStatus.FAILED && System.currentTimeMillis() < until) Thread.sleep(100)
            assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.RUNNING)
            assertThat(api.poll().uploadTotal).isAtLeast(0)
        } finally {
            tunnel.close()
        }
    }

    @Test
    fun restoresProfilesFromBackupWithoutDiscardingCorruptFile() {
        val directory = Files.createTempDirectory("lernet-windows-store")
        val store = DesktopStore(directory)
        store.save(StoredState(groups = listOf(StoredGroup("one", "Семья"))))
        store.save(StoredState(groups = listOf(StoredGroup("two", "Работа"))))
        Files.writeString(directory.resolve("state.json"), "{broken")

        val reopened = DesktopStore(directory)
        assertThat(reopened.load().groups.single().name).isEqualTo("Семья")
        assertThat(reopened.recoveredFromBackup).isTrue()
        assertThat(Files.readString(directory.resolve("state.json"))).contains("Семья")
        assertThat(Files.list(directory).use { stream -> stream.anyMatch { it.fileName.toString().startsWith("state.json.corrupt-") } }).isTrue()
    }

    @Test
    fun savesDnsChoiceWhenWindowsReleasesTheSettingsFile() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val directory = Files.createTempDirectory("lernet-settings-lock")
        val store = DesktopStore(directory)
        val before = StoredState(defaultDnsPolicy = "TUNNEL")
        store.save(before)
        FileChannel.open(directory.resolve("state.json"), StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_DELETE).use { handle ->
            val release = Executors.newSingleThreadScheduledExecutor()
            try {
                release.schedule({ handle.close() }, 150, TimeUnit.MILLISECONDS)
                store.save(before.copy(defaultDnsPolicy = "UNDERLAY"))
            } finally {
                release.shutdownNow()
            }
        }
        assertThat(DesktopStore(directory).load().defaultDnsPolicy).isEqualTo("UNDERLAY")
        assertThat(Json.decodeFromString<StoredState>(
            Files.readString(directory.resolve("state.json.bak")))).isEqualTo(before)
    }

    @Test
    fun launchesLocalProxyAndStops() {
        assumeNativeIntegration()
        val directory = Files.createTempDirectory("lernet-windows-proxy")
        val binary = BundledCore.install(directory)
        val port = ServerSocket(0).use { it.localPort }
        val config = """{"log":{"level":"warn"},"inbounds":[{"type":"mixed","tag":"in","listen":"127.0.0.1","listen_port":$port}],"outbounds":[{"type":"direct","tag":"direct"}],"route":{"final":"direct"}}"""
        val tunnel = WindowsBoxProcess(directory)
        try {
            tunnel.start(binary, config)
            val until = System.currentTimeMillis() + 10_000
            while (tunnel.state.value.status != TunnelStatus.RUNNING &&
                tunnel.state.value.status != TunnelStatus.FAILED &&
                System.currentTimeMillis() < until
            ) {
                Thread.sleep(100)
            }
            assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.RUNNING)
            Socket("127.0.0.1", port).use { assertThat(it.isConnected).isTrue() }
        } finally {
            tunnel.close()
        }
        assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
    }

    @Test
    fun windowsTunUsesWindowsAdapterAndProcessRules() {
        val rules = RouteCompiler.compile(
            listOf(
                RuleNode("browser", null, true, 0, RuleMatch(processes = listOf("browser.exe")), RouteAction.DIRECT),
                RuleNode("else", null, true, 1, RuleMatch(), RouteAction.PROXY),
            ),
        )
        assertThat(rules.errors).isEmpty()
        val config = ConfigAssembler.assemble(
            NormalizedOutbound(
                "test", "proxy", "vless",
                """{"type":"vless","tag":"proxy","server":"example.com","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111"}""",
            ),
            rules, RunMode.FULL_VPN, "warn", platform = EnginePlatform.WINDOWS,
        )
        assertThat(config.errors).isEmpty()
        val root = Json.parseToJsonElement(config.json).jsonObject
        val inbound = root.getValue("inbounds").jsonArray.first().jsonObject
        assertThat(inbound.getValue("interface_name").toString()).isEqualTo("\"LerNET\"")
        assertThat(inbound.getValue("address").jsonArray.map { it.toString() })
            .contains("\"fdfe:dcba:9876::1/126\"")
        assertThat(config.json).contains("process_name")
        assertThat(config.json).contains("browser.exe")

        val directory = Files.createTempDirectory("lernet-windows-check")
        assumeNativeIntegration()
        val binary = BundledCore.install(directory)
        val configFile = directory.resolve("config.json")
        Files.writeString(configFile, config.json)
        val process = ProcessBuilder(binary.toString(), "check", "-c", configFile.toString())
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue()
        assertThat(process.exitValue()).isEqualTo(0)
        assertThat(output).doesNotContain("FATAL")
    }

    private fun assumeNativeIntegration() {
        assumeTrue("Native network tests require an isolated Windows guest", java.lang.Boolean.getBoolean("lernet.nativeIntegration"))
    }
}
