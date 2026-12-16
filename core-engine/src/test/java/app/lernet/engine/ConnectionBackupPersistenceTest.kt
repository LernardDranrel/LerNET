package app.lernet.engine

import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.TunnelReachability
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionBackupPersistenceTest : SimpleControllerFixture() {
    @Test
    fun aDelayedSaveCannotClaimASecondStartOfTheVerySameBackup() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        val writes = mutableListOf<String>()
        val claims = mutableListOf<FailoverSelection>()
        controller.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = { change ->
                claims += change
                delay(2_000)
                if (change.stillCurrent()) writes += change.profileId
            },
        )
        controller.enableBackups(profiles, selectedAsFolder = true)
        controller.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        val claim = claims.single()
        assertThat(claim.previousId).isEqualTo("p1")
        assertThat(claim.profileId).isEqualTo("p2")
        assertThat(claim.folderId).isEqualTo("g")
        assertThat(claim.mode).isEqualTo(RunMode.FULL_VPN)
        assertThat(claim.stillCurrent()).isTrue()
        val backup = profiles.getValue("out-2")
        controller.connect(backup, rulesFor(backup), RunMode.FULL_VPN)
        runCurrent()
        advanceTimeBy(2_100)
        runCurrent()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p2")
        assertThat(claim.stillCurrent()).isFalse()
        assertThat(writes).isEmpty()
        controller.disconnect()
    }

    @Test
    fun aWriteErrorKeepsTheVerifiedExitAndDoesNotClaimItWasSaved() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        controller.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = { change ->
                assertThat(change.folderId).isNull()
                throw IOException("storage unavailable")
            },
        )
        controller.enableBackups(profiles)
        controller.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p2")
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        val notice = requireNotNull(controller.snapshot.value.banner)
        assertThat(notice.selectionWriteFailed).isTrue()
        controller.dismissBanner(notice)
        assertThat(controller.snapshot.value.banner).isNull()
        assertThat(engine.stopCount).isEqualTo(0)
        controller.disconnect()
    }

    @Test
    fun aDelayedInventoryRefusalCannotUndoAnUnrelatedStart() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        var loading = false
        controller.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = {
                loading = true
                delay(2_000)
                throw CancellationException("Only the storage read stopped")
            },
            onSelected = { error("Old winner reached the settings") },
        )
        controller.enableBackups(profiles)
        controller.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(loading).isTrue()
        val chosen = profiles.getValue("out-3")
        controller.connect(chosen, rulesFor(chosen), RunMode.PROXY)
        runCurrent()
        advanceTimeBy(2_100)
        runCurrent()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p3")
        assertThat(controller.snapshot.value.mode).isEqualTo(RunMode.PROXY)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.banner).isNull()
        assertThat(engine.startCount).isEqualTo(2)
        controller.disconnect()
    }

    @Test fun noPublishedSwitchOrServiceRestartIfTheReplacementCannotBePersisted() =
        verifyReservationFailure(afterPublication = false)

    @Test fun anInterruptedSessionWriteCannotLeaveTheWrongCassetteForRecovery() =
        verifyReservationFailure(afterPublication = true)

    private fun verifyReservationFailure(afterPublication: Boolean) = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine(standbyProbe = { Result.success(87) })
        var persisted: SimpleSessionConfig? = null
        var attempted = false
        val owner = controller(this, engine, 2_500, persist = { record, publication ->
            val replacing = record?.profileId == "p2"
            if (replacing) attempted = true
            val result = publication.publish {
                if (replacing && !afterPublication) throw IOException("private storage path")
                persisted = record
            }
            if (replacing && afterPublication) throw IOException("private storage path")
            result
        })
        val chosen = mutableListOf<String>()
        owner.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = { chosen += it.profileId },
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        val original = owner.snapshot.value
        val first = requireNotNull(persisted)
        val session = owner.intentEpoch
        owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(attempted).isTrue()
        assertThat(persisted).isEqualTo(first)
        assertThat(owner.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(owner.snapshot.value.counterGeneration).isEqualTo(original.counterGeneration)
        assertThat(owner.intentEpoch).isEqualTo(session)
        assertThat(owner.snapshot.value.activeOutboundId).isEqualTo("out-1")
        assertThat(owner.snapshot.value.banner).isNull()
        val report = requireNotNull(owner.snapshot.value.tried)
        assertThat(report.attempts.last().reason).contains("не удалось сохранить")
        assertThat(report.toString()).doesNotContain("private storage path")
        assertThat(owner.diagnostics.folderReadings(profiles.values.toList()).resting).doesNotContain("p2")
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("restored", 0))))
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("restored", 55))))
        engine.emit(EngineEvent.Status(64, 55, 64, 55, 1))
        runCurrent()
        assertThat(owner.snapshot.value.reachability).isEqualTo(TunnelReachability.VERIFIED)
        assertThat(owner.snapshot.value.tried).isNull()
        assertThat(chosen).isEmpty()
        assertThat(engine.stopCount).isEqualTo(0)
        assertThat(engine.startCount).isEqualTo(1)
        owner.disconnect()
    }

    @Test fun aPrimaryReplyDuringRoutePreparationKeepsBothTheSessionAndItsCounters() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine(standbyProbe = { Result.success(87) })
        val saved = mutableListOf<String?>()
        val owner = controller(this, engine, 2_500, persist = { record, publication ->
            publication.publish { saved += record?.profileId }
        })
        val lookup = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val chosen = mutableListOf<String>()
        owner.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id ->
                lookup.complete(Unit)
                resume.await()
                profiles[id]?.let { it to rulesFor(it) }
            },
            onSelected = { chosen += it.profileId },
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        val original = owner.snapshot.value
        val session = owner.intentEpoch
        owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(lookup.isCompleted).isTrue()
        val pending = owner.snapshot.value
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("restored", 0))))
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("restored", 55))))
        engine.emit(EngineEvent.Status(64, 55, 64, 55, 1))
        runCurrent()
        resume.complete(Unit)
        runCurrent()
        assertThat(pending.activeOutboundId).isEqualTo("out-1")
        assertThat(pending.banner).isNull()
        assertThat(pending.counterGeneration).isEqualTo(original.counterGeneration)
        assertThat(saved).containsExactly("p1")
        assertThat(chosen).isEmpty()
        assertThat(owner.intentEpoch).isEqualTo(session)
        assertThat(owner.snapshot.value.activeOutboundId).isEqualTo("out-1")
        assertThat(owner.snapshot.value.reachability).isEqualTo(TunnelReachability.VERIFIED)
        assertThat(engine.stopCount).isEqualTo(0)
        assertThat(engine.startCount).isEqualTo(1)
        owner.disconnect()
    }

    private enum class DuringFlush { REPLY, STOP, FAILURE, ALLOW }

    @Test fun primaryRepliesCanStillCancelAReplacementWhileItsReceiptIsBeingFlushed() =
        verifySlowDisk(DuringFlush.REPLY)

    @Test fun manualStopDoesNotWaitForAnUnpublishedReceipt() = verifySlowDisk(DuringFlush.STOP)

    @Test fun anInterruptedFlushShowsTheRealReasonWithoutRetiringTheSession() = verifySlowDisk(DuringFlush.FAILURE)

    @Test fun aFlushedReceiptOnlyBecomesActiveOnce() = verifySlowDisk(DuringFlush.ALLOW)

    private class SlowSessionStore(private val at: DuringFlush) : SessionPersistence {
        val writing = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val saved = mutableListOf<String?>()

        private suspend fun flush() {
            writing.complete(Unit)
            resume.await()
            if (at == DuringFlush.FAILURE) throw IOException("disk full")
        }

        override suspend fun prepare(config: SimpleSessionConfig, ready: suspend (SessionCommit) -> Unit) {
            if (config.profileId == "p2") flush()
            ready { publication -> publication.publish { saved += config.profileId } }
        }

        override suspend fun write(config: SimpleSessionConfig?, publication: SessionPublication): Boolean {
            if (config?.profileId == "p2") flush()
            return publication.publish { saved += config?.profileId }
        }

        fun checkSaved(allowed: Boolean, stopped: Boolean) {
            val expected = when {
                stopped -> listOf("p1", null)
                allowed -> listOf("p1", "p2")
                else -> listOf("p1")
            }
            assertThat(saved).containsExactlyElementsIn(expected).inOrder()
        }
    }

    private fun verifySlowDisk(at: DuringFlush) = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine(standbyProbe = { Result.success(87) })
        val disk = SlowSessionStore(at)
        val owner = controller(this, engine, 2_500, persist = disk)
        val chosen = mutableListOf<String>()
        owner.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = { chosen += it.profileId },
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        val original = owner.snapshot.value
        owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(disk.writing.isCompleted).isTrue()
        val stop = if (at == DuringFlush.STOP) async { owner.disconnect() } else null
        if (at == DuringFlush.REPLY) {
            engine.emit(EngineEvent.Connections(true, listOf(proxyRow("restored", 0))))
            engine.emit(EngineEvent.Connections(false, listOf(proxyRow("restored", 55))))
            engine.emit(EngineEvent.Status(64, 55, 64, 55, 1))
        }
        runCurrent()
        val before = owner.snapshot.value
        val stopped = stop?.isCompleted
        disk.resume.complete(Unit)
        runCurrent()
        stop?.await()
        when (at) {
            DuringFlush.STOP -> {
                assertThat(stopped).isTrue()
                assertThat(before.state).isEqualTo(ConnectionState.DISCONNECTED)
            }
            DuringFlush.ALLOW -> assertThat(chosen).containsExactly("p2")
            DuringFlush.REPLY -> assertThat(before.reachability).isEqualTo(TunnelReachability.VERIFIED)
            DuringFlush.FAILURE -> assertThat(owner.snapshot.value.tried).isNotNull()
        }
        disk.checkSaved(allowed = at == DuringFlush.ALLOW, stopped = at == DuringFlush.STOP)
        if (at != DuringFlush.ALLOW) assertThat(chosen).isEmpty()
        if (at == DuringFlush.REPLY || at == DuringFlush.FAILURE) {
            assertThat(owner.snapshot.value.counterGeneration).isEqualTo(original.counterGeneration)
        }
        assertThat(engine.startCount).isEqualTo(if (at == DuringFlush.ALLOW) 2 else 1)
        owner.disconnect()
    }

    @Test fun withdrawalAtPublicationNeverReplacesTheSessionFile() = verifyDeferredPersistence(after = false)

    @Test fun withdrawalBeforeTheWriterReturnsRestoresTheOriginalSession() = verifyDeferredPersistence(after = true)

    private fun verifyDeferredPersistence(after: Boolean) = runTest(dispatcher) {
        val profiles = backupProfiles()
        val engine = RecordingBoxEngine(standbyProbe = { Result.success(87) })
        lateinit var owner: ConnectionController
        var persisted: SimpleSessionConfig? = null
        val chosen = mutableListOf<String>()
        val writing = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val commits = mutableListOf<String?>()
        owner = controller(this, engine, 2_500, persist = { record, publication ->
            suspend fun changePermission() {
                writing.complete(Unit)
                resume.await()
            }
            if (!after && record?.profileId == "p2") changePermission()
            val written = publication.publish {
                commits += record?.profileId
                persisted = record
            }
            if (after && record?.profileId == "p2") changePermission()
            written
        })
        owner.setFailoverHandlers(
            read = { ids -> profiles.filterKeys { it in ids } },
            resolve = { id -> profiles[id]?.let { it to rulesFor(it) } },
            onSelected = { chosen += it.profileId },
        )
        owner.enableBackups(profiles)
        owner.connect(profiles.getValue("out-1"), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        val first = requireNotNull(persisted)
        val session = owner.intentEpoch
        val running = owner.snapshot.value.counterGeneration
        owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(writing.isCompleted).isTrue()
        owner.updateSettings(ReconnectSettings(), false, null)
        owner.enableBackups(profiles)
        resume.complete(Unit)
        runCurrent()
        assertThat(persisted).isEqualTo(first)
        assertThat(owner.intentEpoch).isEqualTo(session)
        assertThat(owner.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(owner.snapshot.value.counterGeneration).isEqualTo(running)
        val expected = if (after) listOf("p1", "p2", "p1") else listOf("p1")
        assertThat(commits).containsExactlyElementsIn(expected).inOrder()
        assertThat(chosen).isEmpty()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p1")
        assertThat(owner.snapshot.value.activeOutboundId).isEqualTo("out-1")
        assertThat(owner.snapshot.value.banner).isNull()
        assertThat(owner.diagnostics.folderReadings(profiles.values.toList()).resting).doesNotContain("p2")
        owner.disconnect()
    }
}
