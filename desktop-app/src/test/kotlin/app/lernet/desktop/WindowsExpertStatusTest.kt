package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertBackendEvent
import app.lernet.engine.policy.PolicyPhysicalExit
import app.lernet.engine.policy.nativeExitPhase
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.PolicyProgram
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsExpertStatusTest {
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture(routeCheck = {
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
        ExpertControlFixture(physicalExits = listOf(physical)).use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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

    @Test fun missingOrStringRunningValuesRequestAnotherPollAndCannotDeclareTheTunnelLost() = runBlocking {
        val queue = Channel<ExpertBackendEvent>(Channel.UNLIMITED)
        ExpertControlFixture().use { fixture ->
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

    @Test fun delayedInterfaceDiagnosticsCannotRestoreTheLastInterfaceAfterStop() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        ExpertControlFixture(
            output = TestExpertOutput(
                log = { line ->
                    if ("ev=underlay_bound" in line) {
                        entered.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                },
            ),
        ).use { fixture ->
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
        val lines = CopyOnWriteArrayList<String>()
        val queue = Channel<ExpertBackendEvent>(Channel.UNLIMITED)
        ExpertControlFixture(output = TestExpertOutput(log = { lines += it })).use { fixture ->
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
}
