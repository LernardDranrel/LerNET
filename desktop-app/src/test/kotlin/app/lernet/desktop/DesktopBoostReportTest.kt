package app.lernet.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficCounts
import app.lernet.engine.boost.BoostTrafficSample
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.BoostWatchReplay
import app.lernet.review.recordPastChecks
import app.lernet.review.savedCandidate
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopBoostReportTest : HomeRenderFixture() {
    private inner class BoostReport {
        val dir = Files.createTempDirectory("lernet-home-boost")
        val initial = sample()
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val selected = initial.copy(
            selectedFolderId = "work",
            groups = initial.groups.map { if (it.id == "work") it.copy(connection = policy) else it }
        )

        init {
            DesktopStore(dir).save(selected)
        }

        val controller = DesktopController(DesktopStore(dir))
        val phase = mutableStateOf(VpnStatus.ONLINE)
        val content = theme {
            ProfileHome(
                controller,
                HomeConnection(
                    selected,
                    tunnel = TunnelSnapshot(TunnelStatus.RUNNING),
                    vpn = phase.value,
                    probes = emptyMap(),
                    tunnelLatencyMs = null,
                    trace = TraceSnapshot(),
                    runningProfileId = "nl",
                ),
                evidence = HomeEvidence(localProxy = null, tried = null, diagnostics = CoreDiagnostics()),
                navigation = HomeCommands(onOpenRules = {}, onOpenConfig = {}),
                library = HomeLibraryActions(onImport = {}, onOpenLibrary = {}, reducedMotion = true),
            )
        }
        val scene = ImageComposeScene(824, 765, Density(1f), content = content)
        fun resize(width: Int) {
            scene.constraints = Constraints.fixed(width, 765)
            settle(scene)
            assertThat(nodeWithTag(scene, "home_center").boundsInRoot.width).isWithin(1f).of(width.toFloat())
        }

        private fun openFolder() {
            shot(scene, "windows-home-boost-not-running")
            assertThat(texts(scene)).contains("Boost · не запущен")
            clickTag(scene, "home_profile_details")
            shot(scene, "windows-home-folder-target")
            assertThat(texts(scene)).containsAtLeast("В редакторе откроется «Нидерланды»", "Выход · Нидерланды")
            resize(390)
            assertThat(texts(scene)).contains("В редакторе откроется «Нидерланды»")
            resize(824)
            assertThat(texts(scene)).contains("В редакторе откроется «Нидерланды»")
            clickTag(scene, "cassette_close")
        }

        val network = BoostNetwork.identify("review", "Ethernet")
        val members = listOf("nl", "de").map { id ->
            val saved = selected.profiles.single { it.id == id }
            savedCandidate(id, requireNotNull(saved.selectedOutbound))
        }
        val plan = BoostPlan("work", emptyList(), members, "block", true, BoostAutoPlan("proxy", emptyList()))

        // A flow predating the attachment is deliberately ignored by Boost.
        val start by lazy { controller.boostRuntime.nowMs() }
        val feed = AtomicReference(BoostFeedState.LIVE)
        val outside = AtomicBoolean(true)

        private fun attachTraffic() {
            controller.boostRuntime.attach(
                "test", plan,
                BoostAccess(
                    { true }, { true }, { network },
                    probe = { _, _ -> error("Unsolicited probe") }, select = { _, _ -> error("Unsolicited switch") },
                    traffic = {
                        if (outside.get()) {
                            BoostTrafficSample(
                                emptyList(),
                                omissions = mapOf(
                                    BoostExclusion.UDP_443 to start, BoostExclusion.OTHER_PORT to start,
                                )
                            )
                        } else {
                            BoostTrafficSample(
                                List(120) {
                                    BoostTraffic("id-$it", "video.example", "proxy", start, null, 24, 72)
                                },
                                feed.get()
                            )
                        }
                    }
                )
            )
            val initialLimit = System.nanoTime() + 8_000_000_000L
            while (controller.boostRuntime.activity.value.coverage?.exclusions?.size != 2 &&
                System.nanoTime() < initialLimit
            ) {
                Thread.sleep(10)
            }
            assertThat(controller.boostRuntime.activity.value.traffic).isEqualTo(BoostTrafficCounts())
        }

        private fun verifyExclusions() {
            val before = ImageComposeScene(490, 702, Density(1f, 1.15f), content = content)
            try {
                settle(before)
                clickTag(before, "home_boost")
                clickTag(before, "boost_coverage_details")
                shot(before, "windows-home-boost-coverage")
                val report = texts(before).joinToString(" ")
                assertThat(report).contains("Есть UDP на порту 443")
                assertThat(report).contains("Есть соединения на других портах")
                assertThat(controller.boostRuntime.journal.observations.value).isEmpty()
            } finally {
                before.close()
            }
        }

        private fun verifyReportAndResize() {
            outside.set(false)
            val limit = System.nanoTime() + 5_000_000_000L
            while (controller.boostRuntime.activity.value.traffic?.evaluated != 120L && System.nanoTime() < limit) Thread.sleep(10)
            assertThat(controller.boostRuntime.activity.value.traffic).isEqualTo(BoostTrafficCounts(120, 120))
            shot(scene, "windows-home-boost-observing")
            assertThat(texts(scene)).contains("Boost · 120/120")
            clickTag(scene, "home_boost")
            shot(scene, "windows-home-boost-report")
            val shown = texts(scene)
            assertThat(shown).contains("Папка · Работа")
            assertThat(shown).contains("1 ч · 120 из 120 с ответом")
            assertThat(shown.joinToString()).contains("Обычные ответы видны на графике.")
            assertThat(shown).containsAtLeast("Статистика Boost", "С ответом · 120   Без ответа · 0", "Проверок пока нет")
            assertThat(shown).doesNotContain("video.example")
            resize(390)
            assertThat(texts(scene)).containsAtLeast("Статистика Boost", "С ответом · 120   Без ответа · 0")
            resize(824)
            assertThat(texts(scene)).contains("Статистика Boost")
            // ImageComposeScene keeps its backing surface size when constraints change.
            val narrow = ImageComposeScene(390, 765, Density(1f), content = content)
            try {
                settle(narrow)
                clickTag(narrow, "home_boost")
                shot(narrow, "windows-home-boost-resized")
                assertThat(texts(narrow)).containsAtLeast("Статистика Boost", "С ответом · 120   Без ответа · 0")
            } finally {
                narrow.close()
            }
        }

        fun awaitFeed(state: BoostFeedState) {
            feed.set(state)
            val until = System.nanoTime() + 8_000_000_000L
            while (controller.boostRuntime.activity.value.coverage?.feed != state && System.nanoTime() < until) Thread.sleep(10)
            assertThat(controller.boostRuntime.activity.value.coverage?.feed).isEqualTo(state)
        }

        private fun verifyRecovery() {
            awaitFeed(BoostFeedState.RESTORING)
            shot(scene, "windows-home-boost-interrupted")
            assertThat(texts(scene)).containsAtLeast("Восстанавливаем наблюдение", "До перерыва · с ответом 120 из 120")
            awaitFeed(BoostFeedState.LIVE)
            shot(scene, "windows-home-boost-resumed")
            assertThat(texts(scene)).contains("С ответом · 120   Без ответа · 0")
            clickTag(scene, "boost_report_settings")
            shot(scene, "windows-home-boost-settings")
            assertThat(texts(scene)).contains("Смена выхода по сервисам")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(controller.state.value.saved.groups.first().connection).isEqualTo(policy)
        }

        fun verify() {
            try {
                openFolder()
                attachTraffic()
                verifyExclusions()
                verifyReportAndResize()
                verifyRecovery()
            } finally {
                scene.close()
                controller.close()
            }
        }
    }

    @Test fun folderKeyOpensTheActualReportWithoutStartingTheCore() {
        BoostReport().verify()
    }

    @Test fun anOfflineFolderChecksTheSavedExitBeforeCreditingThePreviousServer() {
        val dir = Files.createTempDirectory("lernet-home-boost-history")
        val initial = sample()
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val selected = initial.copy(
            selectedFolderId = "work",
            groups = initial.groups.map { if (it.id == "work") it.copy(connection = policy) else it }
        )
        DesktopStore(dir).save(selected)
        val controller = DesktopController(
            DesktopStore(dir),
            runtime = WindowsRuntime(coreExecutable = { error("Offline report") }),
        )
        val retained = selected.profiles.single { it.id == "de" }
        recordPastChecks(
            controller.boostRuntime,
            "work",
            "nl",
            "de",
            requireNotNull(retained.selectedOutbound).singBoxJson
        )
        val scene = ImageComposeScene(
            620, 900, Density(1f),
            content = theme {
                ProfileHome(
                    controller,
                    HomeConnection(
                        selected,
                        tunnel = TunnelSnapshot(TunnelStatus.STOPPED),
                        vpn = VpnStatus.OFF,
                        probes = emptyMap(),
                        tunnelLatencyMs = null,
                        trace = TraceSnapshot(),
                    ),
                    evidence = HomeEvidence(localProxy = null, tried = null, diagnostics = CoreDiagnostics()),
                    navigation = HomeCommands(onOpenRules = {}, onOpenConfig = {}),
                    library = HomeLibraryActions(onImport = {}, onOpenLibrary = {}, reducedMotion = true),
                )
            }
        )
        try {
            settle(scene)
            clickTag(scene, "home_boost")
            assertThat(texts(scene)).containsAtLeast("Статистика Boost", "Нет подключения")
            val deadline = System.nanoTime() + 4_000_000_000L
            val past = "Нидерланды · прежняя версия 1"
            while (past !in texts(scene) && System.nanoTime() < deadline) settle(scene)
            shot(scene, "windows-boost-replaced-offline")
            assertThat(texts(scene)).containsAtLeast("Нидерланды", past, "3 / 5", "5 / 5", "Нет замеров")
            assertThat(texts(scene).joinToString()).doesNotContain("Выше доля ответов")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun activeDomainsRemainSearchableFromFolderSettingsAfterTheQueueShrinks() {
        val replay = BoostWatchReplay()
        replay.fillQueue()
        val scene = ImageComposeScene(480, 860, Density(1f, 1.15f), content = theme { replay.Dialog(settings = true) })
        try {
            settle(scene)
            assertThat(texts(scene)).contains("Найдено автоматически · 128")
            assertThat(texts(scene).joinToString()).doesNotContain("site-1.example")
            clickTag(scene, "boost_detected_services")
            assertThat(texts(scene)).contains("Найденные домены")
            assertThat(texts(scene)).contains("Сейчас · Берлин · На линии")
            shot(scene, "windows-boost-discovered")
            clickTag(scene, "boost_services_back")
            assertThat(texts(scene)).contains("Найдено автоматически · 128")
            assertThat(texts(scene)).doesNotContain("Найденные домены")
            replay.finishQueue()
            settle(scene)
            assertThat(texts(scene)).contains("Найдено автоматически · 37")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun delayedChecksAndPassiveTotalsRemainDistinctDuringATrafficBurst() {
        val replay = BoostWatchReplay()
        replay.fillQueue()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            assertThat(texts(scene).joinToString()).contains("автопроверок · 1.")
            assertThat(texts(scene).joinToString()).doesNotContain("Снято с очереди")
            assertThat(texts(scene)).contains("С ответом · 0   Без ответа · 258")
            replay.finishQueue()
            settle(scene)
            assertThat(texts(scene).joinToString()).contains("Снято с очереди · 91.")
            assertThat(texts(scene)).contains("Сейчас · Берлин · На линии")
            shot(scene, "windows-boost-queue")
            clickTag(scene, "boost_report_service")
            assertThat(texts(scene)).contains("Сервисы и выходы")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun recentTrafficAppearsOnlyOnDemandAndARefreshIncludesTheDelayedReply() {
        val replay = BoostWatchReplay()
        replay.observeHosts()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        fun awaitScreen(title: String) {
            val until = System.nanoTime() + 2_000_000_000L
            while (title !in texts(scene) && System.nanoTime() < until) settle(scene)
            assertThat(texts(scene)).contains(title)
            assertThat(texts(scene).joinToString()).doesNotContain(".example")
        }
        fun awaitHost(text: String) {
            awaitScreen("Открываем список…")
            replay.finishInspection()
            settle(scene)
            assertThat(texts(scene).joinToString()).contains(text)
        }
        try {
            settle(scene)
            assertThat(texts(scene).joinToString()).doesNotContain(".example")
            val reveal = nodeWithTag(scene, "boost_recent_open").config[SemanticsActions.OnClick].action!!
            clickTag(scene, "boost_recent_open")
            awaitHost("video.example")
            assertThat(texts(scene)).containsAtLeast("С ответом · 0  Без ответа · 1", "media.example")
            assertThat(texts(scene).joinToString()).doesNotContain("private-")
            shot(scene, "windows-boost-recent-125")
            clickTag(scene, "boost_recent_unanswered")
            assertThat(texts(scene)).contains("video.example")
            assertThat(texts(scene)).doesNotContain("media.example")
            shot(scene, "windows-boost-recent-filtered-125")
            replay.lateReply()
            settle(scene)
            assertThat(texts(scene)).contains("С ответом · 0  Без ответа · 1")
            clickTag(scene, "boost_recent_refresh")
            awaitHost("media.example")
            assertThat(texts(scene)).doesNotContain("С ответом · 0  Без ответа · 1")
            assertThat(texts(scene)).contains("С ответом · 1  Без ответа · 0")
            clickTag(scene, "boost_recent_done")
            awaitScreen("Статистика Boost")
            reveal()
            settle(scene)
            replay.finishInspection()
            settle(scene)
            assertThat(texts(scene)).contains("Статистика Boost")
            assertThat(texts(scene).joinToString()).doesNotContain(".example")
            clickTag(scene, "boost_recent_open")
            awaitHost("video.example")
            replay.close()
            settle(scene)
            awaitScreen("Статистика Boost")
        } finally {
            scene.close()
            replay.close()
        }
    }
}
