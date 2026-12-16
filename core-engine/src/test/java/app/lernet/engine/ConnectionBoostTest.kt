package app.lernet.engine

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveVia
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.VpnStatus
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionBoostTest : SimpleControllerFixture() {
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
            engine,
            backgroundScope,
            boost = ConnectionBoost(
                forProfile = { request },
                enabled = { true },
                labels = { plan ->
                    BoostSource("base", request.settings, request.members, labels).labelsFor(plan)
                },
            ),
        )
        reachConnected(this, controller, engine)
        val names = requireNotNull(controller.sites.exitNames(listOf(source, second)))
        assertThat(names.mainName).isEqualTo("тест · №1")
        assertThat(names.boostByTag.values).containsExactly("тест · №1", "тест · №2")
        val tag = names.boostByTag.entries.single { it.value == "тест · №2" }.key
        labels = labels.mapValues { "Новое имя" }
        assertThat(controller.sessionTrail.latest.value?.exitName?.text).isEqualTo("тест · №1")
        assertThat(controller.sites.exitNames(listOf(source))?.boostByTag?.get(tag)).isEqualTo("тест · №2")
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
            engine,
            backgroundScope,
            timing = ConnectionTiming(clock = now),
            boost = ConnectionBoost(
                runtime = runtime,
                network = { network },
                enabled = { saved && it == request.folderId },
                forProfile = { request.takeIf { saved } },
                labels = { plan ->
                    assignedReserve = plan.candidates.last().tag
                    BoostSource(
                        request.folderId, request.settings, request.members,
                        mapOf("p1" to "Основная", "p2" to reserveName)
                    ).labelsFor(plan)
                },
            ),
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
        verifyAutomaticMeasurements(engine, runtime, ::flow)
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

    private suspend fun TestScope.verifyAutomaticMeasurements(
        engine: RecordingBoxEngine,
        runtime: BoostRuntime,
        flow: (String, Long) -> LiveConn,
    ) {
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
            engine,
            backgroundScope,
            platform = ConnectionPlatform(
                persistSessionIntent = { record, publication -> publication.publish { stored = record } },
            ),
            boost = ConnectionBoost(
                runtime = runtime,
                forProfile = { request },
            ),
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
}
