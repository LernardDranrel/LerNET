package app.lernet.engine

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.AppTraffic
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.ChannelWatch
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveVia
import app.lernet.engine.live.SilenceReport
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.log.CrashTrailSink
import app.lernet.engine.net.BackupProbe
import app.lernet.engine.net.BackupProbeResult
import app.lernet.engine.net.HopStop
import app.lernet.engine.net.HopTracer
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.VpnGuard
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionControllerTest {
    private val dispatcher = StandardTestDispatcher()

    @Test fun liveRowsAndSiteLabelsUseTheSameLaunchNumbersEvenAfterARename() = runTest(dispatcher) {
        val source = sampleProfile()
        val second = source.copy(
            id = "p2", selectedOutboundId = "out-2",
            outbounds = listOf(source.outbounds.single().copy(id = "out-2"))
        )
        val request = BoostRequest(
            "base", FolderBoost(enabled = true), emptyMap(), source.id,
            listOf(source, second).map { BoostMember(it.id, checkNotNull(it.selectedOutbound())) },
            Files.createTempDirectory("lernet-controller-names").toString()
        )
        var labels = listOf("p1", "p2").associateWith { "тест" }
        val engine = RecordingBoxEngine()
        val controller = ConnectionController(
            engine, backgroundScope, l7UrlTestEnabled = false,
            boostForProfile = { request }, boostEnabled = { true }, boostLabels = { plan ->
                BoostSource("base", request.settings, request.members, labels).labelsFor(plan)
            }
        )
        reachConnected(this, controller, engine)
        val names = requireNotNull(controller.siteExitNames(listOf(source, second)))
        assertThat(names.mainName).isEqualTo("тест · №1")
        assertThat(names.boostByTag.values).containsExactly("тест · №1", "тест · №2")
        val tag = names.boostByTag.entries.single { it.value == "тест · №2" }.key
        labels = labels.mapValues { "Новое имя" }
        assertThat(controller.sessionTrail.latest.value?.exitName?.text).isEqualTo("тест · №1")
        assertThat(controller.siteExitNames(listOf(source))?.boostByTag?.get(tag)).isEqualTo("тест · №2")
        engine.emit(
            EngineEvent.Connections(
                true,
                listOf(
                    proxyRow("normal", 10),
                    proxyRow("backup", 11).copy(outbound = "selector", routeChain = listOf(tag), via = LiveVia.OTHER),
                )
            )
        )
        runCurrent()
        controller.disconnect()
        runCurrent()
        assertThat(controller.liveFeed.journal.value.map { it.observedExit }).containsExactly("тест · №1", "тест · №2")
    }

    @Test fun aRenamedCassetteUsesItsNewCaptionOnlyOnTheNextLaunch() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        controller.updateSettings(ReconnectSettings(), false, null, mapOf("p1" to "Замена"))
        advanceTimeBy(1_000)
        engine.emit(EngineEvent.Status(64, 128, 64, 2_000, 1))
        runCurrent()
        val frozen = controller.sessionTrail.snapshot()
        assertThat(frozen.last().exitName?.text).isEqualTo("тест")
        controller.disconnect()
        runCurrent()
        advanceTimeBy(2_000)
        reachConnected(this, controller, engine)
        val recorded = controller.sessionTrail.snapshot().filter { it.counters != null }
        assertThat(recorded.map { it.exitName?.text }.distinct()).containsExactly("тест", "Замена").inOrder()
        assertThat(recorded.none { it.changedExit }).isTrue()
        assertThat(frozen.last().exitName?.text).isEqualTo("тест")
    }

    @Test fun aUserStopBelongsToTheTrailEvenBeforeCollectorsResume() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        advanceTimeBy(1_000)
        engine.emit(EngineEvent.Status(64, 128, 64, 2_000, 1))
        runCurrent()
        assertThat(controller.sessionTrail.latest.value?.counters?.down).isEqualTo(2_000L)
        controller.disconnect()
        val stopping = controller.snapshot.value.vpnStatus
        assertThat(stopping).isEqualTo(VpnStatus.STOPPING)
        assertThat(controller.sessionTrail.latest.value?.status).isEqualTo(stopping)
        assertThat(controller.sessionTrail.latest.value?.counters).isNull()
        runCurrent()
        assertThat(controller.sessionTrail.latest.value?.status).isEqualTo(VpnStatus.OFF)
    }

    @Test fun savingBoostDuringAnOrdinarySessionNeedsAFreshPlanBeforeItCanObserve() = runTest(dispatcher) {
        val now = { 100_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, dispatcher)
        val network = BoostNetwork.identify("fixture", "Тестовая сеть")
        val primary = requireNotNull(sampleProfile().selectedOutbound())
        val request = BoostRequest(
            "base", FolderBoost(enabled = true), emptyMap(), "p1",
            listOf(BoostMember("p1", primary), BoostMember("p2", primary.copy(id = "backup"))),
            Files.createTempDirectory("lernet-controller-auto").toString()
        )
        var saved = false
        var assignedReserve: String? = null
        var reserveName = "До переименования"
        val engine = RecordingBoxEngine().also { it.boostReply = BoostProbe.reply(35) }
        val controller = ConnectionController(
            engine, backgroundScope, clock = now, l7UrlTestEnabled = false,
            boostRuntime = runtime, boostNetwork = { network }, boostEnabled = { saved && it == request.folderId },
            boostForProfile = { request.takeIf { saved } }, boostLabels = { plan ->
                assignedReserve = plan.candidates.last().tag
                BoostSource(
                    request.folderId, request.settings, request.members,
                    mapOf("p1" to "Основная", "p2" to reserveName)
                ).labelsFor(plan)
            }
        )
        reachConnected(this, controller, engine)
        saved = true
        advanceTimeBy(5_000)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(runtime.activity.value.folderId).isNull()
        assertThat(engine.startedConfigs.single()).doesNotContain("boost-")

        controller.disconnect()
        runCurrent()
        reachConnected(this, controller, engine)
        assertThat(runtime.activity.value.folderId).isEqualTo("base")
        assertThat(runtime.activity.value.network).isEqualTo(network)
        fun flow(id: String, reply: Long) = proxyRow(id, reply).copy(
            createdAt = now(),
            transport = "tcp", inbound = "tun-in", domain = "video.example"
        )
        engine.emit(
            EngineEvent.Connections(
                true,
                listOf(
                    flow("udp", 32).copy(transport = "udp"),
                    flow("not-443", 22).copy(destPort = 8443),
                    flow("internal", 38).copy(inbound = "app-in", transport = ""),
                )
            )
        )
        advanceTimeBy(1_500)
        val observed = checkNotNull(runtime.activity.value.coverage)
        assertThat(observed.exclusions).containsExactly(
            BoostExclusion.UDP_443,
            BoostExclusion.OTHER_PORT
        )
        assertThat(runtime.activity.value.traffic?.evaluated).isEqualTo(0L)
        assertThat(runtime.journal.observations.value).isEmpty()
        engine.emit(EngineEvent.Connections(false, listOf(flow("ok", 42))))
        advanceTimeBy(5_000)
        assertThat(runtime.activity.value.traffic?.replied).isEqualTo(1L)
        assertThat(runtime.journal.observations.value).isEmpty()
        engine.emit(EngineEvent.Connections(false, listOf(flow("first", 0), flow("second", 0))))
        advanceTimeBy(5_001)
        val sample = runtime.journal.observations.value.single()
        assertThat(runtime.activity.value.traffic?.unanswered).isEqualTo(2L)
        assertThat(sample.automaticDomain).isEqualTo("video.example")
        assertThat(sample.delayMs).isEqualTo(35)
        reserveName = "После переименования"
        engine.emit(
            EngineEvent.Connections(
                false,
                listOf(
                    flow("reserve", 980).copy(
                        outbound = "selector", routeChain = listOf(requireNotNull(assignedReserve)), via = LiveVia.OTHER
                    )
                )
            )
        )
        runCurrent()
        controller.disconnect()
        runCurrent()
        assertThat(runtime.activity.value.folderId).isNull()
        val onReserve = controller.liveFeed.journal.value.single { it.downlink == 980L }
        assertThat(onReserve.observedExit).isEqualTo("До переименования")
        assertThat(onReserve.via).isEqualTo(LiveVia.PROXY)
    }

    @Test fun rejectedBoostPlanStillStartsThePrimaryAndReportsThePause() = runTest(dispatcher) {
        val engine = RecordingBoxEngine().also { it.acceptBoost = false }
        val profile = sampleProfile()
        val primary = requireNotNull(profile.selectedOutbound())
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.example", ""))
        val request = BoostRequest(
            "test-folder", FolderBoost(enabled = true, services = listOf(service)), emptyMap(),
            profile.id, listOf(BoostMember(profile.id, primary), BoostMember("backup", primary.copy(id = "backup-exit")))
        )
        val runtime = BoostRuntime(backgroundScope, dispatcher = dispatcher)
        var stored: SimpleSessionConfig? = null
        val controller = ConnectionController(
            engine, backgroundScope, boostRuntime = runtime, boostForProfile = { request },
            persistSessionIntent = { record, publication -> publication.publish { stored = record } }
        )
        controller.connect(profile, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.checkedBoostJson).hasSize(3)
        assertThat(engine.checkedBoostJson[0]).contains("mail.example")
        assertThat(engine.checkedBoostJson[1]).contains("mail.example")
        assertThat(engine.checkedBoostJson[2]).doesNotContain("mail.example")
        assertThat(engine.startedConfigs.single()).doesNotContain("mail.example")
        assertThat(stored?.compiledJson).isEqualTo(engine.startedConfigs.single())
        assertThat(stored?.boostPause?.folderId).isEqualTo(request.folderId)
        assertThat(runtime.activity.value.pauseReason).contains("основной конфиг")
        controller.disconnect()
        runCurrent()
        assertThat(runtime.activity.value.pauseReason).isNull()
    }

    @Test fun awaitingAndRestoringTheLocalReaderNeverReconnectsOrClaimsAReplyFromCounters() = runTest(dispatcher) {
        val engine = RecordingBoxEngine().also { it.reportsIndividualConnections = true }
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val status = EngineEvent.Status(100, 500, 140, 4300, 3)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 0))))
        engine.emit(EngineEvent.ConnectionFeedLost)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("late", 230))))
        engine.emit(EngineEvent.StatusFeedLost)
        runCurrent()
        val interrupted = controller.snapshot.value
        assertThat(interrupted.restoringCounters).isTrue()
        assertThat(interrupted.downlinkBps).isEqualTo(0)
        assertThat(interrupted.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.liveFeed.rows.value).isEmpty()
        assertThat(controller.liveFeed.recovering.value).isTrue()
        assertThat(controller.liveFeed.journal.value.single().status.name).isEqualTo("UNOBSERVED")
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 450))))
        engine.emit(status.copy(downlinkTotal = 6_000))
        runCurrent()
        assertThat(controller.snapshot.value.restoringCounters).isFalse()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        assertThat(controller.liveFeed.recovering.value).isFalse()
        assertThat(controller.liveFeed.journal.value).hasSize(1)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("first", 470))))
        engine.emit(EngineEvent.ConnectionFeedLost, engine.lastIntent - 1)
        engine.emit(EngineEvent.StatusFeedLost, engine.lastIntent - 1)
        engine.emit(status.copy(downlinkTotal = 6_020))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        assertThat(controller.liveFeed.recovering.value).isFalse()
        assertThat(controller.snapshot.value.restoringCounters).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
    }

    @Test fun aDirectDownloadAndABoostReserveDoNotProveTheActiveCassetteWorks() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        engine.emit(
            EngineEvent.Connections(
                true,
                listOf(
                    proxyRow("direct", 2_000).copy(via = LiveVia.DIRECT, outbound = "direct"),
                    proxyRow("reserve", 5_000).copy(outbound = "boost-other"),
                )
            )
        )
        engine.emit(EngineEvent.Status(64, 128, 64, 7_000, 2))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        assertThat(controller.liveFeed.rows.value).hasSize(2)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("first", 10).copy(via = LiveVia.OTHER))))
        engine.emit(EngineEvent.Status(64, 128, 74, 7_010, 3))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        assertThat(controller.liveFeed.journal.value.last().observedExit).isEqualTo(sampleProfile().name)
    }

    @Test fun theFirstCounterAfterReconnectingCannotReplayAReplyFromThePreviousCore() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("same", 2_000))))
        engine.emit(EngineEvent.Status(64, 128, 64, 2_000, 1))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        val ticket = engine.lastIntent
        controller.disconnect()
        runCurrent()
        val leftOpen = controller.liveFeed.rows.value.any { it.status == LiveConnStatus.OPEN }
        advanceTimeBy(1_000)
        reachConnected(this, controller, engine)
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        assertThat(leftOpen).isFalse()
        assertThat(controller.liveFeed.rows.value).isEmpty()
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("old", 3_000))), ticket)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("same", 0))))
        engine.emit(EngineEvent.Status(64, 128, 128, 2_100, 1))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("same", 8))))
        engine.emit(EngineEvent.Status(64, 128, 256, 2_108, 1))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        assertThat(controller.liveFeed.rows.value.single().downlink).isEqualTo(8)
    }

    @Test fun changingAWorkingSessionAcknowledgesTheRequestedProfileAndReportsEngineRefusal() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val backup = sampleProfile().copy(id = "backup", name = "Резерв")
        val oldEpoch = engine.lastIntent
        val attempt = controller.reserveQuick(backup.id, controller.intentEpoch)
        controller.connect(backup, catchAllNodes(), RunMode.FULL_VPN, quick = attempt)
        runCurrent()
        engine.emit(EngineEvent.Failed(ConnectionCause.TlsFailure("obsolete")), oldEpoch)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("stale", 500))), oldEpoch)
        engine.emit(EngineEvent.Status(100, 500, 100, 500, 1), oldEpoch)
        runCurrent()
        assertThat(attempt.result.isActive).isTrue()
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("target", 90))))
        runCurrent()
        engine.emit(EngineEvent.Status(64, 128, 64, 128, 1))
        advanceTimeBy(TunnelProbeSchedule.SILENCE_MS + 1_000)
        runCurrent()
        assertThat(attempt.await()).isEqualTo(QuickResult.Connected)
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo(backup.id)

        val invalid = sampleProfile().copy(id = "invalid", outbounds = emptyList())
        val rejected = controller.reserveQuick(invalid.id, controller.intentEpoch)
        val starts = engine.startCount
        controller.connect(invalid, catchAllNodes(), RunMode.FULL_VPN, quick = rejected)
        assertThat((rejected.await() as QuickResult.Refused).reason).contains("outbound")
        assertThat(engine.startCount).isEqualTo(starts)
        assertThat(attempt.await()).isEqualTo(QuickResult.Connected)
        controller.disconnect()
    }

    @Test fun sameMemberOldRunAndLateEventsCannotCompleteANewReceipt() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val old = engine.lastIntent
        val member = sampleProfile()
        val attempt = controller.reserveQuick(member.id, old)
        controller.connect(member, catchAllNodes(), RunMode.FULL_VPN, quick = attempt)
        runCurrent()
        engine.emit(EngineEvent.Failed(ConnectionCause.ServiceRevoked), old)
        engine.emit(EngineEvent.Status(900, 900, 900, 900, 3), old)
        runCurrent()
        assertThat(attempt.result.isActive).isTrue()
        engine.emit(EngineEvent.Failed(ConnectionCause.VpnPermissionDenied))
        runCurrent()
        assertThat(attempt.await()).isEqualTo(QuickResult.Refused(ConnectionCause.VpnPermissionDenied.titleRu()))
        controller.disconnect()
        assertThat(attempt.await()).isEqualTo(QuickResult.Refused(ConnectionCause.VpnPermissionDenied.titleRu()))
    }

    @Test fun stopRevokesAnUnstartedChoiceAndAnAlreadyLaunchedChoice() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val target = sampleProfile().copy(id = "reserve")
        val waiting = controller.reserveQuick(target.id, controller.intentEpoch)
        controller.disconnect()
        runCurrent()
        controller.connect(target, catchAllNodes(), RunMode.FULL_VPN, quick = waiting)
        runCurrent()
        assertThat(waiting.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(engine.startCount).isEqualTo(1)
        reachConnected(this, controller, engine)
        val active = controller.reserveQuick(target.id, controller.intentEpoch)
        controller.connect(target, catchAllNodes(), RunMode.FULL_VPN, quick = active)
        runCurrent()
        val retired = engine.lastIntent
        controller.disconnect()
        engine.emit(EngineEvent.Failed(ConnectionCause.TlsFailure("late")), retired)
        runCurrent()
        assertThat(active.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test fun customTunnelResolverIsIdenticalInPreviewJournalAndAtEveryNativeStart() = runTest(dispatcher) {
        var stored: SimpleSessionConfig? = null
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { record, publication -> publication.publish { stored = record } })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN, defaults = EngineDefaults(directDnsServer = "9.9.9.9"))
        runCurrent()
        val saved = requireNotNull(stored)
        fun checkServers(compiled: String) {
            val root = Json.parseToJsonElement(compiled).jsonObject
            val remote = root["dns"]!!.jsonObject["servers"]!!.jsonArray.map { it.jsonObject }
                .filter { it["detour"]?.jsonPrimitive?.content == "proxy" }
            assertThat(remote.map { it["type"]!!.jsonPrimitive.content }).containsExactly("tcp", "https")
            assertThat(remote.map { it["server"]!!.jsonPrimitive.content }).containsExactly("9.9.9.9", "9.9.9.9")
        }
        checkServers(saved.compiledJson)
        checkServers(engine.startedConfigs.single())
        assertThat(engine.startedConfigs.single() == saved.compiledJson).isTrue()
        val second = RecordingBoxEngine()
        val restart = controller(this, second, 2_500)
        assertThat(restart.resumePersistentSession(saved) { true }).isTrue()
        runCurrent()
        checkServers(second.startedConfigs.single())
        assertThat(second.startedConfigs.single() == saved.compiledJson).isTrue()
        restart.disconnect()
        controller.disconnect()
    }

    @Test
    fun persistentSystemRestoreUsesExactCompiledSessionAndRespectsIntentGate() = runTest(dispatcher) {
        var stored: SimpleSessionConfig? = null
        val first = RecordingBoxEngine()
        val controller = controller(this, first, 2_500, persist = { record, publication -> publication.publish { stored = record } })
        controller.connect(
            sampleProfile(), catchAllNodes(), RunMode.FULL_VPN,
            defaults = EngineDefaults(directDnsServer = "9.9.9.9")
        )
        runCurrent()
        val saved = requireNotNull(stored)
        val second = RecordingBoxEngine()
        val restored = controller(this, second, 2_500)
        assertThat(restored.resumePersistentSession(saved) { false }).isFalse()
        assertThat(second.startCount).isEqualTo(0)
        assertThat(restored.resumePersistentSession(saved) { true }).isTrue()
        runCurrent()
        assertThat(second.startedConfigs.single()).isEqualTo(first.startedConfigs.single())
        assertThat(restored.snapshot.value.mode).isEqualTo(RunMode.FULL_VPN)
        assertThat(restored.snapshot.value.activeProfileId).isEqualTo(saved.profileId)
        controller.disconnect()
        runCurrent()
        assertThat(stored).isNull()
    }

    @Test
    fun stopDuringDurableStartWritePreventsQueuedEngineStartAndClearsIntent() = runTest(dispatcher) {
        val writeGate = CompletableDeferred<Unit>()
        var stored: SimpleSessionConfig? = null
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { record, publication ->
            if (record != null) writeGate.await()
            publication.publish { stored = record }
        })
        val connecting = async { controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN) }
        runCurrent()
        val stopping = async { controller.disconnect() }
        runCurrent()
        writeGate.complete(Unit)
        connecting.await()
        stopping.await()
        runCurrent()
        assertThat(stored).isNull()
        assertThat(engine.startCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun failedSessionPersistencePreventsEngineStartWithoutThrowing() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { _, _ -> throw IOException("disk unavailable") })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
    }

    @Test
    fun failedIntentClearCannotPreventManualStop() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { record, publication ->
            publication.publish { if (record == null) throw IOException("disk unavailable") }
        })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.disconnect()
        runCurrent()
        assertThat(engine.stopCount).isAtLeast(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        advanceTimeBy(20_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test fun quickPanelUsesTheCurrentSessionCheckAndSurvivesRelinking() = runTest(dispatcher) {
        var online = true
        var measures = 0
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, 2_500, underlayAvailable = { online },
            tunnelHealthProbe = {
                measures++
                delay(150)
                Result.success(71L)
            }
        )
        reachConnected(this, controller, engine)
        repeat(7) { controller.checkPathNow() }
        advanceTimeBy(1_200)
        runCurrent()
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(71L)
        assertThat(measures).isEqualTo(1)
        val initial = AppTraffic.bind()
        assertThat(initial.route).isInstanceOf(AppTraffic.Route.Through::class.java)
        online = false
        controller.onUnderlayLost()
        assertThat(initial.current).isFalse()
        assertThat(AppTraffic.route).isEqualTo(AppTraffic.Route.Closed)
        controller.checkPathNow()
        assertThat(controller.pathReading.value).isNull()
        advanceTimeBy(20_000)
        assertThat(measures).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        val returned = AppTraffic.bind()
        assertThat(returned.route).isInstanceOf(AppTraffic.Route.Through::class.java)
        assertThat(returned.proxy()).isEqualTo((initial.route as AppTraffic.Route.Through).access)
        controller.checkPathNow()
        advanceTimeBy(1_500)
        runCurrent()
        assertThat(measures).isEqualTo(2)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(71L)
        controller.onUnderlayRestored()
        assertThat(returned.current).isFalse()
        assertThat(AppTraffic.route).isInstanceOf(AppTraffic.Route.Through::class.java)
        controller.disconnect()
        runCurrent()
        assertThat(controller.pathReading.value).isNull()
    }

    @Test fun offlineColdStartWaitsForANetworkBeforeClaimingReadiness() = runTest(dispatcher) {
        var online = false
        var dials = 0
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, 2_500, underlayAvailable = { online },
            dialer = OutboundDialer { _, _ ->
                dials++
                Result.success(Unit)
            }
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        advanceTimeBy(90_000)
        runCurrent()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTING)
        assertThat(dials).isEqualTo(0)
        assertThat(engine.startCount).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.waitingForNetwork).isFalse()
        assertThat(dials).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun losingNetworkDuringHandshakeReleasesMeasurementsAndDoesNotReopenAStoppedSession() = runTest(dispatcher) {
        var online = true
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, 2_500, underlayAvailable = { online },
            dialer = OutboundDialer { _, _ ->
                delay(2_000)
                Result.success(Unit)
            }
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        online = false
        controller.onUnderlayLost()
        advanceTimeBy(5_000)
        runCurrent()
        assertThat(controller.snapshot.value.serverTcpMs).isNull()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.waitingForNetwork).isFalse()
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test fun liveRouteRestartCannotRunWhenTheUnderlayWasLost() = runTest(dispatcher) {
        var online = true
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, underlayAvailable = { online })
        reachConnected(this, controller, engine)
        val epoch = controller.intentEpoch
        val origin = controller.snapshot.value.pathOrigin(epoch)
        online = false
        controller.onUnderlayLost()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(controller.reapplyRoutes(sampleProfile(), catchAllNodes(), origin)).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.intentEpoch).isEqualTo(epoch)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(controller.reapplyRoutes(sampleProfile(), catchAllNodes(), origin)).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun automaticRestartRetiresOldCallbacksWithinTheSameUserIntent() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, reconnect = ReconnectSettings(maxAttempts = 3))
        reachConnected(this, controller, engine)
        val old = engine.lastIntent
        val user = controller.intentEpoch
        val profile = sampleProfile()
        val origin = controller.snapshot.value.pathOrigin(user)
        val digest = AppliedRoutes.source(profile)
        val ticket = controller.beginMeasurement(profile.outbounds.single())
        assertThat(controller.ownsLivePath(origin, digest)).isTrue()
        assertThat(controller.ownsLivePath(origin, AppliedRoutes.source(profile.copy(dnsJson = "{}")))).isFalse()
        engine.emit(EngineEvent.Failed(ConnectionCause.DialFailure("no socket")))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertThat(controller.intentEpoch).isEqualTo(user)
        assertThat(engine.lastIntent).isNotEqualTo(old)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        val replacement = controller.snapshot.value.pathOrigin(user)
        assertThat(origin.session.attempt).isNotEqualTo(replacement.session.attempt)
        assertThat(controller.ownsLivePath(origin, digest)).isFalse()
        assertThat(controller.recordLivePath(origin, digest, ticket, 1486L) { true }).isFalse()
        assertThat(controller.reapplyRoutes(profile, catchAllNodes(), origin)).isFalse()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.ownsLivePath(replacement, digest)).isTrue()
        val fresh = controller.beginMeasurement(profile.outbounds.single())
        assertThat(controller.recordLivePath(replacement, digest, fresh, 37L) { false }).isFalse()
        assertThat(controller.recordLivePath(replacement, digest, fresh, 37L) { true }).isTrue()
        engine.emit(EngineEvent.Failed(ConnectionCause.ServiceRevoked), old)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.disconnect()
    }

    @Test
    fun checksDuringRecoveryCannotSpendTheAutomaticStartsLastSlotTwice() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000)
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Failed(ConnectionCause.DialFailure("core exited")))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        val key = requireNotNull(HandshakeKey.fromOutboundJson(sampleProfile().outbounds.single().singBoxJson))
        advanceTimeBy(1_000)
        repeat(2) { assertThat(controller.takeBudget(key)).isTrue() }
        advanceTimeBy(10_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.nextCheckAtMs).isEqualTo(60_000L)
        advanceTimeBy(48_999)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        advanceTimeBy(1)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.takeBudget(key)).isFalse()
    }

    @Test
    fun failedOfflineStartRetriesWhenUnderlayReturns() = runTest(dispatcher) {
        var online = false
        val engine = RecordingBoxEngine(failOnStartNumber = 1)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500, underlayAvailable = { online })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        advanceTimeBy(10_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(1_001)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
    }

    @Test
    fun manualStopCancelsDeferredOfflineStart() = runTest(dispatcher) {
        var online = false
        val engine = RecordingBoxEngine(failOnStartNumber = 1)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500, underlayAvailable = { online })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.disconnect()
        runCurrent()
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(20_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun offlineWatchdogPreservesTunAndManualDisconnectStillStopsIt() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var online = true
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500, underlayAvailable = { online })
        reachConnected(this, controller, engine)
        online = false
        repeat(8) { controller.onWatchdogMiss() }
        controller.onEngineSignal(ConnectionCause.DialFailure("network is unreachable"))
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
        runCurrent()
        assertThat(engine.stopCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun failedModeSwitchRestoresExactEffectiveJsonAndPriorProxyMode() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.PROXY, defaults = EngineDefaults(directDnsServer = "9.9.9.9"))
        runCurrent()
        val actualJson = engine.startedConfigs.single()
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isTrue()
        assertThat(engine.startedConfigs.last()).isEqualTo(actualJson)
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p1")
        assertThat(controller.snapshot.value.mode).isEqualTo(RunMode.PROXY)
    }

    @Test
    fun explicitNewStopPreventsRestoringOldSimpleSession() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        controller.disconnect()
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun automaticExpertStartBudgetTimeoutCanRestorePriorModeAfterCleanup() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        var restored = false
        try {
            withTimeout(50) { delay(100) }
        } catch (_: TimeoutCancellationException) {
            restored = withContext(NonCancellable) { controller.restoreAfterModeSwitch(point, { true }) }
        }
        assertThat(restored).isTrue()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.mode).isEqualTo(point.mode)
    }

    @Test
    fun newerModeIntentRejectsRollbackWithoutRestartingNativeEngine() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { false })).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun staleStopCannotClearTheNewIntentOrCancelItsQuickChoiceEvenAfterReconnectingTheSameSource() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val old = controller.modeSwitchSource()
        controller.disconnect()
        runCurrent()
        reachConnected(this, controller, engine)
        val current = controller.modeSwitchSource()
        val stops = engine.stopCount
        val choice = controller.reserveQuick("reserve", current.epoch)
        var accepted = 0
        for (stale in listOf(old, current.copy(outboundId = "other"), current.copy(runningSince = -1))) {
            assertThat(controller.disconnectIfCurrent(stale) { accepted++ }).isFalse()
        }
        runCurrent()
        assertThat(controller.modeSwitchSource()).isEqualTo(current)
        assertThat(engine.stopCount).isEqualTo(stops)
        assertThat(choice.result.isActive).isTrue()
        assertThat(accepted).isEqualTo(0)
        assertThat(controller.disconnectIfCurrent(current) { accepted++ }).isTrue()
        runCurrent()
        assertThat(choice.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.disconnectIfCurrent(current) { accepted++ }).isFalse()
        assertThat(accepted).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(stops + 1)
    }

    @Test
    fun delayedModeSwitchCannotSuspendEvenTheSameProfileConnectedAgain() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val offered = controller.modeSwitchSource()
        engine.emit(EngineEvent.Status(8192, 1024, 1, 2, 1))
        runCurrent()
        assertThat(controller.modeSwitchSource()).isEqualTo(offered)
        controller.disconnect()
        runCurrent()
        reachConnected(this, controller, engine)
        val replacement = controller.modeSwitchSource()
        assertThat(replacement.profileId).isEqualTo(offered.profileId)
        assertThat(replacement.epoch).isGreaterThan(offered.epoch)
        val stops = engine.stopCount
        for (invalid in listOf(
            offered, replacement.copy(outboundId = "other"),
            replacement.copy(mode = RunMode.PROXY), replacement.copy(cleanup = EngineCleanup.STOPPING)
        )) {
            val result = runCatching { controller.suspendForModeSwitch(invalid) }
            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            runCurrent()
            assertThat(controller.modeSwitchSource()).isEqualTo(replacement)
            assertThat(engine.stopCount).isEqualTo(stops)
        }
        val point = requireNotNull(controller.suspendForModeSwitch(replacement))
        runCurrent()
        assertThat(point.controllerEpoch).isEqualTo(replacement.epoch + 1)
        assertThat(engine.stopCount).isEqualTo(stops + 1)
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isTrue()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
    }

    @Test
    fun supersededModeSwitchDoesNotDisconnectTheStillActiveSimpleVpn() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val outcome = runCatching { controller.suspendForModeSwitch { false } }
        assertThat(outcome.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.stopCount).isEqualTo(0)
    }

    @Test
    fun failedHttpsProofDoesNotClaimOldSimpleConnectionRestored() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("HTTPS unavailable")))
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isFalse()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun cancelledRollbackStopsOnlyItsOwnRestoration() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStartNumber = 2)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        val rollback = async { controller.restoreAfterModeSwitch(point, { true }) }
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        rollback.cancelAndJoin()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isAtLeast(2)
    }

    @Test
    fun newerSimpleSelectionIsNotOverwrittenByOldRollback() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        val second = sampleProfile().copy(
            id = "p2", selectedOutboundId = "out-2",
            outbounds = sampleProfile().outbounds.map {
                it.copy(id = "out-2")
            }
        )
        controller.connect(second, catchAllNodes().map { it.copy(profileId = "p2") }, RunMode.PROXY)
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isFalse()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p2")
        assertThat(controller.snapshot.value.mode).isEqualTo(RunMode.PROXY)
        assertThat(engine.startCount).isEqualTo(2)
    }

    @Test
    fun startupProbeWaitsForSlowNetworkAndNoDirectLatencyDialFollows() = runTest(dispatcher) {
        val timeouts = mutableListOf<Int>()
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            dialer = OutboundDialer { _, timeout ->
                timeouts += timeout
                Result.success(Unit)
            },
        )

        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(timeouts).contains(30_000)
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val afterStart = timeouts.size

        // No periodic "empty" TCP connection to the server past the tunnel any more.
        repeat(20) {
            engine.emit(EngineEvent.Status(100, 100, 1_000L * (it + 1), 1_000L * (it + 1), 1))
            testScheduler.advanceTimeBy(30_000)
            runCurrent()
        }
        assertThat(timeouts.size).isEqualTo(afterStart)
    }

    @Test
    fun twoFailedTunnelChecksHoldTheCoreWhenThereIsNoBackup() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000),
            tunnelHealthProbe = {
                checks++
                Result.failure(IllegalStateException("HTTP 504"))
            },
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()

        testScheduler.advanceTimeBy(5_001)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        // The confirmation waits its jittered pause (here 4 s), not a 2 s burst.
        testScheduler.advanceTimeBy(2_000)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        testScheduler.advanceTimeBy(2_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        // Dead config, nothing to switch to: the core and its live connections stay, nothing restarts.
        val held = controller.snapshot.value
        assertThat(held.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(held.hold).isEqualTo(LinkHold.JAMMED)
        assertThat(held.nextCheckAtMs).isNotNull()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        // The next look comes after the hold pause (about a minute), not at once.
        testScheduler.advanceTimeBy(40_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        testScheduler.advanceTimeBy(40_000)
        runCurrent()
        assertThat(checks).isAtLeast(3)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun tunnelIsCheckedOnlyWhenTrafficStaysUnanswered() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000),
            tunnelHealthProbe = {
                checks++
                Result.success(42L)
            },
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        testScheduler.advanceTimeBy(5_001)
        runCurrent()
        assertThat(checks).isEqualTo(1)

        // Answered traffic for five minutes: no checks at all.
        var up = 0L
        var down = 0L
        repeat(300) {
            up += 2_000
            down += 8_000
            engine.emit(EngineEvent.Status(2_000, 8_000, up, down, 1))
            testScheduler.advanceTimeBy(1_000)
            runCurrent()
        }
        assertThat(checks).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        // We keep sending, nothing comes back: one check after the silence window.
        repeat(12) {
            up += 2_000
            engine.emit(EngineEvent.Status(2_000, 0, up, down, 1))
            testScheduler.advanceTimeBy(1_000)
            runCurrent()
        }
        assertThat(checks).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
    }

    @Test fun aMissingHealthTickerCannotJoinHandshakeResetsFromDifferentMinutes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000)
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val reset = EngineEvent.LogLine("ERROR outbound/vless[proxy]: tls handshake: read: connection reset by peer")
        repeat(2) {
            engine.emit(reset)
            runCurrent()
        }
        testScheduler.advanceTimeBy(60_001)
        engine.emit(reset)
        runCurrent()
        assertThat(controller.snapshot.value.hold).isNull()
        repeat(2) {
            engine.emit(reset)
            runCurrent()
        }
        assertThat(controller.snapshot.value.hold).isEqualTo(LinkHold.JAMMED)
    }

    @Test
    fun repeatedHandshakeResetsHoldTheConnectionAndAskForACheck() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000),
            tunnelHealthProbe = {
                checks++
                Result.success(40L)
            },
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        repeat(3) {
            engine.emit(
                EngineEvent.LogLine(
                    "ERROR connection: open connection to example.org:443 using " +
                        "outbound/selector[lernet-site-probe-1]: tls handshake: connection reset by peer"
                )
            )
            runCurrent()
        }
        val ordinary = proxyRow("normal", 80)
        val diagnostic = proxyRow("diagnostic", 70).copy(
            inbound = "mixed/app-in", routeChain = listOf("proxy", "lernet-site-probe-1"),
        )
        engine.emit(EngineEvent.Connections(true, listOf(ordinary, diagnostic)))
        runCurrent()
        assertThat(controller.liveFeed.rows.value.map { it.id }).containsExactly("normal")
        assertThat(controller.snapshot.value.hold).isNull()
        assertThat(checks).isEqualTo(0)
        repeat(3) {
            engine.emit(EngineEvent.LogLine("ERROR outbound/vless[proxy]: tls handshake: read: connection reset by peer"))
            runCurrent()
        }
        val snap = controller.snapshot.value
        // The detector proves nothing on its own: no restart, no switch, an honest status and one check.
        assertThat(snap.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(snap.hold).isEqualTo(LinkHold.JAMMED)
        assertThat(engine.startCount).isEqualTo(1)
        testScheduler.advanceTimeBy(1_100)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        // The check passed: the hold goes away.
        assertThat(controller.snapshot.value.hold).isNull()
    }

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
            first, catchAllNodes(), RunMode.FULL_VPN,
            defaults = EngineDefaults(tunMtu = 1380, directDnsServer = "9.9.9.9")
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
            this, engine, hardStopTimeoutMs = 2_500,
            backupProbe = { endpoint, _, userAsked ->
                assertThat(userAsked).isFalse()
                checked += endpoint.host
                BackupProbeResult(ok = endpoint.host.startsWith("b3"), latencyMs = 50, throughTunnel = true)
            }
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
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000),
            dialer = OutboundDialer { target, _ ->
                if (target.host.startsWith("b")) Result.failure(SocketTimeoutException("timeout")) else Result.success(Unit)
            }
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
    fun disconnectFromConnectedReachesDisconnectedWithinHardStopTimeout() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.STOPPING)
        assertThat(engine.stopCount).isEqualTo(1)
        assertThat(engine.abortCount).isEqualTo(0)

        testScheduler.advanceTimeBy(2_500)
        runCurrent()
        assertThat(engine.abortCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.OFF)
    }

    @Test
    fun newSessionWaitsUntilTheOldStopFinishes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        controller.disconnect()
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.STOPPING)
        testScheduler.advanceTimeBy(2_500)
        runCurrent()
        assertThat(engine.abortCount).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.cleanup).isEqualTo(EngineCleanup.NONE)
    }

    @Test
    fun stopFailureAllowsAnotherStopAndNoOverlappingStart() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true).apply { failAbort = true }
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        controller.disconnect()
        testScheduler.advanceTimeBy(2_501)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.STOP_FAILED)
        engine.failAbort = false
        controller.disconnect()
        testScheduler.advanceTimeBy(2_501)
        assertThat(engine.abortCount).isEqualTo(2)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.OFF)
    }

    @Test
    fun secondDisconnectWhileStoppingIsIgnoredSafely() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        controller.disconnect()
        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun engineReadyWithZeroBytesBecomesConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 0))
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)

        testScheduler.advanceTimeBy(14_999)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun probingUsesTheFullPrivateTagWithoutRepeatingItInTheConnectionReport() = runTest(dispatcher) {
        val tag = "account-ember\nSTATUS injected"
        val profile = sampleProfile().let { it.copy(outbounds = listOf(it.outbounds.single().copy(tag = tag))) }
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("certificate verification failed")))
        val controller = controller(this, engine, 2_500, l7UrlTestEnabled = true)
        val previous = CrashTrail.persistCrumb
        val crumbs = mutableListOf<String>()
        try {
            CrashTrail.persistCrumb = CrashTrailSink { crumbs += it }
            controller.connect(profile, catchAllNodes(), RunMode.FULL_VPN)
            runCurrent()
            assertThat(engine.probedTags).containsExactly(tag)
            val detail = requireNotNull(controller.snapshot.value.cause?.technicalDetail())
            assertThat(detail).contains("certificate verification failed")
            assertThat(detail).doesNotContain("account-ember")
            assertThat(crumbs.joinToString("\n")).doesNotContain("STATUS injected")
        } finally {
            CrashTrail.persistCrumb = previous
        }
    }

    @Test
    fun probeFailureRetriesWithoutClaimingConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("reality handshake timeout")))
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            l7UrlTestEnabled = true,
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.OutboundUnreachable::class.java)
        assertThat(controller.snapshot.value.cause?.technicalDetail()).contains("L7")
        assertThat(engine.startCount).isEqualTo(1)
        // No 1 s burst: the first retry waits 5–6.25 s.
        testScheduler.advanceTimeBy(4_900)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        testScheduler.advanceTimeBy(1_400)
        runCurrent()
        assertThat(engine.startCount).isAtLeast(2)
    }

    @Test
    fun idleSilenceAfterConnectedChangesNothing() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 0))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        // A phone with the screen off sends nothing and gets nothing: that is not a failure.
        testScheduler.advanceTimeBy(600_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.hold).isNull()
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun watchdogDoesNotFireWhenDnsQueryOkDespiteZeroBytes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 0))
        engine.emit(EngineEvent.DnsAlive(answers = 3))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        testScheduler.advanceTimeBy(3_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun unansweredRequestsHoldWithoutRestart() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 5,
                initialBackoffMs = 1_000,
                backoffCapMs = 30_000,
                watchdogTimeoutMs = 3_000,
                connectTimeoutMs = 15_000,
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 10_861, 13_202, 3))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        repeat(20) {
            engine.emit(EngineEvent.Status(0, 0, 10_861, 13_202, 3))
            runCurrent()
            testScheduler.advanceTimeBy(3_000)
            runCurrent()
        }
        // Three open connections, nothing moves: «связь глушат», the core and its connections stay.
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.hold).isEqualTo(LinkHold.JAMMED)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
    }

    @Test
    fun l7GateOffConnectsOnTcpWithoutCallingUrlTest() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("must not run L7")))
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            l7UrlTestEnabled = false,
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.probeCount).isEqualTo(0)
    }

    @Test
    fun tcpFailureRetriesWithoutCallingL7() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            dialer = OutboundDialer { _, _ -> Result.failure(IllegalStateException("protected dial refused")) },
            l7UrlTestEnabled = false,
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.OutboundUnreachable::class.java)
        assertThat(controller.snapshot.value.cause?.technicalDetail()).contains("TCP")
        assertThat(engine.probeCount).isEqualTo(0)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun protectFalseOnTcpProbeIsServiceRevoked() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            dialer = OutboundDialer { _, _ ->
                Result.failure(Exception(VpnGuard.PROTECT_FALSE))
            },
            l7UrlTestEnabled = false,
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
        assertThat(controller.snapshot.value.cause).isEqualTo(ConnectionCause.ServiceRevoked)
        assertThat(engine.probeCount).isEqualTo(0)
    }

    @Test
    fun engineStartThrowableRetriesOneBurstThenFails() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(startError = UnsatisfiedLinkError("dlopen failed"))
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        // Fresh connect: the failed core is retried with a pause (VPN not dropped yet)...
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.EngineStartFailed::class.java)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        testScheduler.advanceTimeBy(30_000)
        runCurrent()
        // ...and after one burst (maxAttempts = 3) ends with a clear message.
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.ReconnectExhausted::class.java)
        assertThat(controller.snapshot.value.cause?.technicalDetail()).contains("dlopen failed")
        assertThat(engine.startCount).isEqualTo(3)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun retryStartThrowableKeepsSessionWithoutStoppingEngine() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(
            failOnStartNumber = 2,
            startError = UnsatisfiedLinkError("dlopen failed"),
        )
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)

        // The core itself gave up: that is a real reason to start it again.
        engine.emit(EngineEvent.Failed(ConnectionCause.DialFailure("core exited")))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)

        testScheduler.advanceTimeBy(6_300)
        runCurrent()
        // A failed restart is not a reason to drop the VPN: the session keeps recovering.
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.EngineStartFailed::class.java)
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(engine.stopCount).isEqualTo(0)
        testScheduler.advanceTimeBy(20_000)
        runCurrent()
        assertThat(engine.startCount).isAtLeast(3)
        assertThat(engine.stopCount).isEqualTo(0)

        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun proxyConnectReachesConnectedThenDisconnectStopsEngine() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.PROXY)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.mode).isEqualTo(RunMode.PROXY)
        assertThat(engine.startCount).isEqualTo(1)

        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun dnsSilenceBeforeTheFirstAnswerRestartsNothing() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000, connectTimeoutMs = 45_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 10861, 13202, 3))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.dnsOk).isFalse()
        // Before: a «soft reload» of the core after 8 s. Now the DNS gate never restarts anything.
        testScheduler.advanceTimeBy(120_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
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
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000),
            dialer = OutboundDialer { target, _ ->
                dialed += target.host
                Result.success(Unit)
            }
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

    @Test
    fun correctingTheDeviceClockCannotSkipOrProlongTheHandshakePause() = runTest(dispatcher) {
        var wall = 800_000L
        val controller = ConnectionController(
            RecordingBoxEngine(), backgroundScope, clock = { wall },
            monotonicMs = { testScheduler.currentTime }
        )
        val key = HandshakeKey("station.example", 443, "station.example")
        repeat(3) { assertThat(controller.takeBudget(key)).isTrue() }
        wall += 3_600_000L
        testScheduler.advanceTimeBy(9_000)
        assertThat(controller.budgetWaitMs(key)).isEqualTo(51_000L)
        assertThat(controller.takeBudget(key)).isFalse()
        wall -= 7_200_000L
        testScheduler.advanceTimeBy(50_999)
        assertThat(controller.budgetWaitMs(key)).isEqualTo(1L)
        testScheduler.advanceTimeBy(1)
        assertThat(controller.takeBudget(key)).isTrue()
    }

    @Test
    fun tunnelChecksWaitForTheHandshakeBudget() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000),
            tunnelHealthProbe = {
                checks++
                Result.success(40L)
            },
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val key = requireNotNull(HandshakeKey.fromOutboundJson(sampleProfile().outbounds.single().singBoxJson))
        // The start used one; two more (say, a check from the screen) fill the minute.
        controller.handshakeBudget.record(key, testScheduler.currentTime)
        controller.handshakeBudget.record(key, testScheduler.currentTime)
        testScheduler.advanceTimeBy(5_001)
        runCurrent()
        assertThat(checks).isEqualTo(0)
        // Once the minute is over the deferred check runs.
        testScheduler.advanceTimeBy(60_000)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun dnsOkAfterReconnectHoldsConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000, connectTimeoutMs = 45_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 2))
        runCurrent()
        testScheduler.advanceTimeBy(8_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.dnsOk).isTrue()
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun connectionsEventFillsLiveFeed() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(
            EngineEvent.Connections(
                reset = true,
                rows = listOf(
                    LiveConn(
                        id = "c1",
                        app = "org.telegram.messenger",
                        uid = 10123,
                        destHost = "149.154.167.91",
                        destPort = 443,
                        domain = "telegram.org",
                        outbound = "proxy",
                        via = LiveVia.PROXY,
                        uplink = 100,
                        downlink = 200,
                    ),
                ),
            ),
        )
        runCurrent()
        assertThat(controller.liveFeed.rows.value).hasSize(1)
        assertThat(controller.liveFeed.liveText()).contains("org.telegram.messenger")
        assertThat(controller.liveFeed.liveText()).contains("telegram.org")
        assertThat(controller.liveFeed.recordedText()).isEmpty()
        controller.liveFeed.setRecording(true)
        engine.emit(
            EngineEvent.Connections(
                reset = false,
                rows = listOf(
                    LiveConn(
                        id = "c1",
                        app = "org.telegram.messenger",
                        uid = 10123,
                        destHost = "149.154.167.91",
                        destPort = 443,
                        domain = "telegram.org",
                        outbound = "proxy",
                        via = LiveVia.PROXY,
                        uplink = 300,
                        downlink = 400,
                    ),
                ),
            ),
        )
        runCurrent()
        assertThat(controller.liveFeed.recordedText()).contains("org.telegram.messenger")
    }

    @Test fun lateRowsCannotInventSilenceWhenThereIsNoNativeStart() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        runCurrent()
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 20))))
        runCurrent()
        assertThat(controller.snapshot.value.channel).isEqualTo(ChannelHealth.UNKNOWN)
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(0)
    }

    @Test fun passiveProofCannotLeakFromThePreviousNetworkOrTheAppsPrivateListener() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val old = proxyRow("same", 420)
        engine.emit(EngineEvent.Connections(true, listOf(old)))
        runCurrent() // Android reports a network change before the next status counter.
        controller.onUnderlayRestored()
        engine.emit(EngineEvent.Status(64, 128, 64, 420, 1))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.CHECKING)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("test", 501).copy(inbound = "mixed/app-in"))))
        engine.emit(EngineEvent.Status(64, 128, 64, 921, 2))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.CHECKING)
        engine.emit(EngineEvent.Connections(false, listOf(old.copy(downlink = 440))))
        engine.emit(EngineEvent.Status(64, 128, 64, 941, 2))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        controller.disconnect()
    }

    @Test fun primaryTrafficThatRecoveredAfterAMissStopsAStaleConfirmation() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(this, engine, 2_500, tunnelHealthProbe = {
            checks++
            Result.failure(IllegalStateException("target"))
        })
        reachConnected(this, controller, engine)
        advanceTimeBy(5_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.RETRYING)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 420))))
        engine.emit(EngineEvent.Status(64, 128, 64, 420, 1))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        advanceTimeBy(10_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        assertThat(checks).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun waitsMatureWithoutAnotherDeltaAndResumeOnlyAfterANewUpload() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var online = true
        val controller = controller(
            this, engine, 2_500, tunnelHealthProbe = { Result.success(70L) },
            underlayAvailable = { online }
        )
        reachConnected(this, controller, engine)
        advanceTimeBy(5_000)
        runCurrent()
        val pending = proxyRow("held", 0)
        val status = EngineEvent.Status(0, 0, 94, 128, 1)
        engine.emit(EngineEvent.Connections(true, listOf(pending)))
        runCurrent()
        assertThat(controller.snapshot.value.reportedChannel).isEqualTo(ChannelHealth.UNKNOWN)
        advanceTimeBy(TunnelProbeSchedule.SILENCE_MS - 1)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(0)
        advanceTimeBy(1)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(1)
        assertThat(controller.snapshot.value.reportedChannel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        controller.onWatchdogMiss()
        runCurrent()
        assertThat(controller.snapshot.value.hold).isNull()
        online = false
        controller.onUnderlayLost()
        assertThat(controller.snapshot.value.reportedChannel).isEqualTo(ChannelHealth.UNKNOWN)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.WAITING_NETWORK)
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(5_000)
        runCurrent()
        engine.emit(EngineEvent.Connections(false, listOf(pending)))
        advanceTimeBy(10_000)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(0)
        engine.emit(EngineEvent.Connections(false, listOf(pending.copy(uplink = 80))))
        advanceTimeBy(10_000)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(1)
        engine.emit(EngineEvent.ConnectionFeedLost)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies).isNull()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        controller.disconnect()
    }

    @Test fun aRecoveredFlowDuringTheSecondProbeKeepsItsCassetteAndTheProbeFailureIsStillVisible() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(this, engine, 2_500, tunnelHealthProbe = {
            if (++checks > 1) delay(2_000)
            Result.failure(IllegalStateException("target"))
        })
        reachConnected(this, controller, engine)
        advanceTimeBy(9_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 420))))
        engine.emit(EngineEvent.Status(64, 128, 64, 420, 1))
        advanceTimeBy(3_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isNull()
        val reading = controller.pathReading.value as PathReading.Result
        assertThat(reading.latencyMs).isNull()
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun anOpeningSocketCannotTurnAVerifiedSessionIntoAnOutage() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(this, engine, 2_500, tunnelHealthProbe = {
            checks++
            Result.success(76L)
        })
        reachConnected(this, controller, engine)
        advanceTimeBy(5_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 0))))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        advanceTimeBy(350)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("first", 80))))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(76L)
        assertThat(checks).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun liveWaitCountsUseTheLastOpenPrimaryObservationEvenOnUnrelatedDeltas() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val a = proxyRow("a", 0)
        val b = proxyRow("b", 50)
        val direct = proxyRow("direct", 10).copy(via = LiveVia.DIRECT, outbound = "direct")
        engine.emit(EngineEvent.Connections(true, listOf(a, b)))
        engine.emit(EngineEvent.Connections(false, listOf(direct)))
        runCurrent()
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(2)
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(1)
        engine.emit(EngineEvent.Connections(false, listOf(a, a.copy(status = LiveConnStatus.UNFINISHED))))
        runCurrent()
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(1)
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(0)
        engine.emit(EngineEvent.Connections(true, listOf(a)))
        runCurrent()
        engine.emit(EngineEvent.Connections(true, emptyList()))
        runCurrent()
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(0)
        assertThat(controller.snapshot.value.channel).isNotEqualTo(ChannelHealth.TUNNEL_DEAD)
        controller.disconnect()
    }

    @Test fun noTcpTimeIsInventedForADatagramOrAnUnverifiableEndpoint() = runTest(dispatcher) {
        for (obfuscated in listOf(false, true)) {
            var dials = 0
            val engine = RecordingBoxEngine()
            val controller = controller(
                this, engine, 2_500, tunnelHealthProbe = { Result.success(93L) },
                dialer = OutboundDialer { _, _ ->
                    dials++
                    Result.success(Unit)
                }
            )
            val source = sampleProfile()
            val extra = if (obfuscated) ""","obfs":{"type":"salamander","password":"fixture"}""" else ""
            val json = """{"type":"hysteria2","tag":"proxy","server":"example.com","server_port":443,"password":"fixture"$extra}"""
            val profile = source.copy(outbounds = listOf(source.outbounds.single().copy(type = "hysteria2", singBoxJson = json)))
            controller.connect(profile, catchAllNodes(), RunMode.FULL_VPN)
            runCurrent()
            assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
            assertThat(dials).isEqualTo(if (obfuscated) 0 else 1)
            assertThat(controller.snapshot.value.serverTcpMs).isNull()
            advanceTimeBy(5_000)
            runCurrent()
            assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
            assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(93L)
            assertThat(controller.snapshot.value.serverTcpMs).isNull()
            controller.disconnect()
            runCurrent()
        }
    }

    @Test
    fun statusTickKeepsPartialSilenceCounts() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, 2_500,
            dialer = OutboundDialer { _, _ ->
                delay(1_000)
                Result.success(Unit)
            }
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 20))))
        runCurrent()
        assertThat(controller.snapshot.value.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(1)
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(2)
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 2))
        runCurrent()
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(1)
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(2)
        assertThat(controller.snapshot.value.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        controller.disconnect()
    }

    @Test
    fun connectedStatusTickKeepsPartialSilence() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 20))))
        runCurrent()
        val partial = controller.snapshot.value
        assertThat(partial.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(partial.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(partial.pipeSilentCount).isEqualTo(1)
        assertThat(partial.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(partial.channel, partial.pipeSilentCount, partial.pipeTunnelCount))
            .isEqualTo(SilenceReport.PARTIAL)
        engine.emit(EngineEvent.Status(64, 128, 64, 128, 2))
        runCurrent()
        val after = controller.snapshot.value
        assertThat(after.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(after.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(after.pipeSilentCount).isEqualTo(1)
        assertThat(after.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(after.channel, after.pipeSilentCount, after.pipeTunnelCount))
            .isEqualTo(SilenceReport.PARTIAL)
    }

    @Test
    fun connectedStatusTickKeepsFullSilence() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 0))))
        runCurrent()
        val dead = controller.snapshot.value
        assertThat(dead.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(dead.channel).isEqualTo(ChannelHealth.TUNNEL_DEAD)
        assertThat(dead.pipeSilentCount).isEqualTo(2)
        assertThat(dead.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(dead.channel, dead.pipeSilentCount, dead.pipeTunnelCount))
            .isEqualTo(SilenceReport.ALL)
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 2))
        runCurrent()
        val after = controller.snapshot.value
        assertThat(after.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(after.channel).isEqualTo(ChannelHealth.TUNNEL_DEAD)
        assertThat(after.pipeSilentCount).isEqualTo(2)
        assertThat(after.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(after.channel, after.pipeSilentCount, after.pipeTunnelCount))
            .isEqualTo(SilenceReport.ALL)
    }

    @Test
    fun cancelledPreviewRetainsItsRealHostAndCannotBorrowTheConnectedEndpoint() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        controller.pathTracer = ProgressiveHopTracer()
        controller.previewHop(OutboundEndpoint("preview.example", 443))
        runCurrent()
        assertThat(controller.snapshot.value.hopHost).isEqualTo("preview.example")
        controller.cancelHop()
        runCurrent()
        assertThat(controller.snapshot.value.hopHost).isEqualTo("preview.example")
        assertThat(controller.snapshot.value.hops.single().timedOut).isTrue()
        assertThat(controller.snapshot.value.hopIssue).isEqualTo(HopIssue.CANCELLED)
        assertThat(controller.snapshot.value.hopFinishedAt).isNotNull()
        assertThat(controller.snapshot.value.hopRunning).isFalse()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
    }

    @Test fun anUnavailableTracerFinishesAndAllowsTheNextAttempt() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        controller.pathTracer = HopTracer { _, _ -> throw SecurityException("synthetic-private-diagnostic") }
        controller.refreshHop()
        runCurrent()
        assertThat(controller.snapshot.value.hopIssue).isEqualTo(HopIssue.UNAVAILABLE)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.hopRunning).isFalse()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.pathTracer = CountingHopTracer()
        controller.refreshHop()
        runCurrent()
        assertThat(controller.snapshot.value.hops).hasSize(1)
        assertThat(controller.snapshot.value.hopRunning).isFalse()
    }

    @Test fun changingNetworksStopsTheCurrentWalkAndPreservesOnlyObservedHops() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val session = controller.snapshot.value.sessionHost
        assertThat(session).isNotEmpty()
        controller.pathTracer = ProgressiveHopTracer()
        controller.refreshHop()
        runCurrent()
        controller.onUnderlayRestored()
        advanceTimeBy(40)
        runCurrent()
        val old = controller.snapshot.value
        assertThat(old.hopHost).isEqualTo(session)
        assertThat(old.hopRunning).isFalse()
        assertThat(old.hopIssue).isEqualTo(HopIssue.NETWORK_CHANGED)
        assertThat(old.hops).hasSize(1)
        controller.refreshHop()
        advanceTimeBy(40)
        runCurrent()
        assertThat(controller.snapshot.value.hopIssue).isNull()
        assertThat(controller.snapshot.value.hops).hasSize(2)
    }

    @Test fun aCancelledQueuedTraceCannotReplaceANewerOne() = runTest(dispatcher) {
        val controller = controller(this, RecordingBoxEngine(), 2_500)
        controller.pathTracer = ProgressiveHopTracer()
        controller.previewHop(OutboundEndpoint("old.example", 443))
        controller.cancelHop()
        assertThat(controller.snapshot.value.hopHost).isEqualTo("old.example")
        assertThat(controller.snapshot.value.hopIssue).isEqualTo(HopIssue.CANCELLED)
        controller.previewHop(OutboundEndpoint("new.example", 443))
        advanceTimeBy(40)
        runCurrent()
        val current = controller.snapshot.value
        assertThat(current.hopHost).isEqualTo("new.example")
        assertThat(current.hopIssue).isNull()
        assertThat(current.hops).hasSize(2)
    }

    @Test
    fun aLateTcpResultCompletesAPartialPathJustLikeAnEarlyResult() = runTest(dispatcher) {
        val reply = CompletableDeferred<Unit>()
        val controller = controller(
            this,
            RecordingBoxEngine(),
            hardStopTimeoutMs = 2_500,
            dialer = OutboundDialer { _, _ ->
                reply.await()
                Result.success(Unit)
            },
        )
        controller.pathTracer = HopTracer { _, _ ->
            listOf(
                HopStop(address = "192.0.2.1", country = null, timedOut = false),
                HopStop(address = null, country = null, timedOut = true),
            )
        }
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.refreshHop()
        runCurrent()
        val before = controller.snapshot.value
        assertThat(before.hops).hasSize(2)
        assertThat(before.hopRunning).isFalse()
        advanceTimeBy(110)
        reply.complete(Unit)
        runCurrent()
        val after = controller.snapshot.value
        assertThat(after.hopFinishedAt).isEqualTo(before.hopFinishedAt)
        assertThat(after.hops.take(2)).isEqualTo(before.hops)
        assertThat(after.hops).hasSize(3)
        assertThat(after.hops.last().address).isEqualTo(after.hopHost)
        assertThat(after.hops.last().synthetic).isTrue()
    }

    @Test
    fun connectDoesNotAwaitSlowHopWalkBeforeConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = SlowHopTracer(delayMs = 60_000)
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 1,
                watchdogTimeoutMs = 120_000,
                connectTimeoutMs = 120_000,
            ),
        )
        controller.pathTracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        // The path check goes past the VPN: connecting never starts it.
        assertThat(tracer.started).isFalse()
        controller.refreshHop()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.hopRunning).isTrue()
        assertThat(tracer.started).isTrue()
        assertThat(tracer.finished).isFalse()
        assertThat(controller.snapshot.value.hops).isEmpty()
    }

    @Test
    fun hopWalkPublishesPartialsWithoutBlockingConnect() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = ProgressiveHopTracer()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 1,
                watchdogTimeoutMs = 120_000,
                connectTimeoutMs = 120_000,
            ),
        )
        controller.pathTracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.refreshHop()
        runCurrent()
        assertThat(controller.snapshot.value.hopRunning).isTrue()
        assertThat(controller.snapshot.value.hops).hasSize(1)
        assertThat(controller.snapshot.value.hops[0].timedOut).isTrue()
        testScheduler.advanceTimeBy(10)
        runCurrent()
        assertThat(controller.snapshot.value.hops).hasSize(2)
        assertThat(controller.snapshot.value.hops[1].address).isEqualTo("10.0.0.1")
        assertThat(controller.snapshot.value.hopRunning).isTrue()
        testScheduler.advanceTimeBy(10)
        runCurrent()
        assertThat(controller.snapshot.value.hopRunning).isFalse()
        assertThat(controller.snapshot.value.hops).hasSize(2)
    }

    @Test
    fun connectNeverTracesThePathOnItsOwnOnlyTheButtonDoes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = CountingHopTracer()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 1,
                watchdogTimeoutMs = 120_000,
                connectTimeoutMs = 120_000,
            ),
        )
        controller.pathTracer = tracer
        reachConnected(this, controller, engine)
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.hopChecked).isFalse()

        testScheduler.advanceTimeBy(7_000)
        runCurrent()
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        controller.refreshHop()
        runCurrent()
        assertThat(tracer.calls).isEqualTo(1)
        assertThat(controller.snapshot.value.hopChecked).isTrue()
        assertThat(controller.snapshot.value.hops.first().address).isEqualTo("example.com")
    }

    @Test
    fun retriesNeverTraceThePath() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = CountingHopTracer()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            dialer = OutboundDialer { _, _ -> Result.failure(IllegalStateException("refused")) },
        )
        controller.pathTracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        testScheduler.advanceTimeBy(60_000)
        runCurrent()
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
    }

    @Test
    fun selectedServerCanBeTracedWithoutConnecting() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = CountingHopTracer()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.pathTracer = tracer

        controller.previewHop(OutboundEndpoint("example.com", 443))
        runCurrent()

        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.snapshot.value.hopHost).isEqualTo("example.com")
        assertThat(controller.snapshot.value.hopChecked).isTrue()
        assertThat(tracer.calls).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(0)
    }

    @Test
    fun connectTimeoutStartsReconnect() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStart = true)
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTING)

        testScheduler.advanceTimeBy(3_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTING)
        assertThat(engine.startCount).isEqualTo(1)

        testScheduler.advanceTimeBy(12_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.ConnectTimeout::class.java)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test fun fullDiagnosticIsASeparatePathAndCannotClaimTheRunningVpn() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.success(86))
        val controller = controller(this, engine, 2500)
        val profile = sampleProfile()
        assertThat(controller.diagnose(profile, EngineDefaults()) { true }?.getOrNull()).isEqualTo(86L)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.startCount).isEqualTo(0)
        assertThat(engine.idleConfigs.single()).doesNotContain("inbounds")
        assertThat(controller.folderReadings(listOf(profile)).paths[profile.id]?.latencyMs).isEqualTo(86L)
        assertThat(controller.diagnose(profile, EngineDefaults()) { false }).isNull()
        reachConnected(this, controller, engine)
        assertThat(controller.diagnose(profile, EngineDefaults()) { true }).isNull()
        assertThat(engine.idleConfigs).hasSize(1)
    }

    @Test fun aResourceErrorProvesThePathAndRestartRetainsTheHealthTargetAndCustomDefaults() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.success(86))
        val checked = mutableListOf<String>()
        val persisted = mutableListOf<SimpleSessionConfig>()
        val profile = sampleProfile()
        val controller = controller(this, engine, 2500, healthReply = { url ->
            checked += url
            Result.success(HealthReply(78, 503))
        }, persist = { record, publication -> publication.publish { record?.let(persisted::add) } })
        val target = "https://health.example/status?small=1"
        val defaults = EngineDefaults(tunMtu = 1410, bypassApps = listOf("org.mail"), directDnsServer = "9.9.9.9")
        assertThat(controller.diagnose(profile, defaults, target) { true }?.isSuccess).isTrue()
        assertThat(engine.checkedUrls.single()).isEqualTo(target)
        assertThat(controller.diagnose(profile, defaults, "http://bad.example") { true }).isNull()
        controller.connect(profile, catchAllNodes(), RunMode.FULL_VPN, "info", defaults, healthUrl = target)
        runCurrent()
        controller.checkPathNow()
        advanceTimeBy(1_500)
        runCurrent()
        assertThat(checked).containsExactly(target)
        assertThat(controller.snapshot.value.reachability).isEqualTo(TunnelReachability.VERIFIED)
        assertThat(controller.snapshot.value.tunnelHttpStatus).isEqualTo(503)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(78L)
        val origin = controller.snapshot.value.pathOrigin(controller.intentEpoch)
        assertThat(controller.reapplyRoutes(profile, catchAllNodes(), origin)).isTrue()
        runCurrent()
        assertThat(controller.reapplyRoutes(profile, catchAllNodes(), origin)).isFalse()
        assertThat(persisted).hasSize(2)
        assertThat(persisted.last().defaults).isEqualTo(defaults)
        assertThat(persisted.last().logLevel).isEqualTo("info")
        assertThat(persisted.last().healthUrl).isEqualTo(target)
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.tunnelHttpStatus).isNull()
        controller.disconnect()
        runCurrent()
        assertThat(
            controller.reapplyRoutes(profile, catchAllNodes(), controller.snapshot.value.pathOrigin(controller.intentEpoch))
        ).isFalse()
        assertThat(engine.startCount).isEqualTo(2)
        val restart = controller(this, engine, 2500)
        assertThat(restart.resumePersistentSession(persisted.last()) { true }).isTrue()
        assertThat(restart.sessionHealthUrl).isEqualTo(target)
        runCurrent()
        val first = restart.snapshot.value.pathOrigin(restart.intentEpoch)
        assertThat(restart.reapplyRoutes(profile.copy(dnsJson = "{}"), catchAllNodes(), first)).isFalse()
        val replaced = profile.copy(outbounds = profile.outbounds.map { it.copy(singBoxJson = "{}") })
        assertThat(restart.reapplyRoutes(replaced, catchAllNodes(), first)).isFalse()
        assertThat(restart.intentEpoch).isEqualTo(first.session.epoch)
        assertThat(restart.reapplyRoutes(profile.copy(name = "Новое имя"), catchAllNodes(), first)).isTrue()
        assertThat(persisted.last().toString()).doesNotContain("health.example")
    }

    @Test fun livePathSuppliesOneRatingAndLostNetworkDropsItImmediately() = runTest(dispatcher) {
        var online = true
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, 2500, tunnelHealthProbe = { Result.success(64L) },
            underlayAvailable = { online }
        )
        val profile = sampleProfile()
        reachConnected(this, controller, engine)
        advanceTimeBy(6000)
        runCurrent()
        val sample = controller.folderReadings(listOf(profile)).paths.getValue(profile.id)
        assertThat(sample.latencyMs).isEqualTo(64L)
        assertThat(sample.consecutiveSuccesses).isEqualTo(1)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(64L)
        online = false
        controller.onUnderlayLost()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(controller.snapshot.value.tunnelLatencyMs).isNull()
        assertThat(controller.folderReadings(listOf(profile)).paths).isEmpty()
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(6000)
        runCurrent()
        assertThat(controller.folderReadings(listOf(profile)).paths.getValue(profile.id).consecutiveSuccesses).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
    }

    private fun verifyInterruptedManualCheck(returnFailure: Boolean) = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(this, engine, 2_500, tunnelHealthProbe = {
            if (++checks == 1) {
                val interrupted = CancellationException("Only the measurement was cancelled")
                if (!returnFailure) throw interrupted
                Result.failure(interrupted)
            } else {
                Result.success(71L)
            }
        })
        reachConnected(this, controller, engine)
        controller.checkPathNow()
        advanceTimeBy(1_100)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        assertThat(controller.pathReading.value).isInstanceOf(PathReading.Waiting::class.java)
        assertThat(controller.snapshot.value.hold).isNull()
        assertThat(controller.snapshot.value.tunnelLatencyMs).isNull()
        assertThat(controller.snapshot.value.cause).isNull()
        repeat(5) { controller.checkPathNow() }
        advanceTimeBy(3_000)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        advanceTimeBy(2_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(71L)
        assertThat(controller.pathReading.value?.busy).isFalse()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p1")
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test
    fun aStoppedManualProbeReleasesThePathButtonAndTriesAgainWithoutAnOutage() =
        verifyInterruptedManualCheck(returnFailure = false)

    @Test
    fun aCancellationWrappedAsAResultIsNotAMissedHealthCheck() = verifyInterruptedManualCheck(returnFailure = true)

    @Test
    fun aRealDisconnectDoesNotRescheduleAProbeThatWasRunning() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        var exits = 0
        val controller = controller(this, engine, 2_500, tunnelHealthProbe = {
            checks++
            try {
                awaitCancellation()
            } finally {
                exits++
            }
        })
        reachConnected(this, controller, engine)
        controller.checkPathNow()
        advanceTimeBy(1_100)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        controller.disconnect()
        runCurrent()
        advanceTimeBy(90_000)
        runCurrent()
        assertThat(exits).isEqualTo(1)
        assertThat(checks).isEqualTo(1)
        assertThat(controller.pathReading.value).isNull()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun aStoppedStorageOperationMustFailClosedAndAllowAnotherUserStart() = runTest(dispatcher) {
        var unavailable = true
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { session, publication ->
            if (session != null && unavailable) throw CancellationException("Only the storage operation stopped")
            publication.publish {}
        })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
        assertThat(engine.startCount).isEqualTo(0)
        unavailable = false
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.disconnect()
    }

    @Test
    fun aStoppedNativeStartSchedulesRecoveryWhileTheServiceStillOwnsTheRequest() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(startError = CancellationException("Start stopped"), failOnStartNumber = 1)
        val controller = controller(this, engine, 2_500, reconnect = ReconnectSettings(maxAttempts = 3))
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.EngineStartFailed::class.java)
        val due = requireNotNull(controller.snapshot.value.nextCheckAtMs)
        assertThat(due).isIn(1L..60_000L)
        advanceTimeBy(due - 1L)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        advanceTimeBy(1L)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.disconnect()
    }

    private fun backupProfiles(): Map<String, Profile> {
        val primary = sampleProfile()
        val others = (2..3).map { number ->
            val id = "out-$number"
            primary.copy(
                id = "p$number", name = "резерв $number", selectedOutboundId = id,
                outbounds = primary.outbounds.map {
                    it.copy(id = id, singBoxJson = it.singBoxJson.replace("example.com", "b$number.example.com"))
                },
            )
        }
        return (listOf(primary) + others).associateBy { requireNotNull(it.selectedOutboundId) }
    }

    private fun ConnectionController.enableBackups(profiles: Map<String, Profile>, selectedAsFolder: Boolean = false) {
        updateSettings(
            ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), true,
            ManualFailoverGroup("g", "Папка", profiles.keys.toList(), selectedAsFolder = selectedAsFolder),
        )
    }

    private fun rulesFor(profile: Profile) = catchAllNodes().map { it.copy(profileId = profile.id) }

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
        assertThat(owner.folderReadings(profiles.values.toList()).resting).doesNotContain("p2")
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
        assertThat(owner.folderReadings(profiles.values.toList()).resting).doesNotContain("p2")
        owner.disconnect()
    }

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
        repeat(2) { assertThat(owner.takeBudget(key)).isTrue() }
        owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(engine.probedTags).hasSize(1)
        assertThat(owner.budgetWaitMs(key)).isEqualTo(60_000)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(chosen).isEmpty()
        assertThat(persisted).containsExactly("p1")
        assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p1")
        assertThat(owner.snapshot.value.banner).isNull()
        assertThat(owner.snapshot.value.nextCheckAtMs).isEqualTo(60_000L)
        assertThat(owner.snapshot.value.reserveNotBeforeMs).isEqualTo(60_000L)
        assertThat(owner.snapshot.value.vpnStatus).isEqualTo(VpnStatus.RESERVE_WAIT)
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

    private enum class RevisionAt { LIBRARY, CHECK, SAME, RULES, ASSEMBLY }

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
                    if (at == RevisionAt.LIBRARY || (reads == 2 && at == RevisionAt.ASSEMBLY)) cycle()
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
            val readings = owner.folderReadings(profiles.values.toList())
            assertThat(readings.resting).doesNotContain("p2")
            if (at == RevisionAt.LIBRARY || at == RevisionAt.CHECK) {
                assertThat(readings.paths).doesNotContainKey("p2")
            }
            if (at == RevisionAt.LIBRARY) assertThat(engine.probedTags).isEmpty()
            if (at == RevisionAt.LIBRARY || at == RevisionAt.CHECK) {
                owner.onEngineSignal(ConnectionCause.TunnelHealthFailed("still unavailable"))
                runCurrent()
                assertThat(chosen).containsExactly("p2")
                assertThat(owner.snapshot.value.activeProfileId).isEqualTo("p2")
            }
        }
        owner.disconnect()
    }

    @Test
    fun withdrawingPermissionDuringTheBackgroundReadDoesNotContactTheOldBackup() = runTest(dispatcher) {
        val profiles = backupProfiles()
        val checked = mutableListOf<String>()
        val owner = controller(this, RecordingBoxEngine(), 2_500, backupProbe = { endpoint, _, _ ->
            checked += endpoint.host
            BackupProbeResult(ok = true, latencyMs = 65, throughTunnel = false)
        })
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
        assertThat(owner.folderReadings(profiles.values.toList()).servers).doesNotContainKey("p2")
        owner.disconnect()
    }

    @Test
    fun withdrawingPermissionInFlightRetiresOnlyThatMeasurement() = runTest(dispatcher) {
        val profiles = backupProfiles()
        lateinit var owner: ConnectionController
        var checks = 0
        owner = controller(this, RecordingBoxEngine(), 2_500, backupProbe = { _, _, _ ->
            if (++checks == 1) {
                owner.updateSettings(ReconnectSettings(), false, null)
                owner.enableBackups(profiles)
            }
            BackupProbeResult(ok = true, latencyMs = 65, throughTunnel = false)
        })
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
        val readings = owner.folderReadings(profiles.values.toList())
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
        val observations = controller.folderReadings(profiles.values.toList())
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
        val controller = controller(this, RecordingBoxEngine(), 2_500, backupProbe = { endpoint, _, _ ->
            checked += endpoint.host
            if (checked.size == 1) throw CancellationException("First check interrupted")
            BackupProbeResult(ok = true, latencyMs = 65, throughTunnel = false)
        })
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
        val observations = controller.folderReadings(profiles.values.toList())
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
        assertThat(controller.folderReadings(listOf(candidate)).paths).isEmpty()
        assertThat(controller.folderReadings(listOf(candidate)).resting).isEmpty()
    }

    private suspend fun reachConnected(
        scope: TestScope,
        controller: ConnectionController,
        engine: RecordingBoxEngine,
    ) {
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        scope.runCurrent()
        check(controller.snapshot.value.state == ConnectionState.CONNECTED) {
            "expected CONNECTED after engine start, was ${controller.snapshot.value.state}"
        }
        engine.emit(EngineEvent.Status(64, 128, 64, 128, 1))
        scope.runCurrent()
        check(controller.snapshot.value.state == ConnectionState.CONNECTED) {
            "expected CONNECTED, was ${controller.snapshot.value.state}"
        }
    }

    private fun controller(
        scope: TestScope,
        engine: RecordingBoxEngine,
        hardStopTimeoutMs: Long,
        reconnect: ReconnectSettings = ReconnectSettings(maxAttempts = 1, watchdogTimeoutMs = 60_000),
        dialer: OutboundDialer = OutboundDialer { _, _ -> Result.success(Unit) },
        l7UrlTestEnabled: Boolean = false,
        tunnelHealthProbe: (suspend () -> Result<Long>)? = null,
        healthReply: (suspend (String) -> Result<HealthReply>)? = null,
        underlayAvailable: () -> Boolean = { true },
        persist: SessionPersistence = SessionPersistence.None,
        backupProbe: BackupProbe? = null,
    ): ConnectionController {
        val controller = ConnectionController(
            engine = engine,
            scope = scope.backgroundScope,
            hardStopTimeoutMs = hardStopTimeoutMs,
            outboundDialer = dialer,
            l7UrlTestEnabled = l7UrlTestEnabled,
            tunnelHealthProbe = when {
                healthReply != null -> { url, _, _ -> healthReply(url) }
                tunnelHealthProbe != null -> { _, _, _ -> tunnelHealthProbe().map { HealthReply(it) } }
                else -> null
            },
            tunnelProbeSchedule = {
                TunnelProbeSchedule(firstMs = { 5_000L }, confirmMs = { 4_000L }, cooldownMs = { 60_000L })
            },
            candidateGapMs = { 0L },
            pathDispatcher = dispatcher,
            underlayAvailable = underlayAvailable,
            persistSessionIntent = persist,
            backupProbe = backupProbe,
            backupDelayMs = { 1_000L },
            clock = { scope.testScheduler.currentTime },
            monotonicMs = { scope.testScheduler.currentTime },
        )
        controller.updateSettings(reconnect, failoverEnabled = false, group = null)
        return controller
    }

    private fun proxyRow(id: String, downlink: Long): LiveConn = LiveConn(
        id = id,
        app = "app.example",
        uid = 1,
        destHost = "1.1.1.1",
        destPort = 443,
        domain = "example.com",
        outbound = "proxy",
        via = LiveVia.PROXY,
        uplink = 10,
        downlink = downlink,
    )

    private fun sampleProfile(): Profile =
        Profile(
            id = "p1",
            name = "тест",
            createdAtEpochMs = 0,
            updatedAtEpochMs = 0,
            source = ProfileSource.JSON_PASTE,
            selectedOutboundId = "out-1",
            outbounds = listOf(
                NormalizedOutbound(
                    id = "out-1",
                    tag = "proxy",
                    type = "vless",
                    singBoxJson = """{"type":"vless","tag":"proxy","server":"example.com",""" +
                        """"server_port":443,"uuid":"11111111-1111-1111-1111-111111111111"}""",
                ),
            ),
            subscriptionUrl = null,
            lastRefreshEpochMs = null,
        )

    private fun catchAllNodes(): List<RuleNodeRecord> =
        listOf(
            RuleNodeRecord(
                id = "root",
                profileId = "p1",
                parentId = null,
                enabled = true,
                sortIndex = 0,
                action = "proxy",
                apps = emptyList(),
                domains = emptyList(),
                domainSuffixes = emptyList(),
                ipCidrs = emptyList(),
                geoip = emptyList(),
            ),
        )
}

private class CountingHopTracer : HopTracer {
    var calls: Int = 0

    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> {
        calls += 1
        return listOf(HopStop(address = target.host, country = null, timedOut = !dialOk))
    }
}

/** Blocks for [delayMs] so Connect must not join the hop job to reach Connected. */
private class SlowHopTracer(private val delayMs: Long) : HopTracer {
    @Volatile
    var started: Boolean = false

    @Volatile
    var finished: Boolean = false

    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> {
        started = true
        delay(delayMs)
        finished = true
        return listOf(HopStop(address = target.host, country = null, timedOut = !dialOk))
    }
}

/** Emits one hop per short delay — progressive strip updates. */
private class ProgressiveHopTracer : HopTracer {
    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> =
        error("use traceLive")

    override suspend fun traceLive(
        target: OutboundEndpoint,
        dialOk: () -> Boolean,
        onPartial: suspend (List<HopStop>) -> Unit,
    ): List<HopStop> {
        val first = listOf(HopStop(address = null, country = null, timedOut = true))
        onPartial(first)
        delay(10)
        val second = first + HopStop(address = "10.0.0.1", country = "ru", timedOut = false)
        onPartial(second)
        delay(10)
        return second
    }
}

private class RecordingBoxEngine(
    private val hangStop: Boolean = false,
    private val hangStart: Boolean = false,
    private val hangStartNumber: Int? = null,
    private val startError: Throwable? = null,
    private val failOnStartNumber: Int? = null,
    private val probeResult: Result<Int> = Result.success(0),
    /** Result of a check through a folder backup carried in the running core; null = [probeResult]. */
    private val standbyProbe: (String) -> Result<Int>? = { null },
) : BoxEngine {
    private val _events = MutableSharedFlow<EngineSignal>(extraBufferCapacity = 16)
    var startCount: Int = 0
    var stopCount: Int = 0
    var abortCount: Int = 0
    var probeCount: Int = 0
    val probedTags = mutableListOf<String>()

    val startedConfigs = mutableListOf<String>()
    val idleConfigs = mutableListOf<String>()
    val checkedUrls = mutableListOf<String>()
    override suspend fun probeIdle(
        config: ConfigAssembler.Diagnostic,
        url: String,
        timeoutMs: Int,
        stillCurrent: () -> Boolean,
    ): Result<Int>? {
        if (!stillCurrent()) return null
        checkedUrls += url
        idleConfigs += config.json
        return probeResult
    }
    val checkedBoostJson = mutableListOf<String>()
    var acceptBoost = true
    var boostReply: BoostProbe? = null
    override suspend fun probeBoost(tag: String, url: String, timeoutMs: Int) = boostReply

    override val isNativeAvailable: Boolean = true
    override var reportsIndividualConnections = false
    override val engineVersion: String = "fake"
    override val events: Flow<EngineSignal> = _events.asSharedFlow()

    var lastIntent = 0L
        private set

    override suspend fun validateCompiledConfig(compiledJson: String): Boolean {
        checkedBoostJson += compiledJson
        return acceptBoost
    }

    override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
        lastIntent = intent
        startCount += 1
        startedConfigs += compiledJson
        val shouldFail = when (failOnStartNumber) {
            null -> startError != null
            else -> startCount == failOnStartNumber
        }
        if (shouldFail) {
            throw startError ?: error("start failed")
        }
        if (hangStart || hangStartNumber == startCount) {
            delay(60_000)
            return
        }
        _events.emit(EngineSignal(intent, EngineEvent.Started))
    }

    override suspend fun stop() {
        stopCount += 1
        if (hangStop) {
            delay(60_000)
        }
    }

    var failAbort = false
    override fun abort() {
        abortCount += 1
        check(!failAbort) { "test host refused to stop" }
    }

    override suspend fun probeOutbound(tag: String, url: String, timeoutMs: Int): Result<Int> {
        probeCount += 1
        checkedUrls += url
        probedTags += tag
        if (tag.startsWith("standby-")) standbyProbe(tag)?.let { return it }
        return probeResult
    }

    suspend fun emit(event: EngineEvent, intent: Long = lastIntent) {
        _events.emit(EngineSignal(intent, event))
    }
}
