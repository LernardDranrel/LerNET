package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.desktop.expert.displayId
import app.lernet.engine.policy.ExpertExitCommand
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertStateUncertainException
import app.lernet.engine.policy.PolicyPhysicalExit
import app.lernet.engine.policy.TunIdentity
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.PolicyProgram
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A fake process and loopback protocol server; no application, service, driver or TUN is created. */
class WindowsExpertBackendTest {

    @Test fun ownRequestsWaitFromSimpleReleaseThroughTheFinalWindowsRouteCheck() = runBlocking {
        val proxy = AppTraffic.Route.Through(LocalProxyAccess(34523, "app", "fixture"))
        val observed = CopyOnWriteArrayList<AppTraffic.Route>()
        fun observe() {
            observed.add(AppTraffic.route)
        }
        try {
            AppTraffic.set(proxy)
            val old = AppTraffic.bind()
            ExpertControlFixture(
                handover = TestExpertHandover(
                    reserve = {
                        observe()
                        AppTraffic.set(AppTraffic.Route.Direct)
                        observe()
                    },
                    permit = { observe() },
                    revoke = ::observe,
                ),
                routeCheck = {
                    observe()
                    null
                },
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
            ExpertControlFixture(
                handover = TestExpertHandover(
                    reserve = { AppTraffic.set(AppTraffic.Route.Direct) },
                    release = {
                        observed.add(AppTraffic.route)
                        AppTraffic.set(proxy)
                        observed.add(AppTraffic.route)
                    },
                ),
                routeCheck = {
                    observed.add(AppTraffic.route)
                    "Маршрут не подтверждён"
                },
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
        ExpertControlFixture(routeCheck = { "Windows выбрала другой VPN" }).use { fixture ->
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
        ExpertControlFixture(
            handover = TestExpertHandover(permit = { error("Разрешение общего TUN не подтверждено") }),
        ).use { fixture ->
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
        ExpertControlFixture(
            handover = TestExpertHandover(
                permit = { ack ->
                    if (ack.revision == 1L) {
                        entered.countDown()
                        check(continuePermit.await(10, TimeUnit.SECONDS))
                    }
                },
            ),
        ).use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture(physicalExits = listOf(exit)).use { fixture ->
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
        ExpertControlFixture(physicalExits = listOf(exit)).use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture(prepare = { directory ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture().use { fixture ->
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
        ExpertControlFixture(
            handover = TestExpertHandover(
                revoke = { check(!failRevocation.get()) { "guardian did not confirm revocation" } },
            ),
        ).use { fixture ->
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

    @Test fun aRepeatedStopForThePreviousTunnelCannotKillTheNextNegotiation() = runBlocking {
        ExpertControlFixture().use { fixture ->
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

    @Test fun anOldStartNeverRetiresAReplacementAfterThePhysicalAdapterReturns() = runBlocking {
        val valid = AtomicBoolean(true)
        ExpertControlFixture(
            handover = TestExpertHandover(admission = valid::get),
            physical = {
                valid.set(false)
                "Ethernet"
            },
        ).use { fixture ->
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
        ExpertControlFixture(handover = TestExpertHandover(admission = valid::get, permit = { valid.set(false) })).use { fixture ->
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
}
