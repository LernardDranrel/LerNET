package app.lernet.engine

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.BuildConfig
import app.lernet.config.model.ProfileSource
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.expert.ExpertNativeAck
import app.lernet.engine.expert.ExpertNativeBridge
import app.lernet.engine.expert.ExpertNativeSession
import app.lernet.engine.expert.NativeExitCommands
import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertBackendEvent
import app.lernet.engine.policy.ExpertExitCommand
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertFolderIndex
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertNativeStatusEvidence
import app.lernet.engine.policy.ExpertPolicyPersistence
import app.lernet.engine.policy.ExpertProbeResult
import app.lernet.engine.policy.ExpertRuntimeBackend
import app.lernet.engine.policy.ExpertRuntimeController
import app.lernet.engine.policy.ExpertRuntimeTiming
import app.lernet.engine.policy.ExpertTunnelAck
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyAssemblyOptions
import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.policy.directNetworkFacts
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.DestinationRedirect
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.LerNetVpnService
import app.lernet.vpn.LibboxNative
import app.lernet.vpn.LibboxPlatform
import app.lernet.vpn.LibboxPlatformRegistry
import app.lernet.vpn.VpnRuntime
import app.lernet.vpn.expert.AndroidExpertEnvironment
import app.lernet.vpn.expert.AndroidVpnUse
import app.lernet.vpn.expert.ExpertVpnSession
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Real Expert ingress, foreground service, lease, Android TUN, two immutable generations and
 * local SOCKS peers. The fixture narrows the VPN to the preview UID and rejects all other paths.
 * Run on the explicitly named disposable AVD only, with the normal VPN consent already granted.
 */
class ExpertLoopbackTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val tls by lazy { LoopbackTls() }
    private val healthUrl = "https://127.0.0.1:1/status"
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val destination = InetAddress.getByName("192.0.2.44")

    @Test fun failedExpertStartRestoresSimpleThenTheSameExpertTunCanChangeExit() {
        val manager = prepareGuestVpn()
        check(!ExpertVpnSession.isOwned)
        Peer("a", allowReachabilityProbe = true).use { first ->
            Peer("b").use { second ->
                val library = TransferBundle(
                    scope = "all", selectedProfileId = first.id, profiles = listOf(first.profile, second.profile),
                    groups = emptyList(), rules = emptyList()
                )
                second.refuse = true
                val trial = GuestExpertHandover(
                    manager,
                    PolicyWorkspace(legacy = library, saved = policy(library, first.id, 41, null)),
                    PolicyWorkspace(legacy = library, saved = policy(library, second.id, 42, 9443)),
                    healthUrl,
                    simpleTrust = ::trustTestLeaf,
                    open = { ingress ->
                        check("HEAD /status HTTP/1.1" in first.checks) { first.checks.toString() }
                        first.refuse = true
                        val service = VpnRuntime.current() as LerNetVpnService
                        val platform = LibboxPlatform(context, service, tunRequired = true, captureAllApplications = false)
                        ExpertNativeBridge().create(restrict(ingress), platform)
                    },
                    exchange = { network, peer, attempt ->
                        socket(network, 8443).use { roundTrip(it, peer, attempt) }
                    }
                )
                runBlocking { trial.exercise() }
                assertEquals(listOf(8443, 8443, 8443), first.ports.toList())
                assertEquals(listOf(9443), second.ports.toList())
                assertTrue(first.failures.toString(), first.failures.isEmpty())
                assertTrue(second.failures.toString(), second.failures.isEmpty())
            }
        }
    }

    @Test fun changingAProtectedExitKeepsTunAndExistingFlowWhileNewFlowsUseTheNewPort() = inGuest(folder = false) {
        val after = plan(library, second.id, 22, 9443)
        assertEquals(before.ingressJson, after.ingressJson)
        val tagA = before.exits.single().tag
        val tagB = after.exits.single().tag
        socket(network, 8443).use { kept ->
            roundTrip(kept, 'a', 1)
            assertEquals(listOf(8443), first.ports.toList())
            assertHealth(session, old, tagA, first)
            assertTrue(runCatching { session.sleepExit(old, tagA) }.isFailure)
            assertTrue(runCatching { session.apply(old, 22, "{", after.exitManifestJson) }.isFailure)
            assertSession(session, old)
            roundTrip(kept, 'a', 2)
            val current = session.apply(old, 22, trustTestLeaf(after), after.exitManifestJson)
            assertEquals(old.copy(revision = 22), current)
            assertEquals(network, vpn())
            assertEquals(lease, ExpertVpnSession.identity)
            assertTrue(runCatching { session.apply(old, 23, before.policyJson, before.exitManifestJson) }.isFailure)
            assertTrue(runCatching { session.sleepExit(old, tagB) }.isFailure)
            assertSession(session, current)
            socket(network, 8443).use { fresh ->
                roundTrip(fresh, 'b', 3)
                val retiring = requireNotNull(exit(session, tagA))
                assertEquals(1, ExpertNativeStatusEvidence.drainingFlows(retiring, retiring.getValue("active_flows").jsonPrimitive.int))
                roundTrip(kept, 'a', 4)
                assertEquals(listOf(9443), second.ports.toList())
                assertHealth(session, current, tagB, second)
                await {
                    val flows = status(session)["flows"]?.jsonArray.orEmpty().map { it.jsonObject }
                    val observed = flows.map { it["outbound"]?.jsonPrimitive?.content to it["revision"]?.jsonPrimitive?.longOrNull }
                    true.takeIf { observed.contains(tagA to 21L) && observed.contains(tagB to 22L) }
                }
            }
            val denied = try {
                socket(network, 8444).use {
                    it.getOutputStream().write(1)
                    it.getInputStream().read() == -1
                }
            } catch (timeout: SocketTimeoutException) {
                throw timeout
            } catch (_: IOException) {
                true
            }
            assertTrue("An unlisted port must be rejected", denied)
            assertEquals(listOf(8443), first.ports.toList())
            assertEquals(listOf(9443), second.ports.toList())
            await {
                val row = exit(session, tagB)
                true.takeIf { row != null && (row["active_flows"]?.jsonPrimitive?.int ?: 0) == 0 }
            }
            fun rows() = status(session)["flows"]?.jsonArray.orEmpty().map { it.jsonObject }
            fun idOf(tag: String, closed: Boolean) = rows().firstOrNull {
                it["outbound"]?.jsonPrimitive?.content == tag && it["closed"]?.jsonPrimitive?.booleanOrNull == closed
            }?.get("id")?.jsonPrimitive?.longOrNull
            val finished = await { idOf(tagB, true) }
            val live = requireNotNull(idOf(tagA, false))
            assertTrue(runCatching { session.clearHistory(old, listOf(finished)) }.isFailure)
            assertTrue(runCatching { session.clearHistory(current, listOf(finished, live)) }.isFailure)
            assertEquals(finished, idOf(tagB, true))
            session.clearHistory(current, listOf(finished))
            assertTrue(rows().none { it["id"]?.jsonPrimitive?.longOrNull == finished })
            assertEquals(live, idOf(tagA, false))
            assertSession(session, current)
            session.sleepExit(current, tagB)
            await { true.takeIf { exit(session, tagB)?.get("phase")?.jsonPrimitive?.content == "sleeping" } }
            session.wakeExit(current, tagB)
            socket(network, 8443).use { awake -> roundTrip(awake, 'b', 5) }
            roundTrip(kept, 'a', 6)
            assertEquals(listOf(9443, 9443), second.ports.toList())
            assertSession(session, current)
        }
    }

    @Test fun repeatedControllerSleepAndWakeReachTheSameRealGuestExit() = inGuest(folder = false) {
        val link = before.exits.single()
        val key = link.key
        val owner = ExpertTunnelAck(TunIdentity(old.instanceId, "${old.interfaceId}:${lease.instanceId}"), old.revision)
        val adapter = NativeExitCommands(session, old, owner.identity, before.exitTags)
        val applied = policy(library, first.id, old.revision, null)
        val backend = object : ExpertRuntimeBackend {
            override val capabilities = ExpertNativeBridge().capabilities
            override suspend fun start(program: PolicyProgram): ExpertTunnelAck {
                check(program.revision == owner.revision)
                return owner
            }
            override suspend fun apply(program: PolicyProgram, expected: TunIdentity): ExpertTunnelAck = error("No hot apply")
            override suspend fun stop(expected: TunIdentity?) {
                check(expected == owner.identity)
            }
            override suspend fun wakeExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy) =
                adapter.wake(key, command)
            override suspend fun sleepExit(key: ExpertExitKey, command: ExpertExitCommand) {
                try {
                    adapter.sleep(key, command)
                } catch (problem: Exception) {
                    throw AssertionError(
                        "Guest could not sleep exit on command ${command.order}, native status ${exit(session, link.tag)}",
                        problem
                    )
                }
            }
            override suspend fun probeExit(key: ExpertExitKey, timeoutMs: Long, expected: ExpertTunnelAck): ExpertProbeResult =
                error("No duplicate probe")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runtime = ExpertRuntimeController(
            applied,
            PolicyMigration.inventory(library),
            RoutePlatform.ANDROID,
            backend,
            ExpertPolicyPersistence { _, _ -> error("No writes") },
            scope,
            timing = ExpertRuntimeTiming(maintenanceIntervalMs = null),
        )
        fun checkPhase(phase: String) {
            await {
                val status = exit(session, link.tag)
                status?.takeIf {
                    it["phase"]?.jsonPrimitive?.content == phase && it["active_flows"]?.jsonPrimitive?.intOrNull == 0
                }
            }
        }
        try {
            runBlocking {
                runtime.handle(ExpertIntent.Start)
                assertEquals(owner.identity, runtime.state.value.tun)
                checkPhase("sleeping")
                runtime.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.SLEEPING)))
                // A background HTTPS check can still be active after the user's
                // last socket closes. Explicit sleep should retire that probe.
                repeat(4) { cycle ->
                    // Reach the same cancellation boundary on each cycle. Without the
                    // barrier a later probe may be cut off halfway through SOCKS setup.
                    val checking = CountDownLatch(1)
                    val cancelled = CountDownLatch(1)
                    first.cancelled = cancelled
                    check(first.holdFirstCheck.compareAndSet(null, checking))
                    runtime.handle(ExpertIntent.WakeExit(key), runtime.state.value.editorVersion)
                    assertEquals(
                        "wake cycle $cycle, ${runtime.state.value.reasons.lastOrNull()?.message}",
                        ExitPhase.READY, runtime.state.value.exits.single().phase
                    )
                    checkPhase("ready")
                    socket(network, 8443).use { flow ->
                        roundTrip(flow, 'a', 20 + cycle)
                        assertTrue("No native probe on cycle $cycle", checking.await(5, TimeUnit.SECONDS))
                    }
                    checkPhase("ready")
                    runtime.handle(ExpertIntent.SleepExit(key), runtime.state.value.editorVersion)
                    assertEquals(
                        "sleep cycle $cycle, ${runtime.state.value.reasons.lastOrNull()?.message}, ${exit(session, link.tag)}",
                        ExitPhase.SLEEPING, runtime.state.value.exits.single().phase
                    )
                    checkPhase("sleeping")
                    assertTrue("Probe still held on cycle $cycle", cancelled.await(5, TimeUnit.SECONDS))
                    assertSession(session, old)
                    assertEquals(network, vpn())
                }
                assertTrue(runCatching { adapter.wake(key, ExpertExitCommand(owner, 1)) }.isFailure)
                assertTrue(
                    runCatching {
                        adapter.wake(key, ExpertExitCommand(owner.copy(revision = old.revision + 1), 100))
                    }.isFailure
                )
                checkPhase("sleeping")
                runtime.handle(ExpertIntent.Stop)
            }
        } finally {
            scope.cancel()
        }
        assertEquals(List(4) { 8443 }, first.ports.toList())
        assertTrue(second.ports.isEmpty())
    }

    @Test fun unavailableFolderMemberIsRetriedBeforeNewFlowsUseTheVerifiedBackup() = inGuest(folder = true) {
        val bindings = ExpertFolderIndex(before)
        val gate = before.folders.single()
        fun selected() = bindings.selected(status(session))[gate.tag]
        assertNull(selected())
        // Keep the preferred response back until the other TLS request is in flight.
        // Winning a race must not make a healthy reserve unusable for the cooldown.
        val backupPending = CountDownLatch(1)
        first.waitForOther = backupPending
        second.holdFirstCheck.set(backupPending)
        socket(network, 8443).use { roundTrip(it, 'a', 1) }
        assertEquals("a", selected()?.profileId)
        assertTrue(first.checks.isNotEmpty())
        assertTrue(second.cancelled.await(5, TimeUnit.SECONDS))
        assertTrue(second.checks.isEmpty())
        val original = status(session)["instance_id"]
        // A 503 is an answer from the site. The link still carries traffic.
        first.healthStatus = 503
        await { true.takeIf { first.rejections.size >= 2 } }
        assertEquals("a", selected()?.profileId)
        socket(network, 8443).use { roundTrip(it, 'a', 2) }
        // Refuse the inner control connection. Wait for the configured threshold and recovery attempt.
        first.refuse = true
        await { true.takeIf { first.refusals.size >= 3 } }
        try {
            socket(network, 8443).use { roundTrip(it, 'b', 3) }
        } catch (failure: Exception) {
            throw AssertionError(
                "After a cancelled reserve probe, first refusals=${first.refusals.size}, " +
                    "reserve checks=${second.checks.size}, " +
                    "selected=${selected()?.profileId}, failures=${first.failures}/${second.failures}",
                failure,
            )
        }
        val fallback = requireNotNull(selected())
        assertEquals("b", fallback.profileId)
        assertEquals("work", fallback.folderId)
        assertTrue(second.checks.isNotEmpty())
        assertEquals(original, status(session)["instance_id"])
        assertSession(session, old)
        assertEquals(network, vpn())
        // Becoming reachable again is not a request to interrupt a working replacement.
        first.refuse = false
        first.healthStatus = 204
        val replies = second.checks.size
        await { true.takeIf { second.checks.size > replies } }
        socket(network, 8443).use { roundTrip(it, 'b', 4) }
        assertEquals(fallback, selected())
        assertEquals(listOf(8443, 8443), first.ports.toList())
        assertEquals(listOf(8443, 8443), second.ports.toList())
        assertEquals(lease, ExpertVpnSession.identity)
    }

    private inner class Guest(
        val first: Peer,
        val second: Peer,
        val library: TransferBundle,
        val session: ExpertNativeSession,
        val network: Network,
        val before: PolicyAssembledConfig,
        val old: ExpertNativeAck,
        val lease: TunIdentity,
    )

    private fun inGuest(folder: Boolean, run: Guest.() -> Unit) {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedTun") == "LerNetReview33")
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.SUPPORTED_ABIS.first() == "x86_64")
        check(VpnService.prepare(context) == null)
        check(VpnRuntime.current() == null && vpn() == null && !ExpertVpnSession.isOwned)
        val bridge = ExpertNativeBridge()
        check(bridge.capabilities.preservesTun && bridge.capabilities.atomicRules)
        val fault = AtomicReference<String?>()
        Peer("a").use { first ->
            Peer("b").use { second ->
                val groups = if (folder) {
                    listOf(TransferGroup("work", "Work", listOf(first.id, second.id), autoSwap = true))
                } else {
                    emptyList()
                }
                val library = TransferBundle(
                    scope = "all", groups = groups,
                    profiles = listOf(first.profile, second.profile), rules = emptyList()
                )
                val before = plan(library, first.id, 21, null)
                val token = ExpertVpnSession.reserve { _, message -> fault.set(message) }
                var active: ExpertNativeSession? = null
                try {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, LerNetVpnService::class.java).setAction(ExpertVpnSession.ACTION_START)
                            .putExtra(ExpertVpnSession.EXTRA_GENERATION, token.generation)
                    )
                    runBlocking { withTimeout(12_000) { LibboxPlatformRegistry.await() } }
                    val service = VpnRuntime.current() as LerNetVpnService
                    check(service.ownsExpert(token))
                    val root = context.filesDir.resolve("libbox").apply { mkdirs() }
                    LibboxNative.bootstrap(
                        context, root.absolutePath, root.resolve("working").apply { mkdirs() }.absolutePath,
                        root.resolve("temp").apply { mkdirs() }.absolutePath
                    )
                    // Production Expert admits the entire device. The guest fixture uses our package only.
                    val platform = LibboxPlatform(context, service, tunRequired = true, captureAllApplications = false)
                    val session = bridge.create(restrict(before.ingressJson), platform).also { active = it }
                    val old = session.start(21, trustTestLeaf(before), before.exitManifestJson)
                    assertEquals(21L, old.revision)
                    val lease = requireNotNull(ExpertVpnSession.identity)
                    val network = runBlocking {
                        awaitGuestSocketRoute(context.getSystemService(ConnectivityManager::class.java))
                    }
                    assertInterfaceOwnership(platform, network)
                    run(Guest(first, second, library, session, network, before, old, lease))
                    assertNull(fault.get())
                    checkGuestTunnel(context.getSystemService(ConnectivityManager::class.java), network)
                    assertEquals(lease, ExpertVpnSession.identity)
                    assertTrue(first.failures.toString(), first.failures.isEmpty())
                    assertTrue(second.failures.toString(), second.failures.isEmpty())
                } finally {
                    try {
                        active?.close()
                    } finally {
                        InstrumentationRegistry.getInstrumentation().runOnMainSync {
                            val service = VpnRuntime.current() as? LerNetVpnService
                            if (service?.ownsExpert(token) == true) service.stopExpert(token)
                            check(ExpertVpnSession.serviceCloseConfirmed(token))
                            check(ExpertVpnSession.release(token))
                        }
                        await { true.takeIf { vpn() == null && VpnRuntime.current() == null && !ExpertVpnSession.isOwned } }
                        val released = AndroidExpertEnvironment(context)
                        await { true.takeIf { released.inspect().vpn == AndroidVpnUse.AVAILABLE } }
                    }
                }
            }
        }
    }

    private fun assertInterfaceOwnership(platform: LibboxPlatform, network: Network) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val inspector = AndroidExpertEnvironment(context)
        await { true.takeIf { inspector.inspect().vpn == AndroidVpnUse.LERNET } }
        val tunnel = requireNotNull(manager.getLinkProperties(network)?.interfaceName)
        val physical = await {
            DefaultNetworkMonitor.underlyingNetwork()?.let { manager.getLinkProperties(it)?.interfaceName }
        }
        val interfaces = platform.getInterfaces()
        val visible = buildList { while (interfaces.hasNext()) add(interfaces.next().name) }
        assertTrue("The physical network must remain visible during TUN ownership", physical in visible)
        assertFalse("The engine must never see its own TUN as a physical exit", tunnel in visible)
        assertEquals(visible.distinct(), visible)
    }

    private fun policy(library: TransferBundle, id: String, revision: Long, port: Int?): NetworkPolicy {
        val folder = library.groups.firstOrNull()
        val target = folder?.let { PolicyTarget.Folder(it.id, routeScope = null) } ?: PolicyTarget.Profile(id)
        val branch = PolicyNode(
            "service",
            conditions = RuleConditions(
                MatchJoin.AND,
                listOf(
                    ConditionBlock(ConditionKind.NETWORK, listOf("tcp")),
                    ConditionBlock(ConditionKind.PORT, listOf("8443")),
                )
            ),
            target = target, protected = true, redirect = port?.let { DestinationRedirect(port = it) }
        )
        return NetworkPolicy(
            revision = revision,
            device = PolicyTree(PolicyScope.Device, listOf(branch), PolicyTarget.Block),
            profilePolicies = if (folder == null) listOf(ProfileExitPolicy(id, ExitLifecyclePolicy(coldStart = true))) else emptyList(),
            folderPolicies = if (folder == null) {
                emptyList()
            } else {
                listOf(
                    FolderPolicy(
                        folder.id, preferredProfileId = id,
                        autoSwap = true, lifecycle = ExitLifecyclePolicy(coldStart = true)
                    )
                )
            },
            health = if (folder == null) PolicyHealthSettings(60_000, 60_000) else PolicyHealthSettings(1_000, 1_000, 3_000, 2)
        )
    }

    private fun plan(library: TransferBundle, id: String, revision: Long, port: Int?): PolicyAssembledConfig {
        val policy = policy(library, id, revision, port)
        return PolicyConfigAssembler.assemble(
            PolicyWorkspace(legacy = library, saved = policy),
            EnginePlatform.ANDROID,
            PolicyAssemblyOptions(probeUrl = healthUrl),
        ).also {
            check(it.isValid) { it.errors.toString() }
            val route = Json.parseToJsonElement(it.policyJson).jsonObject.getValue("route").jsonObject
            check(route.getValue("rules").jsonArray.none { rule -> rule.jsonObject["outbound"] == JsonPrimitive("direct") })
            if (library.groups.isEmpty()) {
                check(it.exits.single().profileId == id)
            } else {
                check(it.folders.single().candidateTags.size == 2)
            }
        }
    }

    private fun trustTestLeaf(plan: PolicyAssembledConfig): String = trustTestLeaf(plan.policyJson)

    private fun trustTestLeaf(json: String): String {
        val root = Json.parseToJsonElement(json).jsonObject
        val trust = buildJsonObject {
            put("store", "none")
            put("certificate", tls.pem)
        }
        return JsonObject(root + ("certificate" to trust)).toString()
    }

    private fun assertHealth(session: ExpertNativeSession, ack: ExpertNativeAck, tag: String, peer: Peer) {
        val initial = peer.checks.size
        val result = Json.parseToJsonElement(session.probeExit(ack, tag, healthUrl, 8_000)).jsonObject
        assertTrue("$result ${peer.failures}", (result["https_latency_ms"]?.jsonPrimitive?.longOrNull ?: 0L) > 0L)
        assertTrue(peer.checks.size > initial)
        assertTrue(peer.checks.all { it == "GET /status HTTP/1.1" })
    }

    private fun restrict(json: String): String {
        val root = Json.parseToJsonElement(json).jsonObject
        val tun = root.getValue("inbounds").jsonArray.single().jsonObject
        val restricted = JsonObject(tun + ("include_package" to JsonArray(listOf(JsonPrimitive(BuildConfig.APPLICATION_ID)))))
        return JsonObject(root + ("inbounds" to JsonArray(listOf(restricted)))).toString()
    }

    @Suppress("DEPRECATION")
    private fun vpn(): Network? {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.allNetworks.firstOrNull {
            manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }

    private fun status(session: ExpertNativeSession) = Json.parseToJsonElement(session.status()).jsonObject
    private fun exit(session: ExpertNativeSession, tag: String) = status(session)["exits"]?.jsonArray.orEmpty()
        .map { it.jsonObject }.firstOrNull { it["tag"] == JsonPrimitive(tag) }

    private fun assertSession(session: ExpertNativeSession, ack: ExpertNativeAck) {
        val state = status(session)
        assertEquals(JsonPrimitive(true), state["running"])
        assertEquals(JsonPrimitive(ack.revision), state["revision"])
        assertEquals(JsonPrimitive(ack.instanceId), state["instance_id"])
        assertEquals(JsonPrimitive(ack.interfaceId), state["interface_id"])
        val facts = requireNotNull(directNetworkFacts(state, System.currentTimeMillis()))
        assertEquals("platform_underlay_addresses", facts.source)
        if (facts.interfaceName != null) {
            requireNotNull(facts.sourceIpv4)
            requireNotNull(facts.sourceIpv6)
            fun verify(assigned: Boolean?, status: DirectFamilyAvailability) {
                val expected = if (assigned == true) {
                    DirectFamilyAvailability.UNKNOWN
                } else {
                    DirectFamilyAvailability.UNAVAILABLE
                }
                assertEquals(expected, status)
            }
            verify(facts.sourceIpv4, facts.ipv4)
            verify(facts.sourceIpv6, facts.ipv6)
        }
    }

    private fun <T : Any> await(read: () -> T?): T {
        val end = System.nanoTime() + 10_000_000_000L
        do {
            read()?.let { return it }
            Thread.sleep(100)
        } while (System.nanoTime() < end)
        throw AssertionError("Native state did not converge within 10 seconds")
    }

    private fun socket(network: Network, port: Int): Socket {
        check(network == vpn())
        val socket = network.socketFactory.createSocket()
        return try {
            socket.soTimeout = 8_000
            socket.connect(InetSocketAddress(destination, port), 5_000)
            socket
        } catch (failure: Throwable) {
            socket.close()
            throw failure
        }
    }

    private fun roundTrip(socket: Socket, peer: Char, value: Int) {
        socket.getOutputStream().write(value)
        val input = DataInputStream(socket.getInputStream())
        assertEquals(peer.code, input.readUnsignedByte())
        assertEquals(value, input.readUnsignedByte())
    }

    /** The fixture replies with its own marker and the byte received. It never dials the target. */
    private inner class Peer(val id: String, private val allowReachabilityProbe: Boolean = false) : Closeable {
        private val server = ServerSocket(0, 8, loopback)
        private val sockets = CopyOnWriteArrayList<Socket>()
        val ports = CopyOnWriteArrayList<Int>()
        val checks = CopyOnWriteArrayList<String>()
        val refusals = CopyOnWriteArrayList<Long>()
        val rejections = CopyOnWriteArrayList<String>()

        @Volatile var waitForOther: CountDownLatch? = null
        val holdFirstCheck = AtomicReference<CountDownLatch?>()

        @Volatile var cancelled = CountDownLatch(1)

        @Volatile var healthStatus = 204

        @Volatile var refuse = false
        val failures = CopyOnWriteArrayList<String>()
        val profile = TransferProfile(
            id, id, ProfileSource.JSON_PASTE.name,
            listOf(
                TransferOutbound(
                    "$id-out", "vpn", "socks",
                    """{"type":"socks","tag":"vpn","server":"127.0.0.1","server_port":${server.localPort},"version":"5"}"""
                )
            ),
            "$id-out"
        )
        private val acceptor = thread(isDaemon = true, name = "expert-peer-$id") {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                sockets += client
                thread(isDaemon = true, name = "expert-stream-$id") {
                    client.use {
                        val input = DataInputStream(client.getInputStream())
                        val out = client.getOutputStream()
                        try {
                            client.soTimeout = 30_000
                            val version = input.read()
                            if (version < 0 && allowReachabilityProbe) return@use
                            check(version == 5)
                            input.readFully(ByteArray(input.readUnsignedByte()))
                            out.write(byteArrayOf(5, 0))
                            val command = input.readInt()
                            check(command == 0x05010001) { "Expected IPv4 CONNECT, got ${command.toString(16)}" }
                            val ip = InetAddress.getByAddress(ByteArray(4).also(input::readFully))
                            val port = input.readUnsignedShort()
                            val health = ip == loopback && port == 1
                            check(health || (ip == destination && port in listOf(8443, 9443))) { "Unexpected request $ip:$port" }
                            if (health && refuse) {
                                refusals += System.nanoTime()
                                out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
                                return@use
                            }
                            if (!health) ports += port
                            out.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 4, 0))
                            if (health) {
                                val response = healthStatus
                                val held = holdFirstCheck.getAndSet(null)
                                tls.answer(client, response, waitForCancellation = held != null) { request ->
                                    if (held != null) {
                                        held.countDown()
                                    } else {
                                        waitForOther?.let { check(it.await(4, TimeUnit.SECONDS)) }
                                        if (response == 204) checks += request else rejections += request
                                    }
                                }
                                if (held != null) cancelled.countDown()
                                return@use
                            }
                            while (true) {
                                val byte = input.read()
                                if (byte < 0) break
                                out.write(byteArrayOf(id.first().code.toByte(), byte.toByte()))
                            }
                        } catch (failure: Exception) {
                            if (!server.isClosed) failures += failure.stackTraceToString().take(1_200)
                        }
                    }
                }
            }
        }

        override fun close() {
            server.close()
            acceptor.join(1_000)
            sockets.forEach { it.close() }
        }
    }
}
