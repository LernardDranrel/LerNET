package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.desktop.expert.displayId
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertBackendEvent
import app.lernet.engine.policy.ExpertExitCommand
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertStateUncertainException
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyPhysicalExit
import app.lernet.engine.policy.TunIdentity
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.PolicyProgram
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A fake process and loopback protocol server; no application, service, driver or TUN is created. */
class WindowsExpertBackendTest {
    @Test
    fun `native protocol ready does not hide failed end to end health`() {
        fun status(phase: String, health: String) = Json.parseToJsonElement("""{"phase":"$phase","health":"$health"}""").jsonObject
        assertEquals(ExitPhase.DEGRADED, nativeExitPhase(status("ready", "degraded")))
        assertEquals(ExitPhase.READY, nativeExitPhase(status("ready", "healthy")))
        assertEquals(ExitPhase.SLEEPING, nativeExitPhase(status("sleeping", "degraded")))
        assertEquals(ExitPhase.DRAINING, nativeExitPhase(status("stopping", "healthy")))
        assertEquals(ExitPhase.FAILED, nativeExitPhase(status("unsupported", "healthy")))
        val malformed = Json.parseToJsonElement("""{"phase":{"password":"private-native-secret"},"health":[]}""")
        assertEquals(ExitPhase.FAILED, nativeExitPhase(malformed.jsonObject))
    }

    @Test fun physicalLossIsTemporaryButAnUnconfirmedRouteIsNot() = runBlocking {
        Fixture().use { fixture ->
            val queue = Channel<ExpertBackendEvent.NetworkStatus>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.backend.events.collect { if (it is ExpertBackendEvent.NetworkStatus) queue.send(it) }
            }
            try {
                fixture.statusFields = """"running":true,"network_epoch":2,"network_reason":"expert_underlay_unavailable""""
                fixture.backend.negotiateCapabilities()
                val started = fixture.backend.start(PolicyProgram(1, emptyList()))
                val missing = withTimeout(6_000) { queue.receive() }
                assertEquals(started.identity, missing.identity)
                assertTrue(missing.reason.orEmpty().isNotBlank())
                assertTrue(missing.recovering)
                assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                fixture.statusFields = """"running":true,"network_epoch":3,"network_reason":"expert_route_snapshot_failed""""
                val conflict = withTimeout(6_000) {
                    var current = queue.receive()
                    while (current.reason == missing.reason) current = queue.receive()
                    current
                }
                assertTrue(conflict.reason.orEmpty().isNotBlank())
                assertFalse(conflict.recovering)
                assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                fixture.statusFields = """"running":true,"network_epoch":4"""
                withTimeout(6_000) {
                    var current = queue.receive()
                    while (current.reason != null) current = queue.receive()
                    assertFalse(current.recovering)
                    assertTrue(AppTraffic.route is AppTraffic.Route.Policy)
                }
                assertEquals(started.identity, fixture.backend.identity)
                assertEquals(1, fixture.spawned.get())
            } finally {
                collector.cancel()
            }
        }
        Unit
    }

    @Test fun changingAdaptersNeedsBothTheCurrentNativeStatusAndWindowsRouteProof() = runBlocking {
        val valid = AtomicBoolean(true)
        val observations = CopyOnWriteArrayList<AppTraffic.Route>()
        Fixture(routeCheck = {
            observations += AppTraffic.route
            "Маршрут пока не подтверждён".takeUnless { valid.get() }
        }).use { fixture ->
            val queue = Channel<ExpertBackendEvent.NetworkStatus>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.backend.events.collect { if (it is ExpertBackendEvent.NetworkStatus) queue.send(it) }
            }
            try {
                fixture.statusFields = """"running":true,"network_epoch":2"""
                fixture.backend.negotiateCapabilities()
                val active = fixture.backend.start(PolicyProgram(1, emptyList()))
                assertEquals(null, withTimeout(6_000) { queue.receive() }.reason)
                val old = AppTraffic.bind()
                assertTrue(old.route is AppTraffic.Route.Policy)
                valid.set(false)
                fixture.backend.networkChanged()
                assertFalse(old.current)
                assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                withTimeout(6_000) {
                    var current = queue.receive()
                    while (current.reason == null) current = queue.receive()
                    assertEquals("Маршрут пока не подтверждён", current.reason)
                }
                assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                valid.set(true)
                withTimeout(6_000) {
                    while (queue.receive().reason != null) Unit
                }
                assertTrue(AppTraffic.route is AppTraffic.Route.Policy)
                assertFalse(old.current)
                assertTrue(observations.size >= 3)
                assertTrue(observations.all { it == AppTraffic.Route.Closed })
                assertEquals(active.identity, fixture.backend.identity)
                assertEquals(1, fixture.spawned.get())
            } finally {
                collector.cancelAndJoin()
            }
        }
        Unit
    }

    @Test
    fun `malformed optional native rows preserve acknowledged tunnel and valid observations`() = runBlocking {
        val physical = PolicyPhysicalExit("known", "profile", emptyList(), ExitLifecyclePolicy())
        Fixture(physicalExits = listOf(physical)).use { fixture ->
            fixture.statusFields = """
                "running":true,"network_epoch":{"password":"private-native-secret"},
                "underlay_interface":["private-native-secret"],
                "exits":[null,{"tag":{"password":"private-native-secret"}},
                  {"tag":"known","phase":"ready","health":[],"reason":{"password":"private-native-secret"},
                   "latency_ms":"12","active_flows":[],"pending_flows":-1,"last_check_ms":true}],
                "folders":[{"tag":[],"selected_tag":{"password":"private-native-secret"}}],
                "flows":[{"id":17,"destination":"numeric.example:443"},
                  {"id":18,"destination":["private-native-secret"]},
                  {"id":19,"destination":"example.invalid:443","selected_outbound":"known","network":[],
                   "process":{"password":"private-native-secret"},"state":true,"reason":{"password":"private-native-secret"},
                   "node_ids":["valid-node",{},[],null,17,true],"upload_bytes":-1,"download_bytes":"55",
                   "closed":"false","started_ms":false,"revision":"1"},
                  {"id":20,"destination":"other.invalid:443","outbound":"private-native-secret"}]
            """.trimIndent()
            val queue = Channel<ExpertBackendEvent>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.backend.events.collect { queue.send(it) }
            }
            try {
                fixture.backend.negotiateCapabilities()
                val started = fixture.backend.start(PolicyProgram(1, emptyList()))
                val seen = mutableListOf<ExpertBackendEvent>()
                withTimeout(5_000) {
                    while (seen.none { it is ExpertBackendEvent.ObservationHistory } ||
                        seen.none { it is ExpertBackendEvent.ExitsSnapshot }
                    ) {
                        val event = queue.receive()
                        assertFalse(event is ExpertBackendEvent.TunnelLost)
                        seen += event
                    }
                }
                assertEquals(started.identity, fixture.backend.identity)
                assertTrue(fixture.process!!.isAlive)
                val exits = seen.filterIsInstance<ExpertBackendEvent.ExitsSnapshot>().first()
                assertEquals(listOf(physical.key), exits.exits.map { it.key })
                assertEquals(null, exits.exits.single().latencyMs)
                assertEquals(0, exits.exits.single().activeFlows)
                val observations = seen.filterIsInstance<ExpertBackendEvent.ObservationHistory>().single().connections
                assertEquals(setOf("17", "19", "20"), observations.map { it.id }.toSet())
                val flow = observations.first { it.id == "19" }
                assertEquals(listOf("valid-node"), flow.nodeIds)
                assertEquals(null, flow.application)
                assertEquals("?", flow.protocol)
                assertEquals(0L, flow.uploadedBytes)
                assertEquals(0L, flow.downloadedBytes)
                assertEquals(null, flow.active)
                assertEquals(null, flow.policyRevision)
                assertEquals("Через другой выход", observations.first { it.id == "20" }.decision)
                assertFalse(seen.toString().contains("private-native-secret"))
            } finally {
                collector.cancelAndJoin()
                queue.close()
            }
        }
    }

    @Test
    fun `native numeric flows retain identity activity bytes and history visibility`() = runBlocking {
        Fixture().use { fixture ->
            // Field types match native/overlay/lernet/expert/history.go, including the int64 ID.
            fixture.statusFields = """
                "running":true,"flow_history_limit":500,"flow_dropped_count":620,
                "exits":[],"folders":[],"flows":[
                  {"id":9223372036854775807,"revision":0,"started_ms":1791283000000,
                   "updated_ms":1791283001000,"network":"tcp","source":"172.19.0.1:53000",
                   "destination":"203.0.113.8:443","domain":"example.invalid",
                   "destination_ip":"203.0.113.8","destination_port":443,"process_name":"browser.exe",
                   "outbound":"direct","state":"active","closed":false,"upload_bytes":512,"download_bytes":4096,
                   "inspection":{"transfer_count":1,"payload_available":true,"upload_prefix":"aGVsbG8=",
                   "transfers":[{"sequence":1,"at_ms":1791283001000,"upload":true,"bytes":5}]}},
                  {"id":18,"revision":0,"started_ms":1791283000000,"updated_ms":1791283001000,
                   "closed_ms":1791283001000,"network":"udp","destination":"203.0.113.9:53",
                   "outbound":"direct","state":"closed","closed":true,"upload_bytes":32,"download_bytes":128}]
            """.trimIndent()
            val queue = Channel<ExpertBackendEvent>(Channel.UNLIMITED)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.backend.events.collect { queue.send(it) }
            }
            try {
                fixture.backend.negotiateCapabilities()
                fixture.backend.start(PolicyProgram(0, emptyList()))
                val seen = mutableListOf<ExpertBackendEvent>()
                withTimeout(5_000) {
                    while (seen.none { it is ExpertBackendEvent.ObservationHistory }) seen += queue.receive()
                }
                val history = seen.filterIsInstance<ExpertBackendEvent.ObservationHistory>().first()
                assertEquals(setOf("9223372036854775807", "18"), history.visibleFlowIds)
                assertEquals(620L, history.droppedCount)
                val flows = history.connections
                val active = flows.first { it.id == "9223372036854775807" }
                assertEquals(true, active.active)
                assertEquals(512L, active.uploadedBytes)
                assertEquals(4096L, active.downloadedBytes)
                assertEquals("example.invalid", active.domain)
                assertEquals("browser.exe", active.processName)
                assertEquals(1791283001000L, active.lastUpdateAtMs)
                assertEquals("Напрямую", active.decision)
                assertEquals("hello", active.inspection?.text(true))
                assertEquals(1L, active.inspection?.transferCount)
                val closed = flows.first { it.id == "18" }
                assertEquals(false, closed.active)
                assertEquals(1791283001000L, closed.closedAtMs)
            } finally {
                collector.cancelAndJoin()
                queue.close()
            }
        }
    }

    @Test fun ownRequestsWaitFromSimpleReleaseThroughTheFinalWindowsRouteCheck() = runBlocking {
        val proxy = AppTraffic.Route.Through(LocalProxyAccess(34523, "app", "fixture"))
        val observed = CopyOnWriteArrayList<AppTraffic.Route>()
        fun observe() {
            observed.add(AppTraffic.route)
        }
        try {
            AppTraffic.set(proxy)
            val old = AppTraffic.bind()
            Fixture(
                reserve = {
                    observe()
                    AppTraffic.set(AppTraffic.Route.Direct)
                    observe()
                },
                routeCheck = {
                    observe()
                    null
                },
                permit = { observe() }, revoke = ::observe
            ).use { fixture ->
                fixture.backend.negotiateCapabilities()
                assertTrue(old.current)
                val ack = fixture.backend.start(PolicyProgram(1, emptyList()))
                assertFalse(old.current)
                val active = AppTraffic.bind()
                assertTrue(active.route is AppTraffic.Route.Policy)
                fixture.applyMode = "reject"
                assertTrue(runCatching { fixture.backend.apply(PolicyProgram(2, emptyList()), ack.identity) }.isFailure)
                assertTrue(active.current)
                fixture.applyMode = "ok"
                fixture.backend.apply(PolicyProgram(2, emptyList()), ack.identity)
                assertFalse(active.current)
                val updated = AppTraffic.bind()
                assertTrue(updated.route is AppTraffic.Route.Policy)
                fixture.backend.stop(ack.identity)
                assertFalse(updated.current)
                assertEquals(AppTraffic.Route.Direct, AppTraffic.route)
                assertEquals(List(5) { AppTraffic.Route.Closed }, observed.toList())
            }
        } finally {
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test fun failedPolicyPreparationDoesNotExposeAnIntermediateAppRouteDuringRollback() = runBlocking {
        val proxy = AppTraffic.Route.Through(LocalProxyAccess(34523, "app", "fixture"))
        val observed = CopyOnWriteArrayList<AppTraffic.Route>()
        try {
            AppTraffic.set(proxy)
            val old = AppTraffic.bind()
            Fixture(
                reserve = { AppTraffic.set(AppTraffic.Route.Direct) },
                routeCheck = {
                    observed.add(AppTraffic.route)
                    "Маршрут не подтверждён"
                },
                release = {
                    observed.add(AppTraffic.route)
                    AppTraffic.set(proxy)
                    observed.add(AppTraffic.route)
                }
            ).use { fixture ->
                fixture.backend.negotiateCapabilities()
                assertTrue(runCatching { fixture.backend.start(PolicyProgram(1, emptyList())) }.isFailure)
                assertTrue(fixture.restored.get())
                assertEquals(List(3) { AppTraffic.Route.Closed }, observed.toList())
                assertFalse(old.current)
                assertTrue(AppTraffic.route === proxy)
            }
        } finally {
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test
    fun `route conflict never publishes a running expert tunnel`() = runBlocking {
        Fixture(routeCheck = { "Windows выбрала другой VPN" }).use { fixture ->
            fixture.backend.negotiateCapabilities()
            val failure = runCatching { fixture.backend.start(PolicyProgram(1, emptyList())) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("другой VPN"))
            assertEquals(null, fixture.backend.identity)
            assertFalse(fixture.process!!.isAlive)
            assertEquals(1, fixture.releases.get())
        }
    }

    @Test
    fun `guardian permit failure cannot publish a running identity`() = runBlocking {
        Fixture(permit = { error("Разрешение общего TUN не подтверждено") }).use { fixture ->
            fixture.backend.negotiateCapabilities()
            val failure = runCatching { fixture.backend.start(PolicyProgram(1, emptyList())) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("не подтверждено"))
            assertEquals(null, fixture.backend.identity)
            assertEquals(null, fixture.backend.assembled)
            assertFalse(fixture.process!!.isAlive)
            assertEquals(1, fixture.permits.get())
            assertEquals(1, fixture.beforeStops.get())
            assertEquals(1, fixture.releases.get())
        }
    }

    @Test
    fun `stop during guardian permit fences publication and preserves next owner`() = runBlocking {
        val entered = CountDownLatch(1)
        val continuePermit = CountDownLatch(1)
        Fixture(permit = { ack ->
            if (ack.revision == 1L) {
                entered.countDown()
                check(continuePermit.await(10, TimeUnit.SECONDS))
            }
        }).use { fixture ->
            fixture.backend.negotiateCapabilities()
            val start = async(Dispatchers.IO) { runCatching { fixture.backend.start(PolicyProgram(1, emptyList())) } }
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS))
                val oldProcess = fixture.process!!
                val generation = fixture.backend.operationGeneration
                val stop = async(Dispatchers.IO) { fixture.backend.stop(null) }
                withTimeout(5_000) {
                    while (fixture.backend.operationGeneration == generation) delay(10)
                }
                assertEquals(null, fixture.backend.identity)
                continuePermit.countDown()
                withTimeout(10_000) { stop.await() }
                assertTrue(withTimeout(10_000) { start.await() }.isFailure)
                assertFalse(oldProcess.isAlive)
                assertEquals(null, fixture.backend.identity)
                assertEquals(1, fixture.beforeStops.get())
                assertEquals(1, fixture.releases.get())
                fixture.backend.negotiateCapabilities()
                val successor = fixture.process!!
                val next = fixture.backend.start(PolicyProgram(2, emptyList()))
                assertTrue(successor.isAlive)
                assertEquals(next.identity, fixture.backend.identity)
                assertEquals(2, fixture.permits.get())
                assertEquals(1, fixture.beforeStops.get())
                assertEquals(1, fixture.releases.get())
            } finally {
                continuePermit.countDown()
            }
        }
    }

    @Test
    fun `hot policy update preserves one owned process and acknowledged interface`() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            val started = fixture.backend.start(PolicyProgram(1, emptyList()))
            val applied = fixture.backend.apply(PolicyProgram(2, emptyList()), started.identity)
            assertEquals(started.identity, applied.identity)
            assertEquals(2, applied.revision)
            assertEquals(1, fixture.spawned.get())
            assertEquals(1, fixture.reservations.get())
            fixture.backend.stop(applied.identity)
            assertEquals(1, fixture.releases.get())
            assertFalse(fixture.process!!.isAlive)
        }
    }

    @Test fun clearHistoryRequiresAnExactTicketNumericIdsAndPositiveNativeProof() = runBlocking {
        Fixture().use { fixture ->
            val backend = fixture.backend
            backend.negotiateCapabilities()
            val ack = backend.start(PolicyProgram(9, emptyList()))
            assertTrue(runCatching { backend.clearClosed(ack.identity, 8, setOf("3")) }.isFailure)
            assertTrue(runCatching { backend.clearClosed(ack.identity, 9, setOf("03")) }.isFailure)
            val another = TunIdentity("another")
            assertTrue(runCatching { backend.clearClosed(another, 9, setOf("3")) }.isFailure)
            assertEquals(null, fixture.clearRequest)
            fixture.clearResponse = """{"ok":"true"}"""
            assertTrue(runCatching { backend.clearClosed(ack.identity, 9, setOf("3")) }.isFailure)
            fixture.clearResponse = """{"ok":true}"""
            backend.clearClosed(ack.identity, 9, linkedSetOf("3", "9007199254740993"))
            val expected = Json.parseToJsonElement(
                """{"instance_id":"instance","interface_id":"lernet:17:7",
                "expected_revision":9,"flow_ids":[3,9007199254740993]}"""
            )
            assertEquals(expected, fixture.clearRequest)
            assertTrue(fixture.process!!.isAlive)
            backend.stop(ack.identity)
        }
    }

    @Test fun physicalExitHandlesAreDistinctEvenWithArbitraryImportedIdentifiers() {
        val keys = listOf(
            ExpertExitKey("a|b", folderId = "c"),
            ExpertExitKey("a", folderId = "b|c"),
            ExpertExitKey("a", "head", listOf("head", "path/end")),
            ExpertExitKey("a", "head", listOf("head", "path", "end")),
            ExpertExitKey("a", "head", listOf("head", "path", "end"), ""),
        )
        assertEquals(keys.size, keys.map { it.displayId() }.toSet().size)
    }

    @Test fun exitCommandsRequireTheExactManifestAndMonotoneOrderAndAPositiveNativeReply() = runBlocking {
        val exit = PolicyPhysicalExit("known", "profile", emptyList(), ExitLifecyclePolicy())
        Fixture(physicalExits = listOf(exit)).use { fixture ->
            val backend = fixture.backend
            backend.negotiateCapabilities()
            val ack = backend.start(PolicyProgram(1, emptyList()))
            val first = ExpertExitCommand(ack, 1)
            assertTrue(runCatching { backend.wakeExit(exit.key, first, ExitLifecyclePolicy()) }.isFailure)
            assertEquals(listOf("wake"), fixture.exitCommands.toList())
            fixture.exitResponse = """{"ok":true}"""
            assertTrue(runCatching { backend.sleepExit(exit.key, first) }.isFailure)
            backend.wakeExit(exit.key, first.copy(order = 3), ExitLifecyclePolicy())
            assertTrue(runCatching { backend.sleepExit(exit.key, first.copy(order = 2)) }.isFailure)
            val stale = first.copy(order = 4, owner = ack.copy(identity = ack.identity.copy(instanceId = "old")))
            assertTrue(runCatching { backend.sleepExit(exit.key, stale) }.isFailure)
            backend.sleepExit(exit.key, first.copy(order = 4))
            val current = backend.apply(PolicyProgram(2, emptyList()), ack.identity)
            assertTrue(runCatching { backend.recoverExit(exit.key, first.copy(order = 5), ExitLifecyclePolicy()) }.isFailure)
            assertTrue(runCatching { backend.probeExit(exit.key, 1000, ack) }.isFailure)
            assertTrue(fixture.probeUrls.isEmpty())
            backend.recoverExit(exit.key, ExpertExitCommand(current, 6), ExitLifecyclePolicy())
            assertEquals(listOf("wake", "wake", "sleep", "recover"), fixture.exitCommands.toList())
            backend.stop(current.identity)
        }
    }

    @Test fun explicitProbeFollowsTheAcknowledgedManifestEvenWhenPreferencesAlreadyChanged() = runBlocking {
        val exit = PolicyPhysicalExit("known", "profile", emptyList(), ExitLifecyclePolicy())
        Fixture(physicalExits = listOf(exit)).use { fixture ->
            fixture.backend.negotiateCapabilities()
            val started = fixture.backend.start(PolicyProgram(1, emptyList()))
            fixture.healthUrl = "https://new-health.example/check"
            fixture.backend.probeExit(exit.key, 1000, started)
            fixture.applyMode = "reject"
            assertTrue(runCatching { fixture.backend.apply(PolicyProgram(2, emptyList()), started.identity) }.isFailure)
            fixture.backend.probeExit(exit.key, 1000, started)
            fixture.applyMode = "ok"
            val applied = fixture.backend.apply(PolicyProgram(2, emptyList()), started.identity)
            fixture.backend.probeExit(exit.key, 1000, applied)
            assertEquals(listOf("https://health.example/204", "https://health.example/204", fixture.healthUrl), fixture.probeUrls)
        }
    }

    @Test
    fun `precommit rejection retains acknowledged running generation`() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            val started = fixture.backend.start(PolicyProgram(1, emptyList()))
            fixture.applyMode = "reject"
            val failure = runCatching { fixture.backend.apply(PolicyProgram(2, emptyList()), started.identity) }.exceptionOrNull()
            assertTrue(failure is ExpertControlRejectedException)
            assertEquals(1, fixture.backend.assembled!!.program.revision)
            assertTrue(fixture.process!!.isAlive)
            assertEquals(0, fixture.releases.get())
        }
    }

    @Test
    fun `lost apply response reconciles actual live revision`() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            val started = fixture.backend.start(PolicyProgram(1, emptyList()))
            fixture.applyMode = "lost-response"
            val applied = fixture.backend.apply(PolicyProgram(2, emptyList()), started.identity)
            assertEquals(started.identity, applied.identity)
            assertEquals(2, applied.revision)
            assertTrue(fixture.process!!.isAlive)
        }
    }

    @Test
    fun `stopped native status cannot acknowledge lost apply response`() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            val started = fixture.backend.start(PolicyProgram(1, emptyList()))
            fixture.applyMode = "stopped"
            val failure = runCatching { fixture.backend.apply(PolicyProgram(2, emptyList()), started.identity) }.exceptionOrNull()
            assertTrue(failure is ExpertStateUncertainException)
            assertEquals(null, fixture.backend.identity)
            assertFalse(fixture.process!!.isAlive)
            assertEquals(1, fixture.releases.get())
        }
    }

    @Test
    fun `string running flag cannot confirm lost apply publication`() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            val started = fixture.backend.start(PolicyProgram(1, emptyList()))
            fixture.applyMode = "lost-response"
            fixture.statusFields = "\"running\":\"true\""
            val failure = runCatching { fixture.backend.apply(PolicyProgram(2, emptyList()), started.identity) }.exceptionOrNull()
            assertTrue(failure is ExpertStateUncertainException)
            assertEquals(null, fixture.backend.identity)
            assertFalse(fixture.process!!.isAlive)
            assertFalse(failure?.message.orEmpty().contains("private-native-secret"))
        }
    }

    @Test
    fun `stop during binary preparation fences later process creation`() = runBlocking {
        val entered = CountDownLatch(1)
        val continuePreparation = CountDownLatch(1)
        Fixture(prepare = { directory ->
            entered.countDown()
            check(continuePreparation.await(5, TimeUnit.SECONDS))
            directory.resolve("lernet-core.exe")
        }).use { fixture ->
            val negotiate = async(Dispatchers.IO) { runCatching { fixture.backend.negotiateCapabilities() } }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val generation = fixture.backend.operationGeneration
            val stop = async(Dispatchers.IO) { fixture.backend.stop(null) }
            // Stop records its cancellation before waiting for the short native lifecycle critical section.
            withTimeout(5_000) {
                while (fixture.backend.operationGeneration == generation) delay(10)
                continuePreparation.countDown()
                stop.await()
                assertTrue(negotiate.await().isFailure)
            }
            assertEquals(0, fixture.spawned.get())
            assertEquals(0, fixture.reservations.get())
        }
    }

    @Test
    fun `late failed start cannot stop the next negotiated process`() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            fixture.blockedOperation = "start"
            val oldStart = async(Dispatchers.IO) { runCatching { fixture.backend.start(PolicyProgram(1, emptyList())) } }
            try {
                assertTrue(fixture.requestEntered.await(10, TimeUnit.SECONDS))
                val oldProcess = fixture.process!!
                fixture.backend.stop(null)
                assertFalse(oldProcess.isAlive)
                fixture.blockedOperation = null
                fixture.backend.negotiateCapabilities()
                val successor = fixture.process!!
                val generation = fixture.backend.operationGeneration
                fixture.continueRequest.countDown()
                assertTrue(withTimeout(10_000) { oldStart.await() }.isFailure)
                assertTrue(successor.isAlive)
                assertEquals(generation, fixture.backend.operationGeneration)
                assertEquals(1, fixture.releases.get())
                assertEquals(1, fixture.beforeStops.get())
                val started = fixture.backend.start(PolicyProgram(2, emptyList()))
                assertEquals(started.identity, fixture.backend.identity)
                assertEquals(2, fixture.spawned.get())
            } finally {
                fixture.continueRequest.countDown()
            }
        }
    }

    @Test
    fun `late uncertain apply cannot stop the next running process`() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            val first = fixture.backend.start(PolicyProgram(1, emptyList()))
            fixture.blockedOperation = "apply"
            val oldApply = async(Dispatchers.IO) {
                runCatching { fixture.backend.apply(PolicyProgram(2, emptyList()), first.identity) }
            }
            try {
                assertTrue(fixture.requestEntered.await(10, TimeUnit.SECONDS))
                val oldProcess = fixture.process!!
                fixture.backend.stop(first.identity)
                assertFalse(oldProcess.isAlive)
                fixture.blockedOperation = null
                fixture.backend.negotiateCapabilities()
                val successor = fixture.process!!
                val next = fixture.backend.start(PolicyProgram(3, emptyList()))
                val generation = fixture.backend.operationGeneration
                fixture.continueRequest.countDown()
                assertTrue(withTimeout(10_000) { oldApply.await() }.exceptionOrNull() is ExpertStateUncertainException)
                assertTrue(successor.isAlive)
                assertEquals(next.identity, fixture.backend.identity)
                assertEquals(3, fixture.backend.assembled!!.program.revision)
                assertEquals(generation, fixture.backend.operationGeneration)
                assertEquals(1, fixture.releases.get())
                assertEquals(1, fixture.beforeStops.get())
                assertEquals(2, fixture.spawned.get())
            } finally {
                fixture.continueRequest.countDown()
            }
        }
    }

    @Test
    fun `failed guardian revocation remains retryable after owned process has exited`() = runBlocking {
        val failRevocation = AtomicBoolean(true)
        Fixture(revoke = { check(!failRevocation.get()) { "guardian did not confirm revocation" } }).use { fixture ->
            try {
                fixture.backend.negotiateCapabilities()
                fixture.backend.start(PolicyProgram(1, emptyList()))
                assertTrue(runCatching { fixture.backend.stop(null) }.exceptionOrNull() is ExpertStateUncertainException)
                assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                assertFalse(fixture.process!!.isAlive)
                assertEquals(null, fixture.backend.identity)
                assertTrue(runCatching { fixture.backend.negotiateCapabilities() }.exceptionOrNull() is ExpertStateUncertainException)
                assertEquals(1, fixture.spawned.get())
                assertTrue(runCatching { fixture.backend.stop(null) }.exceptionOrNull() is ExpertStateUncertainException)
                assertEquals(2, fixture.beforeStops.get())
                failRevocation.set(false)
                fixture.backend.stop(null)
                assertEquals(AppTraffic.Route.Direct, AppTraffic.route)
                assertEquals(3, fixture.beforeStops.get())
                fixture.backend.negotiateCapabilities()
                fixture.backend.start(PolicyProgram(2, emptyList()))
                assertEquals(2, fixture.spawned.get())
            } finally {
                failRevocation.set(false)
            }
        }
    }

    @Test fun perProcessLogPrivacyEndsAtTheEndOfASecretAndKeepsFollowingEvidence() = runBlocking {
        val lines = CopyOnWriteArrayList<String>()
        Fixture(
            log = { lines += it },
            stdoutTail = "\"credentials\": {\n\"opaque\": \"PRIVATE-OUTPUT\"\n}\n" +
                "LERNET_DIAG ev=folder_select kind=edge outcome=ok state=de\n",
        ).use { fixture ->
            fixture.backend.negotiateCapabilities()
            withTimeout(5_000) {
                while (lines.none { it.contains("ev=folder_select") }) delay(20)
            }
            assertTrue(lines.none { it.contains("PRIVATE-OUTPUT") })
            assertEquals(1, lines.count { it.contains("folder_select") })
        }
    }

    @Test fun `core selection line is the only folder choice`() = runBlocking {
        val lines = mutableListOf<String>()
        Fixture(
            log = { lines += it },
            stdoutTail = "LERNET_DIAG ev=folder_select kind=edge outcome=ok state=de\n",
        ).use { fixture ->
            fixture.statusFields = """"running":true,"folders":[{"tag":"f","selected_tag":"de"}]"""
            fixture.backend.negotiateCapabilities()
            fixture.backend.start(PolicyProgram(1, emptyList()))
            withTimeout(5_000) {
                while (lines.none { it.contains("ev=folder_select") }) delay(20)
            }
            assertEquals(1, lines.count { it.contains("folder_select") })
            assertTrue(fixture.process!!.isAlive)
        }
    }

    @Test fun `file error while reading stdout leaves the core alive for the next line`() = runBlocking {
        val lines = mutableListOf<String>()
        var failed = false
        Fixture(
            log = { line ->
                if (!failed && line.contains("folder_select")) {
                    failed = true
                    throw IOException("disk full")
                }
                lines += line
            },
            stdoutTail = "LERNET_DIAG ev=folder_select kind=edge outcome=ok state=de\n" +
                "LERNET_DIAG ev=process_exit kind=edge code=later\n",
        ).use { fixture ->
            fixture.backend.negotiateCapabilities()
            fixture.backend.start(PolicyProgram(1, emptyList()))
            withTimeout(5_000) {
                while (lines.none { it.contains("code=later") }) delay(20)
            }
            assertTrue(failed)
            assertTrue(fixture.process!!.isAlive)
            assertEquals(0, lines.count { it.contains("folder_select") })
            assertEquals(1, lines.count { it.contains("code=later") })
        }
    }

    @Test fun `broken stdout is not a clean process exit`() = runBlocking {
        val lines = mutableListOf<String>()
        Fixture(log = { lines += it }, brokenStdout = true).use { fixture ->
            val failure = runCatching { fixture.backend.negotiateCapabilities() }.exceptionOrNull()
            assertTrue(failure != null)
            withTimeout(5_000) {
                while (lines.none { it.contains("stdout_broken") }) delay(20)
            }
            assertTrue(lines.none { it.contains("code=dead") || it.contains("status_stop") })
            assertTrue(failure!!.message.orEmpty().contains("управление"))
        }
    }

    @Test fun missingOrStringRunningValuesRequestAnotherPollAndCannotDeclareTheTunnelLost() = runBlocking {
        val queue = Channel<ExpertBackendEvent>(Channel.UNLIMITED)
        Fixture().use { fixture ->
            fixture.statusFields = """"running":"false","stop_reason":"user_stop""""
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.backend.events.collect { queue.send(it) }
            }
            try {
                fixture.backend.negotiateCapabilities()
                val started = fixture.backend.start(PolicyProgram(1, emptyList()))
                suspend fun nextNetworkStatus(): ExpertBackendEvent.NetworkStatus {
                    while (true) {
                        val event = queue.receive()
                        assertFalse(event is ExpertBackendEvent.TunnelLost)
                        if (event is ExpertBackendEvent.NetworkStatus) return event
                    }
                }
                withTimeout(10_000) {
                    assertTrue(nextNetworkStatus().reason != null)
                    assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                    fixture.statusFields = """"network_epoch":3,"exits":[]"""
                    assertTrue(nextNetworkStatus().reason != null)
                    assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                    fixture.statusFields = """"running":true,"network_epoch":4,"exits":[]"""
                    assertEquals(null, nextNetworkStatus().reason)
                    assertTrue(AppTraffic.route is AppTraffic.Route.Policy)
                }
                assertEquals(started.identity, fixture.backend.identity)
                assertEquals(1, fixture.spawned.get())
                assertEquals(0, fixture.releases.get())
            } finally {
                collector.cancelAndJoin()
            }
        }
        Unit
    }

    @Test fun aRepeatedStopForThePreviousTunnelCannotKillTheNextNegotiation() = runBlocking {
        Fixture().use { fixture ->
            fixture.backend.negotiateCapabilities()
            val old = fixture.backend.start(PolicyProgram(1, emptyList()))
            fixture.backend.stop(old.identity)
            fixture.backend.negotiateCapabilities()
            val replacement = requireNotNull(fixture.process)
            assertEquals(2, fixture.spawned.get())
            assertEquals(null, fixture.backend.identity)
            fixture.backend.stop(old.identity)
            assertTrue(replacement.isAlive)
            assertEquals(1, fixture.beforeStops.get())
            fixture.backend.start(PolicyProgram(2, emptyList()))
            assertEquals(2, fixture.spawned.get())
        }
    }

    @Test fun delayedInterfaceDiagnosticsCannotRestoreTheLastInterfaceAfterStop() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Fixture(log = { line ->
            if ("ev=underlay_bound" in line) {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
        }).use { fixture ->
            fixture.statusFields = """"running":true,"network_epoch":8,"underlay_interface":"OldEthernet""""
            fixture.backend.negotiateCapabilities()
            val active = fixture.backend.start(PolicyProgram(1, emptyList()))
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                fixture.backend.stop(active.identity)
                assertEquals(null, fixture.backend.identity)
            } finally {
                release.countDown()
            }
            fixture.awaitWorkers()
            assertEquals(null, fixture.backend.underlayInterface)
        }
    }

    @Test fun `status stop is a process exit and not a journal failure`() = runBlocking {
        val lines = mutableListOf<String>()
        val queue = Channel<ExpertBackendEvent>(Channel.UNLIMITED)
        Fixture(log = { lines += it }).use { fixture ->
            fixture.statusFields = """"running":false,"stop_reason":"user_stop""""
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.backend.events.collect { queue.send(it) }
            }
            try {
                fixture.backend.negotiateCapabilities()
                fixture.backend.start(PolicyProgram(1, emptyList()))
                withTimeout(5_000) {
                    while (true) {
                        if (queue.receive() is ExpertBackendEvent.TunnelLost) break
                    }
                }
                withTimeout(5_000) {
                    while (lines.none { it.contains("ev=process_exit") && it.contains("status_stop") }) {
                        delay(20)
                    }
                }
                assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                assertTrue(lines.none { it.contains("stdout_broken") || it.contains("writer_fail") })
            } finally {
                collector.cancelAndJoin()
            }
        }
    }

    @Test fun anOldStartNeverRetiresAReplacementAfterThePhysicalAdapterReturns() = runBlocking {
        val valid = AtomicBoolean(true)
        Fixture(physical = {
            valid.set(false)
            "Ethernet"
        }, admission = valid::get).use { fixture ->
            fixture.backend.negotiateCapabilities()
            val failure = runCatching { fixture.backend.start(PolicyProgram(1, emptyList())) }.exceptionOrNull()
            assertEquals(WindowsExpertRequest.CHANGED, failure?.message)
            assertFalse(fixture.process!!.isAlive)
            assertEquals(0, fixture.reservations.get())
            assertEquals(0, fixture.permits.get())
            assertEquals(0, fixture.releases.get())
        }
    }

    @Test fun aNewerDecisionAtTheFinalAdmissionCannotAcknowledgeAStaleTunnel() = runBlocking {
        val valid = AtomicBoolean(true)
        Fixture(permit = { valid.set(false) }, admission = valid::get).use { fixture ->
            fixture.backend.negotiateCapabilities()
            val failure = runCatching { fixture.backend.start(PolicyProgram(1, emptyList())) }.exceptionOrNull()
            assertEquals(WindowsExpertRequest.CHANGED, failure?.message)
            assertEquals(null, fixture.backend.identity)
            assertEquals(1, fixture.reservations.get())
            assertEquals(1, fixture.releases.get())
            assertFalse(fixture.restored.get())
            assertFalse(fixture.process!!.isAlive)
        }
    }

    private class Fixture(
        private val admission: () -> Boolean = { true },
        private val prepare: ((Path) -> Path)? = null,
        private val routeCheck: (ExpertNativeAck) -> String? = { null },
        private val permit: (ExpertNativeAck) -> Unit = {},
        private val physicalExits: List<PolicyPhysicalExit> = emptyList(),
        private val revoke: () -> Unit = {},
        private val physical: () -> String = { "Ethernet" },
        private val stdoutTail: String = "",
        private val brokenStdout: Boolean = false,
        private val log: (String) -> Unit = {},
        private val reserve: () -> Unit = {},
        private val release: () -> Unit = {},
    ) : AutoCloseable {
        private val directory = Files.createTempDirectory("lernet-expert-fake-")
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        private val executor = Executors.newCachedThreadPool { action -> Thread(action, "expert-fake-http").apply { isDaemon = true } }
        val spawned = AtomicInteger()
        var healthUrl = "https://health.example/204"
        val probeUrls = CopyOnWriteArrayList<String>()
        val reservations = AtomicInteger()
        val releases = AtomicInteger()
        val restored = AtomicBoolean(false)
        val beforeStops = AtomicInteger()
        val permits = AtomicInteger()
        var process: FakeProcess? = null
        val requestEntered = CountDownLatch(1)
        val continueRequest = CountDownLatch(1)

        @Volatile var blockedOperation: String? = null

        @Volatile var applyMode = "normal"

        @Volatile var clearRequest: JsonObject? = null
        val exitCommands = CopyOnWriteArrayList<String>()

        @Volatile var exitResponse = """{"ok":false}"""

        @Volatile var clearResponse = """{"ok":false}"""

        @Volatile var statusFields: String? = null

        @Volatile private var running = false

        @Volatile private var revision = 0L

        @Volatile private var token = ""
        val backend: WindowsExpertBackend

        init {
            server.createContext("/lernet/v1") { exchange ->
                if (exchange.requestHeaders.getFirst("Authorization") != "Bearer $token") {
                    exchange.sendResponseHeaders(401, -1)
                    exchange.close()
                    return@createContext
                }
                val operation = exchange.requestURI.path.substringAfterLast('/')
                val request = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }.takeIf { it.isNotBlank() }
                    ?.let { Json.parseToJsonElement(it) as JsonObject }
                if (operation == blockedOperation) {
                    requestEntered.countDown()
                    check(continueRequest.await(20, TimeUnit.SECONDS))
                    val rejected = """{"error":"old_operation_failed"}""".toByteArray()
                    exchange.sendResponseHeaders(500, rejected.size.toLong())
                    exchange.responseBody.use { it.write(rejected) }
                    return@createContext
                }
                var status = 200
                val body = when (operation) {
                    "wake", "sleep", "recover" -> {
                        check(request?.get("tag")?.jsonPrimitive?.content == "known")
                        check(request.get("expected_revision")?.jsonPrimitive?.content == revision.toString())
                        exitCommands += operation
                        exitResponse
                    }
                    "clear_history" -> {
                        clearRequest = request
                        clearResponse
                    }
                    "probe" -> {
                        probeUrls += request!!.getValue("url").jsonPrimitive.content
                        """{"ok":true,"https_latency_ms":32}"""
                    }
                    "capabilities" ->
                        """{"protocol_version":1,"preserves_tun":true,"hot_policy_apply":true,
                        "atomic_prepare_commit":true,"destination_redirect":true,"independent_exit_lifecycle":true,
                        "bounded_first_flow_wait":true}"""
                    "start" -> {
                        running = true
                        revision = request!!["revision"]!!.jsonPrimitive.content.toLong()
                        ack()
                    }
                    "apply" -> when (applyMode) {
                        "reject" -> {
                            status = 422
                            """{"error":"policy_start_failed"}"""
                        }
                        "lost-response", "stopped" -> {
                            revision = request!!["revision"]!!.jsonPrimitive.content.toLong()
                            if (applyMode == "stopped") running = false
                            status = 500
                            """{"error":"response_lost"}"""
                        }
                        else -> {
                            revision = request!!["revision"]!!.jsonPrimitive.content.toLong()
                            ack()
                        }
                    }
                    "status" -> ack().dropLast(1) + "," +
                        (statusFields ?: "\"running\":$running,\"exits\":[],\"flows\":[],\"folders\":[]") + "}"
                    else -> """{"ok":true}"""
                }
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.executor = executor
            server.start()
            backend = WindowsExpertBackend(
                object : WindowsExpertOwner {
                    override fun workspaceDirectory() = directory
                    override fun admissionCurrent() = admission()
                    override fun reserveExpertMode() {
                        reservations.incrementAndGet()
                        reserve()
                    }
                    override fun releaseExpertMode(restorePrevious: Boolean) {
                        restored.set(restorePrevious)
                        release()
                        releases.incrementAndGet()
                    }
                },
                scope, assemble = { program ->
                    PolicyAssembledConfig(
                        "{}", """{"inbounds":[{"type":"tun","interface_name":"LerNET-fixture"}]}""", "{}", "{}",
                        program, physicalExits, emptyList(), probeUrl = healthUrl,
                    )
                },
                log = log, elevated = { true },
                physicalNetwork = physical,
                prepareBinary = { prepare?.invoke(it) ?: it.resolve("lernet-core.exe") }, verifyRoutes = routeCheck,
                beforeStop = {
                    beforeStops.incrementAndGet()
                    revoke()
                },
                permitIngress = { ack, _ ->
                    permits.incrementAndGet()
                    permit(ack)
                },
                prepareControlSecret = { core, value ->
                    check(core.startsWith(directory))
                    val privateDirectory = Files.createTempDirectory(directory, "fake-control-")
                    privateDirectory.resolve("control-token").also { Files.writeString(it, value) }
                }, spawn = { args, _ ->
                    spawned.incrementAndGet()
                    assertTrue(args[args.indexOf("--owner-started-ms") + 1].toLong() > 0)
                    assertEquals("--token-file", args[args.lastIndex - 1])
                    token = Files.readString(Path.of(args.last()))
                    FakeProcess(
                        "LERNET_CONTROL_READY {\"port\":${server.address.port},\"protocol_version\":1}\n$stdoutTail",
                        brokenStdout,
                    ).also {
                        process = it
                    }
                }
            )
        }

        suspend fun awaitWorkers() = withTimeout(5_000) {
            scope.coroutineContext.job.children.toList().joinAll()
        }

        private fun ack() = """{"instance_id":"instance","interface_id":"lernet:17:7","revision":$revision}"""

        override fun close() {
            runBlocking { backend.stop(null) }
            scope.cancel()
            server.stop(0)
            executor.shutdownNow()
            Files.walk(directory).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
        }
    }

    private class FakeProcess(ready: String, broken: Boolean = false) : Process() {
        private val alive = AtomicBoolean(true)
        private val input = if (broken) BrokenStream() else ByteArrayInputStream(ready.toByteArray())
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun waitFor(): Int {
            alive.set(false)
            return 0
        }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = !alive.get()
        override fun exitValue(): Int {
            check(!alive.get())
            return 0
        }
        override fun destroy() {
            alive.set(false)
        }
        override fun destroyForcibly(): Process {
            destroy()
            return this
        }
        override fun isAlive(): Boolean = alive.get()
    }

    private class BrokenStream : InputStream() {
        override fun read(): Int = throw IOException("stdout closed")
    }
}
