package app.lernet.ui.home

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostOmissions
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostServiceRoute
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficWindow
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveReplyWindow
import app.lernet.engine.policy.TunnelReachability
import app.lernet.review.savedCandidate
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeBoostTest : HomeScreenFixture() {
    @Test fun failedRemovalIsVisibleEvenWithBoostOffAndALateConfirmationCannotRestartAnything() {
        val dispatcher = StandardTestDispatcher()
        val runtime = BoostRuntime(
            CoroutineScope(dispatcher), now = { dispatcher.scheduler.currentTime + 1_000 },
            dispatcher = dispatcher
        )
        val intents = mutableListOf<HomeIntent>()
        val base = database()
        val group = base.groups.single()
        val disabled = group.copy(connection = group.connection.copy(boost = FolderBoost(enabled = false)))
        val state = base.copy(
            groups = listOf(disabled),
            snapshot = ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "de", reachability = TunnelReachability.VERIFIED
            )
        )
        var allowed = true
        var reset = false
        val route = BoostServiceRoute(BoostService("watch", "Видео", listOf("video.test"), "https://video.test/"), "sel")
        val plan = BoostPlan(
            "base", listOf(route),
            state.profiles.map {
                savedCandidate(it.id, requireNotNull(it.selectedOutbound()))
            },
            "block", true
        )
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { allowed }, { BoostNetwork.identify("fixture", "Мобильная сеть") },
                probe = { exit, _ -> if (exit.profileId == "de") BoostProbe(BoostOutcome.TIMEOUT) else BoostProbe.reply(22) },
                select = { _, tag -> tag == "nl" || reset }
            )
        )
        try {
            dispatcher.scheduler.advanceTimeBy(16_000)
            assertEquals("nl", runtime.activity.value.services["watch"]?.profileId)
            allowed = false
            dispatcher.scheduler.advanceTimeBy(2_000)
            showBoost(runtime, intents) { state }
            val key = ui.onNodeWithTag("home_boost")
            key.assertTextEquals("Boost · сбой сброса").performScrollTo().performClick()
            ui.onNodeWithTag("folder-boost-toggle").assertIsOff()
            ui.onNodeWithText("Не удалось снять прежнее правило").assertIsDisplayed()
            val apply = ui.onNodeWithTag("boost-reconnect").performScrollTo().assertIsEnabled()
            capture("android-boost-removal-unconfirmed", dialog = true)
            apply.performClick()
            val confirm = ui.onNodeWithTag("boost-reconnect-confirm").assertIsEnabled()
            reset = true
            dispatcher.scheduler.advanceTimeBy(2_000)
            confirm.assertIsNotEnabled()
            ui.onNodeWithText("Сеанс уже изменился", substring = true).assertExists()
            ui.onNodeWithText("Назад").performClick()
            ui.onNodeWithTag("boost-reconnect").assertDoesNotExist()
            ui.onNodeWithText("Назад").performClick()
            key.assertTextEquals("Boost · выкл.")
            assertTrue(intents.isEmpty())
        } finally {
            runtime.detach()
        }
    }

    @Test fun restartingBoostRequiresConsentForTheCurrentLaunchAndIgnoresTrafficTicks() {
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de", counterGeneration = 9L,
            reachability = TunnelReachability.VERIFIED, activeOutboundId = "out",
        )
        var state by mutableStateOf(database().copy(snapshot = session, intentEpoch = 5))
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(
                        state,
                        { sent += it },
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}),
                    )
                }
            }
        }
        ui.onNodeWithTag("home_boost").performScrollTo().performClick()
        ui.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        val approve = ui.onNodeWithTag("boost-reconnect-confirm")
        approve.assertIsEnabled()
        ui.runOnIdle { state = state.copy(snapshot = session.copy(tunnelLatencyMs = 57, downlinkTotal = 100L)) }
        approve.assertIsEnabled()
        ui.runOnIdle { state = state.copy(snapshot = session.copy(counterGeneration = 10L)) }
        approve.assertIsNotEnabled()
        capture("android-boost-restart-expired", true)
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Переподключить", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        ui.onNodeWithText("Назад").performClick()
        ui.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        ui.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        approve.assertIsEnabled()
        ui.runOnIdle { state = state.copy(intentEpoch = 7) }
        approve.assertIsNotEnabled()
        ui.onNodeWithText("Назад").performClick()
        ui.onNodeWithText("Статистика Boost").assertIsDisplayed()
        assertTrue(sent.isEmpty())
        ui.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        approve.assertIsEnabled().performClick()
        assertTrue((sent.single() as HomeIntent.SetFolderConnection).reconnect)
    }

    @Test fun oneTouchDistinguishesArmedMissingObservingAndStoppedWithoutSendingAnyTraffic() {
        ReportSession().checkReport()
    }

    private fun showBoost(
        runtime: BoostRuntime,
        intents: MutableList<HomeIntent>,
        scale: () -> Int = { 125 },
        current: () -> HomeUiState,
    ) {
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(scale(), true) {
                    HomeScreen(
                        current(),
                        { intents += it },
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}, boostRuntime = runtime),
                    )
                }
            }
        }
    }

    private inner class ReportSession {
        private val dispatcher = StandardTestDispatcher()
        private val runtime = BoostRuntime(CoroutineScope(dispatcher), now = { 10_000 }, dispatcher = dispatcher)
        private val intents = mutableListOf<HomeIntent>()
        private var state by mutableStateOf(database())
        private var scale by mutableStateOf(100)
        private val connected = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED,
            activeProfileId = "de", serverTcpMs = 46, reachability = TunnelReachability.VERIFIED
        )
        private val window = BoostTrafficWindow()
        private val key get() = ui.onNodeWithTag("home_boost")
        private val replies = List(120) { BoostTraffic("id-$it", "video.example", "proxy", 10_000, null, 24, 72) }

        fun checkReport() {
            showBoost(runtime, intents, scale = { scale }) { state }
            checkBeforeStart()
            attach()
            try {
                dispatcher.scheduler.runCurrent()
                checkOtherProtocols()
                openReport()
                switchExitWhileVisible()
                interruptAndRecover()
                checkStoppedHistory()
            } finally {
                runtime.detach()
            }
        }

        private fun checkBeforeStart() {
            key.assertTextEquals("Boost · при старте").assertIsDisplayed().performTouchInput { click(center) }
            ui.onNodeWithText("Нет подключения").assertIsDisplayed()
            ui.onNodeWithText("Папка · База").assertIsDisplayed()
            ui.onNodeWithText("Проверок пока нет").performScrollTo().assertIsDisplayed()
            ui.onNodeWithTag("boost-traffic").assertDoesNotExist()
            ui.onNodeWithTag("boost_report_settings").performClick()
            ui.onNodeWithTag("folder-boost-toggle").assertIsOn()
            ui.onNodeWithText("Назад").performClick()
            ui.runOnIdle { state = state.copy(snapshot = connected) }
            key.assertTextEquals("Boost · не запущен").performTouchInput { click(center) }
            ui.onNodeWithText("В этом сеансе Boost не запущен").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Назад").performClick()
        }

        private fun attach() {
            val plan = BoostPlan(
                "base", emptyList(),
                state.profiles.map {
                    savedCandidate(it.id, requireNotNull(it.selectedOutbound()))
                },
                "block", true, BoostAutoPlan("proxy", emptyList())
            )
            runtime.attach(
                "test", plan,
                BoostAccess(
                    { true }, { true }, { BoostNetwork.identify("fixture", "Мобильная сеть") },
                    probe = { _, _ -> error("Unsolicited probe") }, select = { _, _ -> error("Unsolicited switch") },
                    traffic = { window.sample(10_000) }
                )
            )
        }

        private fun tick() {
            dispatcher.scheduler.advanceTimeBy(1_000)
            dispatcher.scheduler.runCurrent()
        }

        private fun checkOtherProtocols() {
            key.assertTextEquals("Boost · ждём данные")
            val excluded = BoostOmissions(10_000)
            for (port in listOf(443, 8443)) {
                BoostTraffic.userHttps(
                    "outside-$port", BoostTraffic.Route("private.example", port, "udp", "tun-in", "proxy"),
                    10_000, null, 24, 72, excluded
                )
            }
            window.update(emptyList(), 10_000, reset = true, excluded = excluded)
            tick()
            key.assertTextEquals("Boost · наблюдаем").performClick()
            ui.onNodeWithText("Есть UDP на порту 443", substring = true).performScrollTo().assertIsDisplayed()
            val details = ui.onNodeWithTag("boost_coverage_details")
            details.performScrollTo().performClick()
            ui.onNodeWithText("Есть соединения на других портах", substring = true).performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("private.example", substring = true).assertDoesNotExist()
            capture("android-home-boost-coverage", dialog = true)
            details.performScrollTo().performClick()
            ui.onNodeWithText("Есть соединения на других портах", substring = true).assertDoesNotExist()
            ui.onNodeWithText("Закрыть").performClick()
        }

        private fun openReport() {
            window.beginSession()
            window.update(replies, 10_000, reset = true)
            tick()
            key.assertTextEquals("Boost · 120/120")
            capture("android-home-boost-observing")
            key.performTouchInput { click(center) }
            ui.onNodeWithText("Статистика Boost").assertIsDisplayed()
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            ui.onNodeWithText("video.example").assertDoesNotExist()
            ui.onNodeWithText("Папка · База").assertIsDisplayed()
            ui.onNodeWithText("Обычные ответы видны на графике.", substring = true).assertExists()
            capture("android-home-boost-report", dialog = true)
        }

        private fun switchExitWhileVisible() {
            val paused = connected.copy(
                channel = ChannelHealth.PIPE_SILENT,
                pipeSilentCount = 2, pipeTunnelCount = 2,
                liveReplies = LiveReplyWindow(2, 2, 2)
            )
            ui.runOnIdle { state = state.copy(snapshot = paused) }
            ui.onNodeWithTag("home_wait_open").assertExists()
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            // Changing the active connection or the geometry of the key cannot close an open report.
            ui.runOnIdle {
                scale = 150
                state = state.copy(snapshot = connected.copy(activeProfileId = "nl"))
            }
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            capture("android-home-boost-resized", dialog = true)
            ui.runOnIdle {
                scale = 100
                state = state.copy(snapshot = connected)
            }
        }

        private fun interruptAndRecover() {
            window.interrupt()
            tick()
            ui.onNodeWithText("Восстанавливаем наблюдение").assertIsDisplayed()
            ui.onNodeWithText("До перерыва · с ответом 120 из 120").assertIsDisplayed()
            capture("android-home-boost-interrupted", dialog = true)
            ui.onNodeWithText("Закрыть").performClick()
            key.assertTextEquals("Boost · нет данных").performClick()
            window.update(replies, 10_000, reset = true)
            tick()
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            ui.onNodeWithText("В наблюдении был перерыв", substring = true).assertIsDisplayed()
            ui.onNodeWithTag("boost_report_settings").performClick()
            ui.onNodeWithTag("folder-boost-toggle").assertIsOn()
            ui.onNodeWithText("Назад").performClick()
        }

        private fun checkStoppedHistory() {
            // The late snapshot is still present in the runtime after the stop.
            ui.runOnIdle { state = state.copy(snapshot = ConnectionSnapshot.idle()) }
            key.assertTextEquals("Boost · при старте").performClick()
            ui.onNodeWithText("Нет подключения").assertIsDisplayed()
            ui.onNodeWithText("С ответом · 120 Без ответа · 0").assertDoesNotExist()
            ui.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            ui.onNodeWithText("С ответом · 120").assertIsDisplayed()
            ui.onNodeWithTag("boost_volume_back").performClick()
            ui.onNodeWithText("Закрыть").performClick()
            ui.runOnIdle { state = state.copy(settings = state.settings.copy(selectedFolderId = null)) }
            key.assertDoesNotExist()
            ui.runOnIdle { assertTrue(intents.isEmpty()) }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aShortPhoneWithLargeLettersCanReachAndCancelSetup() {
        val model = database()
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(
                        model,
                        { sent += it },
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}),
                    )
                }
            }
        }
        val key = ui.onNodeWithTag("home_boost").performScrollTo().assertIsDisplayed()
        capture("android-home-boost-short")
        key.performTouchInput { click(center) }
        ui.onNodeWithTag("folder-boost-statistics").performScrollTo().assertIsDisplayed()
        capture("android-home-boost-setup-short", dialog = true)
        ui.onNodeWithText("Назад").performClick()
        ui.onNodeWithTag("home_profile_change").performScrollTo().assertIsDisplayed()
        assertTrue(sent.isEmpty())
    }
}
