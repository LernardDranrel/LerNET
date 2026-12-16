package app.lernet.engine

import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.net.BackupProbeResult
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.VpnStatus
import com.google.common.truth.Truth.assertThat
import java.net.SocketTimeoutException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionFailoverTest : SimpleControllerFixture() {
    @Test
    fun groupFailoverProbesAndLoadsTheSelectedProfile() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val first = sampleProfile()
        val second = first.copy(
            id = "p2",
            name = "резерв",
            selectedOutboundId = "out-2",
            outbounds = first.outbounds.map {
                it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", "backup.example.com"))
            },
        )
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id -> if (id == "out-2") second to catchAllNodes().map { it.copy(profileId = "p2") } else null },
            onSelected = { selected = it.profileId },
        )
        controller.updateSettings(
            reconnect = ReconnectSettings(maxAttempts = 1),
            failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2")),
        )
        controller.connect(
            first,
            catchAllNodes(),
            RunMode.FULL_VPN,
            settings = ConnectionSettings(
                defaults = EngineDefaults(tunMtu = 1380, directDnsServer = "9.9.9.9"),
            ),
        )
        runCurrent()
        controller.onEngineSignal(ConnectionCause.DialFailure("network down"))
        runCurrent()
        assertThat(selected).isEqualTo("p2")
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p2")
        assertThat(controller.snapshot.value.activeOutboundId).isEqualTo("out-2")
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.banner?.groupName).isEqualTo("Резерв")
        val shown = requireNotNull(controller.snapshot.value.banner)
        controller.dismissBanner(shown.copy())
        assertThat(controller.snapshot.value.banner).isSameInstanceAs(shown)
        controller.dismissBanner(shown)
        assertThat(controller.snapshot.value.banner).isNull()
        engine.emit(EngineEvent.Status(10, 30, 10, 30, 1))
        runCurrent()
        assertThat(controller.snapshot.value.banner).isNull()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(engine.startedConfigs).hasSize(2)
        engine.startedConfigs.forEach { config ->
            assertThat(config).contains("\"mtu\":1380")
            assertThat(config).contains("9.9.9.9")
        }
    }

    @Test
    fun deadConfigWithLiveNetworkSwitchesWithoutRetryBurst() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val first = sampleProfile()
        val second = first.copy(
            id = "p2", name = "резерв", selectedOutboundId = "out-2",
            outbounds = first.outbounds.map {
                it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", "backup.example.com"))
            }
        )
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id -> if (id == "out-2") second to catchAllNodes().map { it.copy(profileId = "p2") } else null },
            onSelected = { selected = it.profileId },
        )
        controller.updateSettings(
            ReconnectSettings(maxAttempts = 5), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2"))
        )
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(selected).isEqualTo("p2")
        assertThat(engine.startCount).isEqualTo(2)
    }

    @Test
    fun failoverTriesTheBackupVerifiedInBackgroundFirst() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val first = sampleProfile()
        fun backup(n: Int) = first.copy(
            id = "p$n", name = "резерв $n", selectedOutboundId = "out-$n",
            outbounds = first.outbounds.map {
                it.copy(id = "out-$n", singBoxJson = it.singBoxJson.replace("example.com", "b$n.example.com"))
            }
        )
        val checked = mutableListOf<String>()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            probes = ProbeResponses(
                backupProbe = { endpoint, _, userAsked ->
                    assertThat(userAsked).isFalse()
                    checked += endpoint.host
                    BackupProbeResult(ok = endpoint.host.startsWith("b3"), latencyMs = 50, throughTunnel = true)
                },
            ),
        )
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id ->
                when (id) {
                    "out-2" -> backup(2) to catchAllNodes().map { it.copy(profileId = "p2") }
                    "out-3" -> backup(3) to catchAllNodes().map { it.copy(profileId = "p3") }
                    else -> null
                }
            },
            onSelected = { selected = it.profileId },
        )
        controller.updateSettings(
            ReconnectSettings(maxAttempts = 5), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2", "out-3"))
        )
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        testScheduler.advanceTimeBy(2_100)
        runCurrent()
        // One at a time, in rotation, never the active config.
        assertThat(checked).containsExactly("b2.example.com", "b3.example.com").inOrder()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(selected).isEqualTo("p3")
    }

    @Test
    fun whenEveryBackupIsDownTheSnapshotListsWhatWasTried() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(standbyProbe = { Result.failure(SocketTimeoutException("timeout")) })
        val first = sampleProfile()
        fun backup(n: Int) = first.copy(
            id = "p$n", name = "резерв $n", selectedOutboundId = "out-$n",
            outbounds = first.outbounds.map {
                it.copy(id = "out-$n", singBoxJson = it.singBoxJson.replace("example.com", "b$n.example.com"))
            }
        )
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000),
            probes = ProbeResponses(
                dialer = OutboundDialer { target, _ ->
                    if (target.host.startsWith("b")) Result.failure(SocketTimeoutException("timeout")) else Result.success(Unit)
                },
            ),
        )

        controller.setFailoverHandlers(
            resolve = { id ->
                when (id) {
                    "out-2" -> backup(2) to catchAllNodes().map { it.copy(profileId = "p2") }
                    "out-3" -> backup(3) to catchAllNodes().map { it.copy(profileId = "p3") }
                    else -> null
                }
            },
            onSelected = {},
        )
        controller.updateSettings(
            ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2", "out-3"))
        )
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        testScheduler.advanceTimeBy(5_000)
        runCurrent()
        val tried = controller.snapshot.value.tried
        assertThat(tried).isNotNull()
        assertThat(tried!!.attempts.map { it.name }).containsAtLeast("резерв 2", "резерв 3")
        // The config that failed first is listed first, with its own reason.
        assertThat(tried.attempts.first().name).isEqualTo(first.name)
        assertThat(tried.attempts.first().reason).isEqualTo("сервер отвечает, но трафик через него не идёт")
        assertThat(tried.attempts.single { it.name == "резерв 2" }.reason).isEqualTo("нет ответа · время истекло")
        assertThat(controller.snapshot.value.state).isNotEqualTo(ConnectionState.DISCONNECTED)
        // A DNS answer alone cannot prove that the configured exit has recovered.
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        assertThat(controller.snapshot.value.tried).isEqualTo(tried)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("restored", 40))))
        engine.emit(EngineEvent.Status(10, 40, 10, 40, 1))
        runCurrent()
        assertThat(controller.snapshot.value.tried).isNull()
    }

    @Test
    fun noNetworkHoldsTheConfigAndSaysSo() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var online = true
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000), underlayAvailable = { online }
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        online = false
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(engine.startCount).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(controller.snapshot.value.waitingForNetwork).isFalse()
    }

    @Test
    fun deadConfigChecksBackupsThroughTheRunningCoreAndSwitchesToOneThatAnswers() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(standbyProbe = { tag ->
            if (tag == "standby-2") Result.success(120) else Result.failure(SocketTimeoutException("timeout"))
        })
        val first = sampleProfile()
        fun backup(n: Int) = first.copy(
            id = "p$n", name = "резерв $n", selectedOutboundId = "out-$n",
            outbounds = first.outbounds.map {
                it.copy(id = "out-$n", singBoxJson = it.singBoxJson.replace("example.com", "b$n.example.com"))
            }
        )
        val dialed = mutableListOf<String>()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000),
            probes = ProbeResponses(
                dialer = OutboundDialer { target, _ ->
                    dialed += target.host
                    Result.success(Unit)
                },
            ),
        )
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id ->
                when (id) {
                    "out-2" -> backup(2) to catchAllNodes().map { it.copy(profileId = "p2") }
                    "out-3" -> backup(3) to catchAllNodes().map { it.copy(profileId = "p3") }
                    else -> null
                }
            },
            onSelected = { selected = it.profileId },
        )
        controller.updateSettings(
            ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2", "out-3"))
        )
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        // The backups ride along in the core as standby outbounds, not used by any route.
        assertThat(engine.startedConfigs.single()).contains("\"standby-")
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        suspend fun seeReply(id: String) {
            engine.emit(EngineEvent.Connections(true, listOf(proxyRow(id, 0))))
            engine.emit(EngineEvent.Connections(false, listOf(proxyRow(id, 77))))
            engine.emit(EngineEvent.Status(64, 77, 64, 77, 1))
            runCurrent()
        }
        seeReply("initial")
        assertThat(controller.sessionTrail.latest.value?.status).isEqualTo(VpnStatus.ONLINE)
        val dialsBefore = dialed.size
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        // A real handshake through the core, one candidate at a time; no bare TCP dial.
        assertThat(engine.probedTags.filter { it.startsWith("standby-") }).containsExactly("standby-1", "standby-2").inOrder()
        // The only dial after that is the new config's own start, never the dead candidate.
        assertThat(dialed.drop(dialsBefore)).doesNotContain("b2.example.com")
        assertThat(selected).isEqualTo("p3")
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.sessionTrail.snapshot().none { it.changedExit }).isTrue()
        seeReply("new")
        val change = controller.sessionTrail.snapshot().single { it.changedExit }
        assertThat(change.exitId).isEqualTo("p3")
        assertThat(change.exitName?.text).isEqualTo("резерв 3")
        assertThat(change.downBps).isNull()
        // The dead config rests before it may be tried again; the dead backup too.
        assertThat(controller.penalties.isResting("out-1", testScheduler.currentTime)).isTrue()
        assertThat(controller.penalties.isResting("out-2", testScheduler.currentTime)).isTrue()
        assertThat(controller.penalties.isResting("out-3", testScheduler.currentTime)).isFalse()
    }

    @Test
    fun whenNoBackupAnswersThroughTheCoreTheCoreIsKept() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(standbyProbe = { Result.failure(SocketTimeoutException("timeout")) })
        val first = sampleProfile()
        val second = first.copy(
            id = "p2", name = "резерв", selectedOutboundId = "out-2",
            outbounds = first.outbounds.map {
                it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", "b2.example.com"))
            }
        )
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000)
        )
        controller.setFailoverHandlers(
            resolve = { id -> if (id == "out-2") second to catchAllNodes().map { it.copy(profileId = "p2") } else null },
            onSelected = {},
        )
        controller.updateSettings(
            ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2"))
        )
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        // A second death report right away does not check the same resting backup again (no A↔B loop).
        val probes = engine.probedTags.size
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(engine.probedTags.size).isEqualTo(probes)
        assertThat(engine.startCount).isEqualTo(1)
    }
}
