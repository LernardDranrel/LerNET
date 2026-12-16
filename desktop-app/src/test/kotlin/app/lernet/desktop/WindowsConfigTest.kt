package app.lernet.desktop

import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.LoopbackTls
import app.lernet.engine.RunMode
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import com.sun.nio.file.ExtendedOpenOption
import java.lang.Boolean.getBoolean
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import java.nio.channels.FileChannel
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WindowsConfigTest {
    @get:Rule val scratch = TemporaryFolder.builder().assureDeletion().build()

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
        val directory = scratch.newFolder().toPath()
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

    private val tls by lazy { LoopbackTls() }
    private fun healthServer() = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        httpsConfigurator = HttpsConfigurator(tls.serverContext)
    }

    private fun throughTestServer(
        url: String,
        mode: RunMode,
        timeoutMs: Int = 15_000,
        routeCheck: (List<InetAddress>) -> String?
    ) =
        WindowsTunnelHealth.check(url, mode, timeoutMs, routeCheck, configure = { tls.client(it.newBuilder()).build() })

    @Test fun onlyAnAuthenticatedOriginResponseCountsAndErrorsDoNotCauseFailover() {
        val methods = Collections.synchronizedList(mutableListOf<String>())
        val server = healthServer()
        server.createContext("/health") { exchange ->
            methods += exchange.requestMethod
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.start()
        val url = "https://127.0.0.1:${server.address.port}/health"
        try {
            assertThat(WindowsTunnelHealth.check(url, RunMode.FULL_VPN, routeCheck = { null }).latencyMs).isNull()
            assertThat(methods).isEmpty()
            val result = throughTestServer(url, RunMode.FULL_VPN, routeCheck = { null })
            assertThat(result.httpStatus).isEqualTo(503)
            assertThat(methods).containsExactly("HEAD")
            val schedule = TunnelProbeSchedule(firstMs = { 0 })
            schedule.onStart(0)
            assertThat(schedule.takeDue(0)).isNotNull()
            assertThat(result.updateSchedule(schedule, 1)).isEqualTo(TunnelProbeSchedule.Verdict.HEALTHY)
            assertThat(schedule.nextCheckAt()).isNull()
        } finally {
            WindowsTunnelHealth.drop()
            server.stop(0)
        }
    }

    @Test
    fun windowsHealthChecksTheApplicationPath() {
        val server = healthServer()
        server.createContext("/health") { exchange ->
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val url = "https://127.0.0.1:${server.address.port}/health"
        try {
            assertThat(throughTestServer(url, RunMode.FULL_VPN, routeCheck = { null }).latencyMs).isNotNull()
        } finally {
            server.stop(0)
        }
        assertThat(throughTestServer(url, RunMode.FULL_VPN, 1_000, routeCheck = { null }).latencyMs).isNull()
    }

    @Test
    fun aDnsFailureDoesNotSendHttpOrReportACompetingRouteAndCanRecover() {
        val requests = AtomicInteger()
        val server = healthServer()
        server.createContext("/health") { exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        try {
            val url = "https://127.0.0.1:${server.address.port}/health"
            val failed = WindowsTunnelHealth.check(
                url, RunMode.FULL_VPN,
                resolve = { throw UnknownHostException("probe.invalid") },
                routeCheck = { error("empty resolution must stop before route inspection") }
            )
            assertThat(failed.routeConflict).isFalse()
            assertThat(failed.latencyMs).isNull()
            assertThat(failed.error).contains("DNS")
            assertThat(requests.get()).isEqualTo(0)
            val recovered = throughTestServer(url, RunMode.FULL_VPN, routeCheck = { null })
            assertThat(recovered.latencyMs).isNotNull()
            assertThat(requests.get()).isEqualTo(1)
        } finally {
            WindowsTunnelHealth.drop()
            server.stop(0)
        }
    }

    @Test
    fun aConfirmedReadTimeoutIsRecheckedEvenWhenTheTunnelIsIdle() {
        val release = CountDownLatch(1)
        val server = healthServer()
        server.createContext("/health") { exchange ->
            release.await(5, TimeUnit.SECONDS)
            try {
                exchange.sendResponseHeaders(204, -1)
            } finally {
                exchange.close()
            }
        }
        server.start()
        try {
            val url = "https://127.0.0.1:${server.address.port}/health"
            val schedule = TunnelProbeSchedule(firstMs = { 0 }, confirmMs = { 1 })
            schedule.onStart(0)
            for (time in 0L..1L) {
                assertThat(schedule.takeDue(time)).isNotNull()
                val timedOut = throughTestServer(url, RunMode.FULL_VPN, 200, routeCheck = { null })
                assertThat(timedOut.latencyMs).isNull()
                assertThat(timedOut.routeConflict).isFalse()
                val verdict = timedOut.updateSchedule(schedule, time)
                assertThat(verdict).isEqualTo(if (time == 0L) TunnelProbeSchedule.Verdict.CONFIRM else TunnelProbeSchedule.Verdict.FAILED)
            }
            release.countDown()
            val retry = checkNotNull(schedule.nextCheckAt())
            assertThat(retry - 1).isIn(Range.closed(RecheckJitter.MIN_MS, RecheckJitter.MAX_MS))
            assertThat(schedule.takeDue(retry)).isEqualTo(TunnelProbeSchedule.Reason.HOLD)
            val recovered = throughTestServer(url, RunMode.FULL_VPN, 2000, routeCheck = { null })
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
        val agents = Collections.synchronizedList(mutableListOf<String>())
        val peers = Collections.synchronizedSet(mutableSetOf<Int>())
        val server = healthServer()
        server.createContext("/health") { exchange ->
            agents += exchange.requestHeaders.getFirst("User-Agent").orEmpty()
            peers += exchange.remoteAddress.port
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val url = "https://127.0.0.1:${server.address.port}/health"
        try {
            repeat(3) {
                assertThat(throughTestServer(url, RunMode.FULL_VPN, routeCheck = { null }).latencyMs).isNotNull()
            }
        } finally {
            server.stop(0)
            WindowsTunnelHealth.drop()
        }
        assertThat(agents).hasSize(3)
        agents.forEach { assertThat(it).doesNotContain("LerNET") }
        assertThat(peers).hasSize(1)
    }

    @Test fun cancellingWhileCheckingTheRouteOrPreparingHttpCannotSendThroughANewNetwork() {
        val sent = AtomicInteger()
        val server = healthServer()
        server.createContext("/health") { exchange ->
            sent.incrementAndGet()
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val url = "https://127.0.0.1:${server.address.port}/health"
        try {
            for (insideRoute in listOf(false, true)) {
                val waiting = CountDownLatch(1)
                val resume = CountDownLatch(1)
                fun pause() {
                    waiting.countDown()
                    check(resume.await(10, TimeUnit.SECONDS))
                }
                val old = CompletableFuture.supplyAsync {
                    WindowsTunnelHealth.check(url, RunMode.FULL_VPN, routeCheck = {
                        if (insideRoute) pause()
                        null
                    }, configure = { client ->
                        if (!insideRoute) pause()
                        tls.client(client.newBuilder()).build()
                    })
                }
                try {
                    assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue()
                    WindowsTunnelHealth.cancelActive()
                } finally {
                    resume.countDown()
                }
                assertThat(old.get(5, TimeUnit.SECONDS).latencyMs).isNull()
                assertThat(sent.get()).isEqualTo(0)
            }
            assertThat(throughTestServer(url, RunMode.FULL_VPN, routeCheck = { null }).httpStatus).isEqualTo(204)
            assertThat(sent.get()).isEqualTo(1)
        } finally {
            WindowsTunnelHealth.cancelActive()
            server.stop(0)
        }
    }

    @Test fun anHttpsProbeCanOnlyReachTheSameAddressesAsTheRouteInspection() {
        val server = healthServer()
        val peers = Collections.synchronizedSet(mutableSetOf<Int>())
        server.createContext("/health") { exchange ->
            peers += exchange.remoteAddress.port
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val approved = listOf(InetAddress.getByName("127.0.0.1"))
        var resolutions = 0
        var inspections = 0
        try {
            repeat(2) {
                val result = WindowsTunnelHealth.check(
                    "https://video.example:${server.address.port}/health", RunMode.FULL_VPN,
                    resolve = { name ->
                        assertThat(name).isEqualTo("video.example")
                        resolutions++
                        approved
                    },
                    routeCheck = { addresses ->
                        assertThat(addresses).isEqualTo(approved)
                        inspections++
                        null
                    },
                    configure = { client ->
                        tls.client(
                            client.newBuilder().dns(object : Dns {
                                override fun lookup(hostname: String): List<InetAddress> =
                                    error("The browser address was resolved twice")
                            })
                        ).build()
                    }
                )
                assertThat(result.httpStatus).isEqualTo(204)
            }
        } finally {
            WindowsTunnelHealth.cancelActive()
            server.stop(0)
        }
        assertThat(resolutions).isEqualTo(2)
        assertThat(inspections).isEqualTo(2)
        assertThat(peers).hasSize(1)
    }

    @Test
    fun competingVpnRouteCannotPassTheWindowsHealthCheck() {
        val result = WindowsTunnelHealth.check(
            "https://example.com", RunMode.FULL_VPN,
            resolve = { listOf(InetAddress.getByName("127.0.0.1")) },
            routeCheck = { "Маршрут Windows идёт через другой VPN" }
        )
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
        assertThat(
            DesktopStartup.needsElevation(
                StoredState(
                    profiles = listOf(profile), selectedProfileId = profile.id,
                ),
                elevated = false
            )
        ).isFalse()
    }

    @Test
    fun vpnChoiceIsSavedBeforeElevationRelaunch() {
        val directory = scratch.newFolder().toPath()
        val profile = StoredProfile("profile", "VPN", "test", emptyList(), "", modeOverride = "PROXY")
        val store = DesktopStore(directory)
        store.save(StoredState(profiles = listOf(profile), selectedProfileId = profile.id, mode = "PROXY"))
        val controller = DesktopController(store)
        try {
            assertThat(controller.modes.prepareVpnElevation(profile)).isTrue()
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
        val directory = scratch.newFolder().toPath()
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
            assertThat(
                Files.list(directory).use { stream -> stream.noneMatch { it.fileName.toString().startsWith("preflight-") } }
            ).isTrue()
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
        val api = LocalCoreApi()
        withLocalProxy(api) {
            assertThat(api.poll().uploadTotal).isAtLeast(0)
        }
    }

    @Test
    fun restoresProfilesFromBackupWithoutDiscardingCorruptFile() {
        val directory = scratch.newFolder().toPath()
        val store = DesktopStore(directory)
        store.save(StoredState(groups = listOf(StoredGroup("one", "Семья"))))
        store.save(StoredState(groups = listOf(StoredGroup("two", "Работа"))))
        Files.writeString(directory.resolve("state.json"), "{broken")

        val reopened = DesktopStore(directory)
        assertThat(reopened.load().groups.single().name).isEqualTo("Семья")
        assertThat(reopened.recoveredFromBackup).isTrue()
        assertThat(Files.readString(directory.resolve("state.json"))).contains("Семья")
        assertThat(
            Files.list(directory).use { stream -> stream.anyMatch { it.fileName.toString().startsWith("state.json.corrupt-") } }
        ).isTrue()
    }

    @Test
    fun savesDnsChoiceWhenWindowsReleasesTheSettingsFile() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val directory = scratch.newFolder().toPath()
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
        assertThat(
            Json.decodeFromString<StoredState>(
                Files.readString(directory.resolve("state.json.bak"))
            )
        ).isEqualTo(before)
    }

    @Test
    fun launchesLocalProxyAndStops() {
        assumeNativeIntegration()
        withLocalProxy { port ->
            Socket("127.0.0.1", port).use { assertThat(it.isConnected).isTrue() }
        }
    }

    private fun withLocalProxy(api: LocalCoreApi? = null, verify: (Int) -> Unit) {
        val directory = scratch.newFolder().toPath()
        val binary = BundledCore.install(directory)
        val port = ServerSocket(0).use { it.localPort }
        val config = """{"log":{"level":"warn"},"inbounds":[{"type":"mixed","tag":"in",""" +
            """"listen":"127.0.0.1","listen_port":$port}],""" +
            """"outbounds":[{"type":"direct","tag":"direct"}],"route":{"final":"direct"}}"""
        val tunnel = WindowsBoxProcess(directory)
        try {
            tunnel.start(binary, api?.inject(config) ?: config)
            val until = System.currentTimeMillis() + 10_000
            while (tunnel.state.value.status != TunnelStatus.RUNNING &&
                tunnel.state.value.status != TunnelStatus.FAILED &&
                System.currentTimeMillis() < until
            ) {
                Thread.sleep(100)
            }
            assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.RUNNING)
            verify(port)
        } finally {
            tunnel.close()
        }
        assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        assertThat(tunnel.hasOwnedProcess()).isFalse()
        assertThat(Files.newDirectoryStream(directory, "active-*.json").use { it.none() }).isTrue()
        removeExitedRuntime(directory)
    }

    /** Windows can briefly retain an image or its working directory after the process handle has signalled. */
    private fun removeExitedRuntime(directory: Path) {
        check(directory.parent == scratch.root.toPath())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        val runtime = listOf("sing-box.exe", "libcronet.dll", "wintun.dll", "session.log", "session.log.1")
        while (true) {
            try {
                runtime.forEach { Files.deleteIfExists(directory.resolve(it)) }
                Files.deleteIfExists(directory)
                return
            } catch (locked: FileSystemException) {
                if (System.nanoTime() >= deadline) throw locked
                Thread.sleep(25)
            }
        }
    }

    private fun windowsTunWithProcessRules(): String {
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
            rules,
            RunMode.FULL_VPN,
            "warn",
            options = AssemblyOptions(platform = EnginePlatform.WINDOWS),
        )
        assertThat(config.errors).isEmpty()
        return config.json
    }

    @Test
    fun windowsTunUsesWindowsAdapterAndProcessRules() {
        val json = windowsTunWithProcessRules()
        val root = Json.parseToJsonElement(json).jsonObject
        val inbound = root.getValue("inbounds").jsonArray.first().jsonObject
        assertThat(inbound.getValue("interface_name").toString()).isEqualTo("\"LerNET\"")
        assertThat(inbound.getValue("address").jsonArray.map { it.toString() })
            .contains("\"fdfe:dcba:9876::1/126\"")
        assertThat(json).contains("process_name")
        assertThat(json).contains("browser.exe")
    }

    @Test
    fun bundledCoreAcceptsWindowsTunWithProcessRules() {
        assumeNativeIntegration()
        val directory = scratch.newFolder().toPath()
        val binary = BundledCore.install(directory)
        val configFile = directory.resolve("config.json")
        val diagnostic = directory.resolve("check.log")
        Files.writeString(configFile, windowsTunWithProcessRules())
        val process = ProcessBuilder(binary.toString(), "check", "-c", configFile.toString())
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .redirectOutput(diagnostic.toFile())
            .start()
        try {
            assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue()
            assertThat(process.exitValue()).isEqualTo(0)
            assertThat(Files.readString(diagnostic)).doesNotContain("FATAL")
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
    }

    private fun assumeNativeIntegration() {
        assumeTrue("Native network tests require an isolated Windows guest", getBoolean("lernet.nativeIntegration"))
    }
}
