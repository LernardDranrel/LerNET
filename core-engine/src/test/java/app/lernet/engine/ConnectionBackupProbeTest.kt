package app.lernet.engine

import app.lernet.engine.net.BackupProbeResult
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.ReconnectSettings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionBackupProbeTest : SimpleControllerFixture() {
    @Test
    fun withdrawingPermissionDuringTheBackgroundReadDoesNotContactTheOldBackup() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val checked = mutableListOf<String>()
        val owner = controller(
            this,
            RecordingBoxEngine(),
            2_500,
            probes = ProbeResponses(
                backupProbe = { endpoint, _, _ ->
                    checked += endpoint.host
                    BackupProbeResult(ok = true, latencyMs = 65, throughTunnel = false)
                },
            ),
        )
        var withdraw = false
        owner.setFailoverHandlers(
            read = { ids ->
                if (withdraw) owner.updateSettings(ReconnectSettings(), false, null)
                profiles.filterKeys { it in ids }
            },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = {},
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        withdraw = true
        advanceTimeBy(2_100)
        runCurrent()
        assertThat(checked).isEmpty()
        assertThat(owner.diagnostics.folderReadings(profiles.values.toList()).servers).doesNotContainKey("p2")
        owner.disconnect()
    }

    @Test
    fun withdrawingPermissionInFlightRetiresOnlyThatMeasurement() = runTest(dispatcher) {
        val profiles = backupProfiles()
        lateinit var owner: ConnectionController
        var checks = 0
        owner = controller(
            this,
            RecordingBoxEngine(),
            2_500,
            probes = ProbeResponses(
                backupProbe = { _, _, _ ->
                    if (++checks == 1) {
                        owner.updateSettings(ReconnectSettings(), false, null)
                        owner.enableBackups(profiles)
                    }
                    BackupProbeResult(ok = true, latencyMs = 65, throughTunnel = false)
                },
            ),
        )
        owner.setFailoverHandlers(
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = {},
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        advanceTimeBy(2_100)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        val readings = owner.diagnostics.folderReadings(profiles.values.toList())
        assertThat(readings.servers.keys).containsExactly("p3")
        assertThat(readings.resting).isEmpty()
        owner.disconnect()
    }

    private fun verifyInterruptedStandby(returnFailure: Boolean) = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine(standbyProbe = { tag ->
            if (tag == "standby-1") {
                val interrupted = CancellationException("Only the first probe ended")
                if (!returnFailure) throw interrupted
                Result.failure(interrupted)
            } else {
                Result.success(87)
            }
        })
        val controller = controller(this, engine, 2_500)
        val chosen = mutableListOf<String>()
        controller.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = { chosen += it.profileId },
        )
        controller.enableBackups(profiles)
        controller.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(engine.probedTags).containsExactly("standby-1", "standby-2").inOrder()
        assertThat(chosen).containsExactly("p3")
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p3")
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        val observations = controller.diagnostics.folderReadings(profiles.values.toList())
        assertThat(observations.paths).doesNotContainKey("p2")
        assertThat(observations.resting).doesNotContain("p2")
        controller.disconnect()
    }

    @Test
    fun aStoppedStandbyCheckLetsTheNextExitAnswerWithoutBlamingTheInterruptedOne() =
        verifyInterruptedStandby(returnFailure = false)

    @Test
    fun aCancelledResultFromAStandbyDoesNotCountAsADownExit() = verifyInterruptedStandby(returnFailure = true)

    @Test
    fun losingTheOptionalBackupSnapshotDoesNotCancelTheUserStartOrFreezeTheRecoveryRound() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        var reads = 0
        controller.setFailoverHandlers(
            read = {
                reads++
                throw CancellationException("Only the folder read stopped")
            },
            resolve = { error("Do not switch to a stale copy") },
            onSelected = { error("No candidate was verified") },
        )
        controller.enableBackups(profiles)
        controller.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(reads).isEqualTo(2)
        assertThat(controller.snapshot.value.activeOutboundId).isEqualTo("out-1")
        assertThat(controller.snapshot.value.nextCheckAtMs).isNotNull()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        controller.disconnect()
    }

    @Test
    fun losingTheRulesOfTheWinnerClearsTheSwitchAndSchedulesARecheckOfTheOriginal() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        var lookups = 0
        controller.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = {
                lookups++
                throw CancellationException("Only the rules lookup stopped")
            },
            onSelected = { error("Rules were not loaded") },
        )
        controller.enableBackups(profiles)
        controller.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(lookups).isEqualTo(1)
        val current = controller.snapshot.value
        assertThat(current.activeOutboundId).isEqualTo("out-1")
        assertThat(current.activeProfileId).isEqualTo("p1")
        assertThat(current.banner).isNull()
        assertThat(current.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(current.nextCheckAtMs).isNotNull()
        assertThat(engine.stopCount).isEqualTo(0)
        controller.disconnect()
        advanceTimeBy(600_000)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun anInterruptedBackgroundCheckDoesNotStopRotationOrProduceAReading() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val checked = mutableListOf<String>()
        val controller = controller(
            this,
            RecordingBoxEngine(),
            2_500,
            probes = ProbeResponses(
                backupProbe = { endpoint, _, _ ->
                    checked += endpoint.host
                    if (checked.size == 1) throw CancellationException("First check interrupted")
                    BackupProbeResult(ok = true, latencyMs = 65, throughTunnel = false)
                },
            ),
        )
        controller.setFailoverHandlers(
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = {},
        )
        controller.enableBackups(profiles)
        controller.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        advanceTimeBy(2_100)
        runCurrent()
        assertThat(checked).containsExactly("b2.example.com", "b3.example.com").inOrder()
        val observations = controller.diagnostics.folderReadings(profiles.values.toList())
        assertThat(observations.servers).doesNotContainKey("p2")
        assertThat(observations.servers).containsKey("p3")
        controller.disconnect()
    }

    @Test fun standbyPreparationReadsOneSnapshotAndOnlyTheVerifiedWinnerLoadsRules() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val first = sampleProfile()
        val candidate = first.copy(
            id = "p2", selectedOutboundId = "out-2",
            outbounds = first.outbounds.map {
                it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", "backup.example.com"))
            }
        )
        val controller = controller(this, engine, 2500)
        val snapshots = mutableListOf<Int>()
        val winners = mutableListOf<String>()
        val members = (1..800).map { "out-$it" }
        controller.setFailoverHandlers(
            read = { ids ->
                snapshots += ids.size
                listOf(first, candidate).associateBy { it.selectedOutboundId }.filterKeys { it in ids }
            },
            resolve = { id ->
                winners += id
                if (id == "out-2") candidate to catchAllNodes().map { it.copy(profileId = "p2") } else null
            },
            onSelected = {},
        )
        controller.updateSettings(ReconnectSettings(maxAttempts = 1), true, ManualFailoverGroup("g", "Выбор", members))
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(snapshots).containsExactly(800)
        assertThat(winners).isEmpty()
        controller.onEngineSignal(ConnectionCause.DialFailure("test"))
        runCurrent()
        assertThat(winners).containsExactly("out-2")
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p2")
        assertThat(snapshots.size).isAtMost(3)
    }

    @Test fun changingAStoredBackupMustNotProveItByTheOldInstalledServerOrTcp() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2500)
        val primary = sampleProfile()
        fun backup(host: String) = primary.copy(
            id = "p2", selectedOutboundId = "out-2",
            outbounds = primary.outbounds.map { it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", host)) }
        )
        var candidate = backup("a.example.com")
        controller.setFailoverHandlers({ candidate to catchAllNodes() }, { error("Switched to an unverified server") })
        controller.updateSettings(ReconnectSettings(), true, ManualFailoverGroup("g", "Папка", listOf("out-1", "out-2")))
        controller.connect(primary, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        candidate = backup("b.example.com")
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo(primary.id)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.probedTags).isEmpty()
        assertThat(controller.diagnostics.folderReadings(listOf(candidate)).paths).isEmpty()
        assertThat(controller.diagnostics.folderReadings(listOf(candidate)).resting).isEmpty()
    }
}
