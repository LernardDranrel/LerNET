package app.lernet.engine

import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.VpnStatus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionBackupOwnershipTest : SimpleControllerFixture() {
    private enum class DuringPause { ALLOWED, WITHDRAWN, REPLY, NETWORK, STOP }

    @Test fun delayedBackupDoesNotChangeTheSelectionOrStartAfterRevocation() = verifyDeferredWinner(DuringPause.WITHDRAWN)

    @Test fun aBudgetedReplacementGetsExactlyOneStartWhenPermissionRemainsCurrent() = verifyDeferredWinner(DuringPause.ALLOWED)

    @Test fun aReplyFromTheMainRouteKeepsItDuringTheWaitForABackup() = verifyDeferredWinner(DuringPause.REPLY)

    @Test fun anotherNetworkCannotInheritAPendingBackupActivation() = verifyDeferredWinner(DuringPause.NETWORK)

    @Test fun manualStopDuringThePauseDoesNotLeaveABackupForRestart() = verifyDeferredWinner(DuringPause.STOP)

    private fun verifyDeferredWinner(at: DuringPause) = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine(standbyProbe = { Result.success(87) })
        val persisted = mutableListOf<String?>()
        val chosen = mutableListOf<String>()
        var online = true
        val owner = controller(this, engine, 2_500, underlayAvailable = { online }, persist = { record, publication ->
            publication.publish { persisted += record?.profileId }
        })
        owner.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = { chosen += it.profileId },
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        val outbound = requireNotNull(profiles.getValue("out-2").selectedOutbound())
        val key = requireNotNull(HandshakeKey.fromOutboundJson(outbound.singBoxJson))
        repeat(2) { assertThat(owner.diagnostics.takeBudget(key)).isTrue() }
        owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        verifyWaiting(owner, engine, key, chosen, persisted)
        when (at) {
            DuringPause.WITHDRAWN -> {
                owner.updateSettings(ReconnectSettings(), false, null)
                owner.enableBackups(profiles)
            }
            DuringPause.REPLY -> {
                engine.emit(EngineEvent.Connections(true, listOf(proxyRow("restored", 0))))
                engine.emit(EngineEvent.Connections(false, listOf(proxyRow("restored", 55))))
                engine.emit(EngineEvent.Status(64, 55, 64, 55, 1))
            }
            DuringPause.NETWORK -> {
                online = false
                owner.onUnderlayLost()
                online = true
                owner.onUnderlayRestored()
            }
            DuringPause.STOP -> owner.disconnect()
            DuringPause.ALLOWED -> Unit
        }
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(owner.snapshot.value.reserveNotBeforeMs).isNull()
        assertThat(owner.snapshot.value.vpnStatus).isNotEqualTo(VpnStatus.RESERVE_WAIT)
        if (at != DuringPause.ALLOWED) {
            if (at == DuringPause.STOP) {
                assertThat(owner.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
                assertThat(persisted.last()).isNull()
            } else {
                assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p1")
            }
            assertThat(engine.startCount).isEqualTo(1)
            assertThat(chosen).isEmpty()
            assertThat(persisted).doesNotContain("p2")
        } else {
            assertThat(engine.startCount).isEqualTo(2)
            assertThat(chosen).containsExactly("p2")
            assertThat(persisted).containsExactly("p1", "p2").inOrder()
            assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p2")
            assertThat(owner.handshakeBudget.used(key, 60_000)).isEqualTo(1)
        }
        owner.disconnect()
    }

    private fun verifyWaiting(
        owner: ConnectionController,
        engine: RecordingBoxEngine,
        key: HandshakeKey,
        chosen: List<String>,
        persisted: List<String?>,
    ) {
        assertThat(engine.probedTags).hasSize(1)
        assertThat(owner.diagnostics.budgetWaitMs(key)).isEqualTo(60_000)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(chosen).isEmpty()
        assertThat(persisted).containsExactly("p1")
        assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p1")
        assertThat(owner.snapshot.value.banner).isNull()
        assertThat(owner.snapshot.value.nextCheckAtMs).isEqualTo(60_000L)
        assertThat(owner.snapshot.value.reserveNotBeforeMs).isEqualTo(60_000L)
        assertThat(owner.snapshot.value.vpnStatus).isEqualTo(VpnStatus.RESERVE_WAIT)
    }

    private enum class RevisionAt {
        LIBRARY,
        CHECK,
        SAME,
        RULES,
        ASSEMBLY;

        val beforeProof: Boolean get() = this == LIBRARY || this == CHECK

        fun cycleOnRead(reads: Int): Boolean = this == LIBRARY || this == ASSEMBLY && reads == 2
    }

    @Test
    fun restoringAutomaticSwitchingDoesNotRestoreAPreviouslyWithdrawnCheck() = verifyOwnershipChange(RevisionAt.CHECK)

    @Test
    fun aSettingsRefreshWithIdenticalMembersKeepsTheCheck() = verifyOwnershipChange(RevisionAt.SAME)

    @Test
    fun disablingTheFolderWhileRulesLoadLeavesTheHealthySpareUntouched() = verifyOwnershipChange(RevisionAt.RULES)

    @Test
    fun anOldGroupCannotBeProbedAfterTheLibraryHasBeenRead() = verifyOwnershipChange(RevisionAt.LIBRARY)

    @Test
    fun changingTheFolderWhilePreparingTheNewConfigStillProtectsTheOriginal() = verifyOwnershipChange(RevisionAt.ASSEMBLY)

    private fun verifyOwnershipChange(at: RevisionAt) = runTest(dispatcher) {
        val profiles = backupProfiles()
        lateinit var owner: ConnectionController
        var cycled = false
        fun cycle() {
            if (cycled) return
            cycled = true
            if (at != RevisionAt.SAME) owner.updateSettings(ReconnectSettings(), false, null)
            owner.enableBackups(profiles)
        }
        val engine = RecordingBoxEngine(standbyProbe = {
            if (at == RevisionAt.CHECK || at == RevisionAt.SAME) cycle()
            Result.success(87)
        })
        owner = controller(this, engine, 2_500)
        val chosen = mutableListOf<String>()
        var recovering = false
        var reads = 0
        owner.setFailoverHandlers(
            read = { ids ->
                if (recovering) {
                    reads++
                    if (at.cycleOnRead(reads)) cycle()
                }
                profiles.filterKeys { it in ids }
            },
            resolve = { id ->
                if (at == RevisionAt.RULES) cycle()
                profiles[id]?.let { it to rulesFor(it) }
            },
            onSelected = { chosen += it.profileId },
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        recovering = true
        owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(cycled).isTrue()
        if (at == RevisionAt.SAME) {
            assertThat(chosen).containsExactly("p2")
            assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p2")
        } else {
            assertThat(chosen).isEmpty()
            assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p1")
            assertThat(owner.snapshot.value.activeOutboundId).isEqualTo("out-1")
            assertThat(owner.snapshot.value.banner).isNull()
            assertThat(engine.startCount).isEqualTo(1)
            assertThat(engine.stopCount).isEqualTo(0)
            val readings = owner.diagnostics.folderReadings(profiles.values.toList())
            assertThat(readings.resting).doesNotContain("p2")
            if (at.beforeProof) {
                assertThat(readings.paths).doesNotContainKey("p2")
                if (at == RevisionAt.LIBRARY) assertThat(engine.probedTags).isEmpty()
                owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("still unavailable"))
                runCurrent()
                assertThat(chosen).containsExactly("p2")
                assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p2")
            }
        }
        owner.disconnect()
    }
}
