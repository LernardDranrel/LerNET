package app.lernet.engine

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.BuildConfig
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.LocalProxyHttp
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostPhase
import app.lernet.engine.boost.BoostRange
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.boost.BoostTimeline
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficCounts
import app.lernet.engine.boost.BoostTrafficWindow
import app.lernet.engine.compile.AssemblyOptions
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteProbeIssue
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeSession
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteProbeTraffic
import app.lernet.engine.site.SiteRoute
import app.lernet.routing.CompiledRoute
import app.lernet.routing.CompiledRule
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.MatchKind
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.Specificity
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.home.HomeLibraryNavigation
import app.lernet.ui.home.HomeNavigation
import app.lernet.ui.home.HomeReadings
import app.lernet.ui.home.HomeScreen
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.AndroidEngineProcessHost
import app.lernet.vpn.AndroidProtectedDialer
import app.lernet.vpn.EngineProcessHost
import app.lernet.vpn.LibboxPlatform
import app.lernet.vpn.LibboxPlatformRegistry
import app.lernet.vpn.LibboxStatusClient
import app.lernet.vpn.VpnRuntime
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Real native status -> production observer -> native rule-set reload -> new connection.
 * SOCKS endpoints are loopback-only. HTTPS controls use a guest test certificate
 * inside this test engine, without altering the Android trust store.
 */
class BoostLoopbackTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val domain = "video.example"

    @Test fun liveNativeConnectionsCountAndOnlyTheFailingHostMovesToReserve() {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        verify(RunMode.PROXY)
    }

    @Test fun savedFolderStartsBoostThroughHomeAndStopsObservingWhenTheSourceChanges() {
        val manager = prepareGuestVpn()
        Peer("main", allowTcp = true, rejectHealthCheck = true).use { main ->
            Peer("reserve", allowTcp = true).use { reserve ->
                runBlocking {
                    checkSavedBoostFolder(manager, listOf(main.outbound, reserve.outbound)) { network ->
                        vpnRequest(network, "healthy.example").use { link ->
                            assertEquals('M'.code, link.getInputStream().read())
                        }
                    }
                }
                assertEquals(1L, main.healthChecks.get())
                assertEquals(0L, reserve.healthChecks.get())
                assertEquals(listOf("healthy.example", "healthy.example"), main.requests)
                assertTrue(reserve.requests.isEmpty())
                assertTrue(main.failures.toString(), main.failures.isEmpty())
                assertTrue(reserve.failures.toString(), reserve.failures.isEmpty())
            }
        }
    }

    @Test fun savedFolderKeepsThePrimaryUntilARealHttpsReplyThenRoutesNewTrafficThroughTheReserve() {
        val manager = prepareGuestVpn()
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(
            Intent(inst.targetContext, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        val test = GuestReserve(activity)
        try {
            Peer("main", allowTcp = true, rejectHealthCheck = true).use { main ->
                Peer("reserve", allowTcp = true, rescue = test).use { reserve ->
                    runBlocking {
                        checkSavedBoostFolder(manager, listOf(main.outbound, reserve.outbound), test) { network ->
                            vpnRequest(network, "healthy.example").use { link ->
                                assertEquals('R'.code, link.getInputStream().read())
                            }
                        }
                    }
                    assertTrue("Primary was not rechecked", main.healthChecks.get() >= 2L)
                    assertTrue(main.requests.isEmpty())
                    assertEquals(listOf("healthy.example"), reserve.requests)
                    assertTrue("Reserve was not verified over HTTPS", test.replied)
                    assertTrue(main.failures.toString(), main.failures.isEmpty())
                    assertTrue(reserve.failures.toString(), reserve.failures.isEmpty())
                }
            }
        } finally {
            test.release()
            inst.runOnMainSync { activity.finish() }
        }
    }

    /** Separate the optional probe account from user traffic through the actual native listener. */
    @Test fun guardedSiteComparisonHonoursTheTwoSocketsAndNeverForwardsARejectedHost() {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedTun") == "LerNetReview33")
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.SUPPORTED_ABIS.first() == "x86_64")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val platform = LibboxPlatform(context, null, false)
        val engine = LibboxBoxEngine(
            context,
            object : EngineProcessHost {
                override fun start(mode: RunMode) {
                    check(mode == RunMode.PROXY)
                    LibboxPlatformRegistry.register(platform)
                }
                override fun stop() = LibboxPlatformRegistry.unregister(platform)
            }
        )
        val tls = LoopbackTls()
        Peer("main", tls).use { main ->
            Peer("reserve", tls).use { reserve ->
                val app = LocalProxyAccess.random(ServerSocket(0, 1, loopback).use { it.localPort })
                val userPort = generateSequence { ServerSocket(0, 1, loopback).use { it.localPort } }.first { it != app.port }
                val blocked = "healthy.example"
                val rule = CompiledRule(
                    "deny", Specificity(MatchKind.CATCH_ALL, 0, 0),
                    RuleMatch(domains = listOf(blocked)), RouteAction.BLOCK
                )
                val proposed = ConfigAssembler.assemble(
                    main.outbound, CompiledRoute(listOf(rule), RouteAction.PROXY, emptyList()), RunMode.PROXY, "warn",
                    options = AssemblyOptions(
                        userProxy = LocalProxyAccess.random(userPort),
                        appProxy = app,
                        boost = BoostRequest(
                            "folder",
                            FolderBoost(
                                true,
                                services = listOf(
                                    requireNotNull(BoostService.draft("video", "Видео", domain, ""))
                                )
                            ),
                            emptyMap(), "main",
                            listOf(main, reserve).map { BoostMember(it.id, it.outbound) }
                        ),
                    ),
                )
                assertTrue(proposed.errors.toString(), proposed.isValid)
                runBlocking {
                    val config = proposed.checkOptionalSite { engine.validateCompiledConfig(it) }
                    assertNotEquals("Optional site routes must pass native validation", proposed.json.length, config.json.length)
                    val root = Json.parseToJsonElement(config.json).jsonObject
                    val installed = requireNotNull(
                        SiteProbeSession.installed(
                            SiteProbeSession.InstalledVpn(
                                config.json, RunMode.PROXY, config.proxyTag, SiteExit("main", "Основная"),
                                config.boost, mapOf("reserve" to "Резерв"),
                            ),
                            SiteContext(5L, BoostNetwork("test", "Loopback"), 8L), { true }, { true },
                            packageName = context.packageName,
                        )
                    )
                    assertEquals(listOf("reserve"), installed.reserves.map { it.id })
                    val evidence = CopyOnWriteArrayList<Boolean>()
                    val events = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                        engine.events.collect { signal ->
                            val event = signal.event
                            if (event is EngineEvent.Connections) {
                                event.rows.filter { it.domain == domain || it.destHost == domain }
                                    .forEach { evidence += SiteProbeTraffic.isConnection(it.inbound, it.outbound, it.routeChain) }
                            }
                        }
                    }
                    try {
                        engine.start(config.json, RunMode.PROXY, 61L)
                        delay(300)
                        val target = requireNotNull(SiteAddress.parse("https://$domain/watch?test=discard"))
                        val refused = requireNotNull(SiteAddress.parse(blocked))
                        assertEquals(SiteRoute.BLOCK, installed.route(refused))
                        assertEquals(SiteRoute.VPN, installed.route(target))
                        for (id in listOf("main", "reserve")) {
                            assertEquals(SiteProbeOutcome.UNAVAILABLE, installed.measure(id, refused).outcome)
                            // Production trust policy must reject our self-signed leaf.
                            val failure = installed.measure(id, target)
                            assertEquals(failure.toString(), SiteProbeOutcome.ERROR, failure.outcome)
                            assertEquals(failure.toString(), SiteProbeStage.CONNECT, failure.reached)
                            assertEquals(failure.toString(), SiteProbeIssue.CERTIFICATE, failure.issue)
                        }
                        assertTrue(main.heads.isEmpty() && reserve.heads.isEmpty())
                        assertEquals(listOf(domain), main.requests)
                        assertEquals(listOf(domain), reserve.requests)
                        // Independently exercise the installed guard using the synthetic accounts and
                        // a separate test-only OkHttp instance that trusts the loopback test peer.
                        val accounts = root.getValue("inbounds").jsonArray.map { it.jsonObject }
                            .single { it["listen_port"]?.jsonPrimitive?.intOrNull == app.port }.getValue("users").jsonArray.drop(1)
                        assertEquals(2, accounts.size)
                        for ((i, entry) in accounts.withIndex()) {
                            val login = LocalProxyAccess(
                                app.port, entry.jsonObject.getValue("username").jsonPrimitive.content,
                                entry.jsonObject.getValue("password").jsonPrimitive.content
                            )
                            val client = LocalProxyHttp.via(tls.client(), login).followRedirects(false)
                                .retryOnConnectionFailure(false).callTimeout(8, TimeUnit.SECONDS).build()
                            fun head(host: String) = client.newCall(Request.Builder().url("https://$host/").head().build())
                                .execute().use { it.code }
                            val accepted = withContext(Dispatchers.IO) { head(domain) }
                            assertEquals(if (i == 0) 503 else 204, accepted)
                            val rejected = withContext(Dispatchers.IO) {
                                try {
                                    head(blocked)
                                    false
                                } catch (_: IOException) {
                                    true
                                }
                            }
                            assertTrue(rejected)
                        }
                        delay(500)
                        assertEquals(listOf(domain, domain), main.requests)
                        assertEquals(listOf(domain, domain), reserve.requests)
                        assertEquals(listOf("HEAD / HTTP/1.1"), main.heads)
                        assertEquals(main.heads, reserve.heads)
                        assertTrue("No native status for the control probes", evidence.isNotEmpty())
                        assertTrue("A control call masqueraded as a user flow: $evidence", evidence.all { it })
                    } finally {
                        events.cancelAndJoin()
                        engine.stop()
                        LibboxPlatformRegistry.unregister(platform)
                    }
                }
            }
        }
    }

    @Test fun nativeSocketAgreesWithPacketPreviewForPortsAndTransport() {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val platform = LibboxPlatform(context, null, false)
        val engine = LibboxBoxEngine(
            context,
            object : EngineProcessHost {
                override fun start(mode: RunMode) {
                    check(mode == RunMode.PROXY)
                    LibboxPlatformRegistry.register(platform)
                }
                override fun stop() = LibboxPlatformRegistry.unregister(platform)
            }
        )
        fun rule(id: String, order: Int, transport: String, vararg port: String): RuleNode {
            val conditions = RuleConditions(
                MatchJoin.AND,
                listOf(
                    ConditionBlock(ConditionKind.NETWORK, listOf(transport)),
                    ConditionBlock(ConditionKind.PORT, port.toList()),
                    ConditionBlock(ConditionKind.DOMAIN, listOf("HEALTHY.EXAMPLE.")),
                )
            )
            return RuleNode(
                id, null, true, order, ConditionCodec.project(conditions),
                RouteAction.PROXY, conditions = conditions
            )
        }
        val rules = listOf(
            rule("stream", 0, "tcp", "443", "8443:8445"),
            rule("datagram", 1, "udp", "8446"),
            RuleNode("closed", null, true, 2, RuleMatch(), RouteAction.BLOCK),
        )
        val compiled = RouteCompiler.compile(rules, RoutePlatform.ANDROID)
        assertTrue(compiled.errors.toString(), compiled.isValid)
        val program = BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.ANDROID)
        val host = "healthy.example"
        val ports = listOf(443, 8442, 8443, 8444, 8445, 8446)
        val allowed = listOf(443, 8443, 8444, 8445)
        Peer("main").use { main ->
            val access = LocalProxyAccess.random(ServerSocket(0, 1, loopback).use { it.localPort })
            val config = ConfigAssembler.assemble(
                main.outbound,
                compiled,
                RunMode.PROXY,
                "warn",
                options = AssemblyOptions(userProxy = access),
            )
            assertTrue(config.errors.toString(), config.isValid)
            runBlocking {
                try {
                    engine.start(config.json, RunMode.PROXY, 51L)
                    delay(250)
                    for (port in ports) {
                        val preview = PolicyFlowMatcher.preview(
                            program,
                            PolicySimulationInput(
                                domain = host, network = "tcp", destinationPort = port
                            )
                        )
                        assertEquals(
                            "preview $port", if (port in allowed) PolicyTarget.CurrentExit else PolicyTarget.Block,
                            preview.target?.target
                        )
                        val actual = try {
                            proxyRequest(access, host, port).use { it.getInputStream().read() }
                        } catch (timeout: SocketTimeoutException) {
                            throw timeout
                        } catch (_: Refused) {
                            -1
                        } catch (_: SocketException) {
                            -1
                        } catch (_: EOFException) {
                            -1
                        }
                        assertEquals("native TCP $port", if (port in allowed) 'M'.code else -1, actual)
                    }
                    assertEquals(allowed, main.ports.toList())
                    assertTrue(main.failures.toString(), main.failures.isEmpty())
                } finally {
                    engine.stop()
                    LibboxPlatformRegistry.unregister(platform)
                }
            }
        }
    }

    /**
     * Opt-in, disposable Android Studio emulator only. The operating system consent screen
     * must be accepted in that guest. Limit the TUN to the test app, never use a real uplink.
     */
    @Test fun isolatedGuestVpnSeesTlsSniAndChangesOnlyNewFlows() {
        val manager = prepareGuestVpn()
        verify(RunMode.FULL_VPN)
        runBlocking {
            withTimeout(8_000L) { while (vpnNetwork(manager) != null || VpnRuntime.current() != null) delay(100) }
        }
    }

    private fun verify(mode: RunMode) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "boost-loopback-")
        val platform = LibboxPlatform(context, null, false)
        val host = if (mode == RunMode.FULL_VPN) {
            AndroidEngineProcessHost(context)
        } else {
            object : EngineProcessHost {
                override fun start(mode: RunMode) {
                    check(mode == RunMode.PROXY)
                    LibboxPlatformRegistry.register(platform)
                }
                override fun stop() = LibboxPlatformRegistry.unregister(platform)
            }
        }
        val engine = LibboxBoxEngine(context, host)
        val clients = mutableListOf<Socket>()
        try {
            val tls = LoopbackTls()
            Peer("main").use { main ->
                Peer("reserve", tls, tlsUntilReply = true).use { reserve ->
                    val access = LocalProxyAccess.random(ServerSocket(0, 1, loopback).use { it.localPort })
                    val config = ConfigAssembler.assemble(
                        main.outbound, CompiledRoute(emptyList(), RouteAction.PROXY, emptyList()), mode, "warn",
                        options = AssemblyOptions(
                            userProxy = access,
                            boost = BoostRequest(
                                "folder", FolderBoost(enabled = true), emptyMap(), "main",
                                listOf(main, reserve).map { BoostMember(it.id, it.outbound) }, directory.toString()
                            ),
                        ),
                    )
                    assertTrue(config.errors.toString(), config.isValid)
                    val plan = requireNotNull(config.boost) { config.boostNote.orEmpty() }
                    assertNotNull(plan.automatic)
                    check(plan.prepareAutomaticRoutes())
                    runBlocking {
                        val runtime = BoostRuntime(this, ruleDirectory = directory)
                        val traffic = BoostTrafficWindow()
                        val generation = AtomicLong(1)
                        val diagnostics = CopyOnWriteArrayList<String>()
                        val events = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                            engine.events.collect { signal ->
                                val event = signal.event
                                if (event is EngineEvent.Failed) diagnostics.add("Failed: ${event.cause}")
                                if (event is EngineEvent.ConnectionFeedLost) traffic.interrupt()
                                if (event is EngineEvent.Connections) {
                                    traffic.update(
                                        event.rows.mapNotNull { flow ->
                                            diagnostics.add(
                                                "${flow.dest} ${flow.domain} ${flow.transport} ${flow.inbound} " +
                                                    "${flow.outbound} ${flow.createdAt} ${flow.uplink}/${flow.downlink}"
                                            )
                                            BoostTraffic.userHttps(
                                                flow.id,
                                                BoostTraffic.Route(
                                                    flow.domain ?: flow.destHost, flow.destPort, flow.transport,
                                                    flow.inbound, flow.outbound
                                                ),
                                                flow.createdAt, flow.closedAt, flow.uplink, flow.downlink
                                            )
                                        },
                                        System.currentTimeMillis(), reset = event.reset
                                    )
                                }
                            }
                        }
                        suspend fun expect(message: String, condition: (BoostActivity) -> Boolean) {
                            val result = withTimeoutOrNull(35_000L) { runtime.activity.first(condition) }
                            assertNotNull(
                                "$message, ${runtime.activity.value}, ${diagnostics.takeLast(8)}, " +
                                    "main=${main.requests}, reserve=${reserve.requests}, heads=${main.heads}/${reserve.heads}, " +
                                    "failures=${main.failures}/${reserve.failures}",
                                result
                            )
                        }
                        try {
                            val vpn = mode == RunMode.FULL_VPN
                            // Only this synthetic instance trusts this one leaf. The installed controller
                            // test below must still reject a new self-signed peer with default trust.
                            val root = Json.parseToJsonElement(config.json).jsonObject
                            val trust = buildJsonObject {
                                put("store", "none")
                                put("certificate", tls.pem)
                            }
                            val local = JsonObject(root + ("certificate" to trust)).toString()
                            engine.start(if (vpn) isolateTun(local) else local, mode, 33L)
                            delay(250)
                            assertTrue(diagnostics.toString(), diagnostics.none { it.startsWith("Failed") })
                            val network = if (!vpn) {
                                null
                            } else {
                                awaitGuestSocketRoute(
                                    context.getSystemService(ConnectivityManager::class.java)
                                )
                            }
                            fun request(host: String) = if (network == null) {
                                proxyRequest(access, host)
                            } else {
                                vpnRequest(network, host)
                            }
                            val observer = BoostAccess(
                                ownsSession = { true }, enabled = { true },
                                network = { BoostNetwork("test", "Loopback") },
                                networkRevision = { generation.get() },
                                probe = { candidate, url ->
                                    check(url == "https://$domain/")
                                    engine.probeBoost(candidate.tag, url, 3_000)
                                },
                                select = { _, _ -> error("Expected an automatic path") },
                                traffic = { traffic.sample(System.currentTimeMillis()) },
                            )
                            runtime.attach(33L, plan, observer)
                            expect("No observation") { it.traffic != null }
                            clients += request("healthy.example")
                            expect("No measured reply") { it.traffic?.replied == 1L }
                            assertTrue(runtime.journal.observations.value.isEmpty())
                            repeat(2) { clients += request(domain) }
                            expect("No verdict on reserve") {
                                it.services.values.singleOrNull()?.phase in setOf(BoostPhase.RESERVE, BoostPhase.NO_RESERVE)
                            }
                            assertEquals(
                                runtime.journal.observations.value.toString(), BoostPhase.RESERVE,
                                runtime.activity.value.services.values.single().phase
                            )
                            assertEquals(
                                listOf(BoostOutcome.TIMEOUT, BoostOutcome.REPLY),
                                runtime.journal.observations.value.map { it.outcome }.sortedBy { it == BoostOutcome.REPLY }
                            )
                            assertTrue(main.heads.isEmpty())
                            assertEquals(listOf("HEAD / HTTP/1.1"), reserve.heads)
                            assertTrue((main.ports + reserve.ports).all { it == 443 })
                            assertTrue(runtime.journal.observations.value.single { it.outcome == BoostOutcome.REPLY }.delayMs!! > 0)
                            assertEquals(2L, runtime.activity.value.traffic?.unanswered)
                            // Native file watches intentionally debounce bursts of updates.
                            delay(1_500)
                            request(domain).use { assertEquals('R'.code, it.getInputStream().read()) }
                            request("healthy.example").use { assertEquals('M'.code, it.getInputStream().read()) }
                            assertEquals(listOf(domain, domain), reserve.requests)
                            assertEquals(3, main.requests.count { it == domain }) // Two user flows and the TLS probe.
                            // The proxy observes a handover in place. In the TUN case the
                            // observer is detached during the change, as on a native retry.
                            if (vpn) runtime.detach()
                            generation.incrementAndGet()
                            if (vpn) runtime.attach(34L, plan, observer)
                            expect("Old override survived a network change (detached=$vpn)") {
                                it.services.isEmpty() && it.traffic?.evaluated == 0L
                            }
                            delay(1_500)
                            clients += request(domain)
                            withTimeout(5_000) { while (main.requests.count { it == domain } < 4) delay(50) }
                            assertEquals(listOf(domain, domain), reserve.requests)
                            assertEquals(listOf("HEAD / HTTP/1.1"), reserve.heads)
                            assertTrue(main.failures.toString(), main.failures.isEmpty())
                            assertTrue(reserve.failures.toString(), reserve.failures.isEmpty())
                        } finally {
                            runtime.detach()
                            clients.forEach { it.close() }
                            events.cancelAndJoin()
                            engine.stop()
                            runtime.retireRoutes()?.join()
                        }
                        assertTrue(plan.automatic!!.exits.none { Files.exists(Paths.get(it.file)) })
                    }
                }
            }
        } finally {
            LibboxPlatformRegistry.unregister(platform)
            directory.toFile().deleteRecursively()
        }
    }

    /**
     * No handcrafted status events or altered probe URL. Use the same controller and
     * dashboard as the app. A local peer with an untrusted leaf cannot earn a switch.
     */
    @Test fun controllerAndDashboardObserveRealTunRepliesAndRejectAnUntrustedReserve() {
        val cm = prepareGuestVpn()
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val activity = inst.startActivitySync(
            Intent(context, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "controller-tun-")
        val panel = GuestPanel(inst, GuestGallery.BOOST)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val subscription = AtomicReference<AutoCloseable>()
        val resume = AtomicBoolean(false)
        val nativeStarts = AtomicLong(0)
        val native = LibboxBoxEngine(
            context, AndroidEngineProcessHost(context),
            LocalSubscription { stream, retry, send, disconnected ->
                if (stream == LocalStream.CONNECTIONS && retry && !resume.get()) return@LocalSubscription null
                LibboxStatusClient.open(stream, retry, send, disconnected)?.also {
                    if (stream == LocalStream.CONNECTIONS) subscription.set(it)
                }
            }
        )
        val clients = mutableListOf<Socket>()
        try {
            Peer("main", allowTcp = true).use { main ->
                Peer("reserve", LoopbackTls()).use { reserve ->
                    val guarded = object : BoxEngine by native {
                        override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
                            check(mode == RunMode.FULL_VPN)
                            nativeStarts.incrementAndGet()
                            native.start(isolateTun(compiledJson), mode, intent)
                        }
                    }
                    val members = listOf(main, reserve).map { peer ->
                        Profile(
                            peer.id, if (peer === main) "Германия" else "Нидерланды", 0, 0,
                            ProfileSource.JSON_PASTE, peer.outbound.id, listOf(peer.outbound), null, null
                        )
                    }
                    val group = Group(
                        "lab", "База", members.map { it.id }, autoFailover = true,
                        connection = FolderConnection(boost = FolderBoost(enabled = true))
                    )
                    val home = HomeUiState(
                        profiles = members, groups = listOf(group), activeProfile = members.first(),
                        engineAvailable = true, loading = false
                    )
                    val screen = home.copy(settings = home.settings.copy(selectedFolderId = group.id))
                    val request = BoostRequest(
                        group.id, group.connection.boost, emptyMap(), main.id,
                        listOf(main, reserve).map { BoostMember(it.id, it.outbound) }, directory.toString()
                    )
                    val runtime = BoostRuntime(scope, ruleDirectory = directory)
                    val network = BoostNetwork.identify("test", "Локальный стенд")
                    val available = AtomicBoolean(true)
                    val controller = ConnectionController(
                        guarded,
                        scope,
                        platform = ConnectionPlatform(underlayAvailable = { available.get() }),
                        probes = ConnectionProbes(outboundDialer = AndroidProtectedDialer()),
                        boost = ConnectionBoost(
                            runtime = runtime,
                            enabled = { it == group.id },
                            forProfile = { id -> request.takeIf { id == it.primaryId } },
                            network = { network.takeIf { available.get() } },
                            labels = { plan ->
                                BoostSource(
                                    group.id, request.settings, request.members,
                                    members.associate { it.id to it.name }
                                ).labelsFor(plan)
                            },
                        ),
                    )
                    inst.runOnMainSync {
                        activity.setContent {
                            val snapshot = controller.snapshot.collectAsState().value
                            LerNetTheme {
                                InstrumentAppearance(100, true) {
                                    HomeScreen(
                                        screen.copy(snapshot = snapshot),
                                        {},
                                        HomeNavigation(
                                            HomeLibraryNavigation({}, onOpenConfig = {}),
                                            onOpenSettings = {},
                                            onOpenDiag = {},
                                        ),
                                        HomeReadings({}, boostRuntime = runtime),
                                    )
                                }
                            }
                        }
                    }
                    runBlocking {
                        suspend fun expect(message: String, ready: (BoostActivity) -> Boolean) {
                            val value = withTimeoutOrNull(40_000L) { runtime.activity.first(ready) }
                            assertNotNull(
                                "$message, ${runtime.activity.value}, ${controller.snapshot.value.state}, " +
                                    "${controller.snapshot.value.cause}, " +
                                    "main=${main.requests.size}, reserve=${reserve.requests.size}, " +
                                    "failures=${main.failures}/${reserve.failures}",
                                value
                            )
                        }
                        try {
                            panel.displayed("Boost · при старте")
                            val root = RuleNodeRecord(
                                id = "root", profileId = main.id, parentId = null, enabled = true, sortIndex = 0,
                                action = "proxy", apps = emptyList(), domains = emptyList(), domainSuffixes = emptyList(),
                                ipCidrs = emptyList(), geoip = emptyList()
                            )
                            controller.connect(members.first(), listOf(root), RunMode.FULL_VPN)
                            assertNotEquals(
                                controller.snapshot.value.cause.toString(),
                                ConnectionState.FAILED,
                                controller.snapshot.value.state
                            )
                            expect("No installed plan") { it.traffic != null }
                            withTimeout(15_000L) { controller.snapshot.first { it.state == ConnectionState.CONNECTED } }
                            val vpn = awaitGuestSocketRoute(cm)
                            assertTrue(main.probes.get() > 0L)
                            panel.displayed("Boost · наблюдаем")
                            val pace = InstrumentationRegistry.getArguments().getString("boostSession")
                            if (pace != null) {
                                resume.set(true)
                                observeShortConnections(pace, vpn, runtime, network, panel)
                                assertEquals(1L, nativeStarts.get())
                                assertEquals(runtime.activity.value.traffic?.replied, main.requests.size.toLong())
                                assertTrue(main.failures.toString(), main.failures.isEmpty())
                                assertTrue(reserve.requests.isEmpty())
                                return@runBlocking
                            }
                            // Keep each batch open until the native connection events have crossed
                            // the normal status stream, then close it and verify no double count.
                            repeat(3) { batch ->
                                repeat(if (batch == 1) 39 else 40) {
                                    val link = vpnRequest(vpn, "healthy.example")
                                    clients += link
                                    assertEquals('M'.code, link.getInputStream().read())
                                }
                                expect("Missing replies in batch $batch") { it.traffic?.replied == 40L * (batch + 1) }
                                if (batch == 0) {
                                    // Disconnect only the real local connections RPC. Send another
                                    // request while it is off and keep all 41 sockets open. Recovery
                                    // must read their snapshot without counting the first 40 again.
                                    val dropped = requireNotNull(subscription.get())
                                    dropped.close()
                                    expect("Loss not reported") { it.coverage?.feed == BoostFeedState.RESTORING }
                                    assertTrue(controller.liveFeed.recovering.value)
                                    panel.displayed("Boost · нет данных")
                                    panel.capture("controller-boost-interrupted")
                                    panel.displayed("Boost · нет данных", click = true)
                                    panel.displayed("До перерыва · с ответом 40 из 40")
                                    panel.capture("controller-boost-gap")
                                    val link = vpnRequest(vpn, "healthy.example")
                                    clients += link
                                    assertEquals('M'.code, link.getInputStream().read())
                                    assertEquals(40L, runtime.activity.value.traffic?.evaluated)
                                    assertFalse(controller.snapshot.value.restoringCounters)
                                    assertEquals(vpn, vpnNetwork(cm))
                                    resume.set(true)
                                    expect("Initial snapshot lost or replayed") {
                                        it.coverage?.feed == BoostFeedState.LIVE && it.traffic == BoostTrafficCounts(41, 41)
                                    }
                                    assertNotSame(dropped, subscription.get())
                                    assertFalse(controller.liveFeed.recovering.value)
                                    panel.displayed("С ответом · 41   Без ответа · 0")
                                    panel.capture("controller-boost-resumed")
                                    panel.displayed("Закрыть", click = true)
                                    panel.displayed("Boost · 41/41")
                                    assertEquals(1L, nativeStarts.get())
                                }
                                clients.forEach(Socket::close)
                                clients.clear()
                            }
                            assertEquals(120, main.requests.size)
                            assertTrue(runtime.journal.observations.value.isEmpty())
                            panel.displayed("Boost · 120/120")
                            panel.capture("controller-boost-live")
                            panel.displayed("Boost · 120/120", click = true)
                            panel.displayed("Статистика Boost")
                            panel.displayed("С ответом · 120   Без ответа · 0")
                            panel.capture("controller-boost-report")
                            panel.assertHidden("healthy.example")
                            panel.displayed("Показать домены за 90 с", click = true)
                            panel.displayed("healthy.example")
                            panel.displayed("Германия")
                            panel.displayed("С ответом · 120  Без ответа · 0")
                            panel.capture("controller-boost-recent")
                            panel.displayed("Готово", click = true)
                            panel.displayed("Статистика Boost")
                            panel.assertHidden("healthy.example")
                            assertEquals(120, main.requests.size)
                            assertTrue(runtime.journal.observations.value.isEmpty())
                            // Real controller asks the primary via HTTPS (timeout), then
                            // the reserve via HTTPS (untrusted leaf). Neither may be accepted.
                            repeat(2) { clients += vpnRequest(vpn, domain) }
                            expect("Unverified reserve") { it.services.values.singleOrNull()?.phase == BoostPhase.NO_RESERVE }
                            assertEquals(2L, runtime.activity.value.traffic?.unanswered)
                            val observations = runtime.journal.observations.value
                            assertEquals(2, observations.size)
                            assertEquals(BoostOutcome.TIMEOUT, observations.single { it.profileId == main.id }.outcome)
                            assertEquals(BoostOutcome.ERROR, observations.single { it.profileId == reserve.id }.outcome)
                            assertEquals(BoostIssue.CERTIFICATE, observations.single { it.profileId == reserve.id }.issue)
                            assertTrue(observations.all { it.probeUrl == "https://$domain/" })
                            assertEquals(listOf(domain), reserve.requests)
                            assertTrue(reserve.heads.isEmpty())
                            assertTrue(main.heads.isEmpty())
                            panel.displayed("С ответом · 120   Без ответа · 2")
                            panel.displayed("Истекло время ожидания")
                            panel.revealBelow("Истекло время ожидания", "Сертификат не прошёл проверку")
                            panel.capture("controller-boost-untrusted")
                            panel.displayed("Закрыть", click = true)
                            panel.displayed("Boost · нет резерва")
                            panel.capture("controller-boost-refused")
                            assertEquals(ConnectionState.CONNECTED, controller.snapshot.value.state)
                            assertEquals(main.id, controller.snapshot.value.activeProfileId)
                            assertEquals(vpn, vpnNetwork(cm))
                            available.set(false)
                            controller.onUnderlayLost()
                            panel.displayed("Boost · ждём сеть")
                            panel.capture("controller-boost-waiting")
                            clients.forEach(Socket::close)
                            clients.clear()
                            available.set(true)
                            controller.onUnderlayRestored()
                            expect("Counters survived underlay change") { it.traffic?.evaluated == 0L && it.services.isEmpty() }
                            panel.displayed("Boost · наблюдаем")
                            vpnRequest(vpn, "healthy.example", 8443).use { otherPort ->
                                assertEquals('M'.code, otherPort.getInputStream().read())
                                expect("Non-443 reply missing from coverage") {
                                    it.coverage?.exclusions?.contains(BoostExclusion.OTHER_PORT) == true
                                }
                                assertTrue(8443 in main.ports)
                                assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
                                panel.displayed("Boost · наблюдаем", click = true)
                                panel.displayed("Есть соединения на других портах")
                                panel.capture("controller-boost-filtered")
                                panel.displayed("Закрыть", click = true)
                            }
                            assertEquals(2, runtime.journal.observations.value.size)
                            assertTrue(main.failures.toString(), main.failures.isEmpty())
                            assertTrue(reserve.failures.toString(), reserve.failures.isEmpty())
                        } finally {
                            clients.forEach(Socket::close)
                            controller.disconnect()
                            withTimeout(15_000L) { while (vpnNetwork(cm) != null || VpnRuntime.current() != null) delay(100) }
                            runtime.retireRoutes()?.join()
                        }
                        panel.displayed("Boost · при старте", click = true)
                        assertNull(runtime.activity.value.folderId)
                        panel.displayed("Статистика Boost")
                        panel.displayed("Нет подключения")
                        panel.displayed("Динамика соединений", click = true)
                        panel.displayed("Соединения Boost")
                        panel.displayed("С ответом · 120")
                        panel.displayed("Без ответа · 2")
                        panel.displayed("Минут с данными")
                        panel.capture("controller-boost-history")
                        panel.displayed("Назад", click = true)
                        panel.displayed("Закрыть", click = true)
                        panel.displayed("Boost · при старте")
                        assertNull(vpnNetwork(cm))
                        assertEquals(1L, nativeStarts.get())
                    }
                }
            }
        } finally {
            clients.forEach(Socket::close)
            scope.cancel()
            runBlocking { native.stop() }
            inst.runOnMainSync { activity.finish() }
            directory.toFile().deleteRecursively()
        }
    }

    /** Opt-in, guest only. Close each connection as soon as the reply arrives. No clock substitution. */
    private suspend fun observeShortConnections(
        pace: String,
        vpn: Network,
        runtime: BoostRuntime,
        network: BoostNetwork,
        panel: GuestPanel,
    ) {
        require(pace == "short" || pace == "two-hours")
        val extended = pace == "two-hours"
        val count = if (extended) 120 else 12
        val step = if (extended) 60_000L else 2_000L
        val inst = InstrumentationRegistry.getInstrumentation()
        val start = SystemClock.elapsedRealtime()
        fun elapsed() = SystemClock.elapsedRealtime() - start
        fun today() = with(runtime.history.record.value) {
            BoostTimeline.build(periods, "lab", network.id, BoostRange.DAY, System.currentTimeMillis(), minutes)
        }
        fun report(index: Int) {
            val total = today().total
            val elapsedMs = elapsed()
            val probes = runtime.journal.observations.value.size
            val tick = "$index,$elapsedMs,${total.evaluated},${total.replied},$probes"
            inst.sendStatus(2, Bundle().apply { putString("boostTick", tick) })
        }
        repeat(count) { index ->
            delay(step * index - elapsed())
            if (extended) check(elapsed() < step * (index + 1)) { "Missed interval $index" }
            vpnRequest(vpn, "healthy.example").use { link ->
                assertEquals('M'.code, link.getInputStream().read())
            }
            val sent = index + 1L
            val expected = BoostTrafficCounts(sent, sent)
            val counted = withTimeoutOrNull(12_000) {
                runtime.activity.first { it.traffic == expected }
                runtime.history.record.first { today().total == expected }
            }
            report(index + 1)
            assertNotNull("Missing reply $sent on the short connection", counted)
            assertTrue(runtime.journal.observations.value.isEmpty())
        }
        delay(step * count - elapsed())
        val result = today()
        report(0)
        val expected = BoostTrafficCounts(count.toLong(), count.toLong())
        assertEquals(expected, runtime.activity.value.traffic)
        assertEquals(expected, result.total)
        assertTrue(result.observedMinutes >= if (extended) 120 else 1)
        assertTrue(runtime.journal.observations.value.isEmpty())
        panel.displayed("Boost · $count/$count")
        panel.capture("boost-session-live")
        panel.displayed("Boost · $count/$count", click = true)
        panel.displayed("Статистика Boost")
        panel.displayed("С ответом · $count   Без ответа · 0")
        panel.capture("boost-session-report")
        panel.displayed("Динамика соединений", click = true)
        panel.displayed("Соединения Boost")
        panel.displayed("24 часа", click = true)
        panel.displayed("С ответом · $count")
        panel.displayed("Без ответа · 0")
        panel.displayed("Минут с данными")
        panel.capture("boost-session-history")
        // Touch the middle of the last column. A two-hour series covers parts of three
        // rolling hourly bins. Compare to the selected bin, not to the total of 120.
        val columns = result.bars.size
        panel.tap("Соединения по времени", fractionX = (columns - 0.5f) / columns)
        panel.displayed("Снимок на")
        val bar = panel.visibleText("С ответом · ")
        val shown = requireNotNull(Regex("""С ответом · (\d+)""").find(bar)).groupValues[1].toInt()
        if (extended) assertTrue(shown in 1 until count) else assertEquals(count, shown)
        panel.displayed("По минутам", click = true)
        val heading = panel.visibleText("За интервал с ответом").trim().replace(Regex("""\s+"""), " ")
        assertEquals("За интервал с ответом · $shown Без ответа · 0", heading)
        panel.displayed("Показать выходы", click = true)
        panel.displayed("Выходы показаны")
        panel.displayed("Германия")
        panel.capture("boost-session-minutes")
        panel.displayed("К графику", click = true)
        panel.displayed("Снимок на")
        assertEquals(bar, panel.visibleText("С ответом · "))
    }

    private fun clientHello(host: String): ByteArray {
        val ssl = SSLContext.getDefault().createSSLEngine(host, 443)
        ssl.useClientMode = true
        ssl.sslParameters = ssl.sslParameters.apply { serverNames = listOf(SNIHostName(host)) }
        val buffer = ByteBuffer.allocate(65536)
        ssl.beginHandshake()
        val result = ssl.wrap(ByteBuffer.allocate(0), buffer)
        check(result.bytesProduced() > 0)
        return buffer.array().copyOf(result.bytesProduced())
    }

    private fun vpnRequest(network: Network, host: String, port: Int = 443): Socket {
        val socket = network.socketFactory.createSocket()
        try {
            socket.soTimeout = 5_000
            val destination = if (host == domain) "192.0.2.33" else "192.0.2.44"
            socket.connect(InetSocketAddress(InetAddress.getByName(destination), port), 5_000)
            socket.getOutputStream().write(clientHello(host))
            return socket
        } catch (e: Throwable) {
            socket.close()
            throw e
        }
    }

    private class Refused : IOException()

    private fun proxyRequest(access: LocalProxyAccess, host: String, port: Int = 443): Socket {
        val socket = Socket(loopback, access.port)
        try {
            socket.soTimeout = 5_000
            val out = DataOutputStream(socket.getOutputStream())
            val input = DataInputStream(socket.getInputStream())
            out.write(byteArrayOf(5, 1, 2))
            check(input.readUnsignedShort() == 0x0502)
            out.writeByte(1)
            listOf(access.username, access.password).forEach {
                out.writeByte(it.length)
                out.writeBytes(it)
            }
            check(input.readUnsignedShort() == 0x0100)
            out.write(byteArrayOf(5, 1, 0, 3))
            out.writeByte(host.length)
            out.writeBytes(host)
            out.writeShort(port)
            check(input.readUnsignedByte() == 5)
            if (input.readUnsignedByte() != 0) throw Refused()
            input.readByte()
            val length = when (input.readUnsignedByte()) {
                1 -> 4
                3 -> input.readUnsignedByte()
                4 -> 16
                else -> error("SOCKS address")
            }
            input.readFully(ByteArray(length + 2))
            out.write(clientHello(host))
            return socket
        } catch (e: Throwable) {
            socket.close()
            throw e
        }
    }

    private inner class Peer(
        val id: String,
        private val tls: LoopbackTls? = null,
        private val allowTcp: Boolean = false,
        private val tlsUntilReply: Boolean = false,
        private val rejectHealthCheck: Boolean = false,
        private val rescue: GuestReserve? = null,
    ) : Closeable {
        val probes = AtomicLong(0)
        val healthChecks = AtomicLong(0)
        private val server = ServerSocket(0, 8, loopback)
        private val sockets = CopyOnWriteArrayList<Socket>()
        val requests = CopyOnWriteArrayList<String>()
        val ports = CopyOnWriteArrayList<Int>()
        val heads = CopyOnWriteArrayList<String>()
        val failures = CopyOnWriteArrayList<String>()
        val outbound = NormalizedOutbound(
            id, "vpn", "socks",
            """{"type":"socks","tag":"vpn","server":"127.0.0.1","server_port":${server.localPort},"version":"5"}"""
        )

        private val worker = thread(isDaemon = true, name = "test-peer-$id") {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                sockets += socket
                try {
                    receive(socket)
                } catch (failure: Exception) {
                    if (!server.isClosed) {
                        val line = failure.stackTrace.firstOrNull { it.className == javaClass.name }?.lineNumber
                        failures += "${failure.javaClass.simpleName} during SOCKS at $line: ${failure.message}"
                    }
                    socket.close()
                }
            }
        }

        private fun receive(socket: Socket) {
            socket.soTimeout = 5_000
            val input = DataInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val version = input.read()
            if (version == -1 && allowTcp) {
                probes.incrementAndGet()
                socket.close()
                return
            }
            check(version == 5) { "Unexpected protocol version $version" }
            input.readFully(ByteArray(input.readUnsignedByte()))
            output.write(byteArrayOf(5, 0))
            val host = when (input.readInt()) {
                0x05010003 -> String(ByteArray(input.readUnsignedByte()).also(input::readFully), Charsets.US_ASCII)
                0x05010001 -> when (InetAddress.getByAddress(ByteArray(4).also(input::readFully)).hostAddress) {
                    "192.0.2.33" -> domain
                    "192.0.2.44" -> "healthy.example"
                    else -> error("Unexpected test address")
                }
                else -> error("Unexpected test target")
            }
            val port = input.readUnsignedShort()
            if (rejectHealthCheck && (host == GUEST_HEALTH_HOST || host == domain) && port == 8444) {
                // Refuse the internal health target. Both real user streams must still use the primary.
                healthChecks.incrementAndGet()
                output.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
                socket.close()
                return
            }
            check(host == domain || host == "healthy.example") { "Unexpected host" }
            output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 4, 0))
            if (rescue != null && host == rescue.host && port == 8444) {
                healthChecks.incrementAndGet()
                rescue.answer(socket)
                return
            }
            ports += port
            check(port == 443 || port in 8442..8446) { "Unexpected port $port" }
            // Once the probe has succeeded the ordinary test socket expects the one-byte exit marker.
            if (tls != null && (!tlsUntilReply || heads.isEmpty())) {
                requests += host
                try {
                    tls.answer(socket, if (id == "main") 503 else 204) { request ->
                        heads += request
                        Thread.sleep(if (tlsUntilReply) 24 else 1_400) // Site checks span a native status tick.
                    }
                } catch (_: IOException) {
                    socket.close()
                }
                return
            }
            check(input.readUnsignedByte() == 22) { "Expected ClientHello" }
            requests += host
            if (id == "reserve" || host != domain) output.write(id.first().uppercaseChar().code)
        }
        override fun close() {
            server.close()
            worker.join(1_000)
            sockets.forEach { it.close() }
        }
    }
}
