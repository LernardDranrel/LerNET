package app.lernet.ui.expert

import android.app.Application
import android.app.Dialog
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostCandidate
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficSample
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.BoostInventoryReplay
import app.lernet.review.BoostVersionReplay
import app.lernet.review.BoostWatchReplay
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoostEvidenceDialogTest : DeviceDialogFixture() {
    @Test fun aQuietCounterAndMissingObservationsCanBeToldApartBeforeAnyHttpsChecks() {
        val replay = BoostWatchReplay()
        try {
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            val bars = rule.onNodeWithTag("boost-volume-bars")
            val note = rule.onNodeWithTag("boost-volume-note")
            fun select(index: Int, expected: String) {
                bars.performSemanticsAction(SemanticsActions.SetProgress) { it(index.toFloat()) }
                note.assertTextContains(expected, substring = true)
            }
            bars.performSemanticsAction(SemanticsActions.SetProgress) { check(!it(Float.NaN)) }
            val minutes = rule.onNodeWithTag("boost-volume-minutes")
            minutes.assertTextEquals("Минут с данными · 1 из 60")
            select(11, "Счётчик работал")
            minutes.assertTextEquals("Минут с данными · 1 из 5")
            capture("android-boost-quiet-125")
            rule.runOnIdle { replay.runQuarterHour() }
            note.assertTextContains("Счётчик работал", substring = true)
            rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 0")
            rule.onNodeWithTag("boost_volume_live").performScrollTo().performClick()
            rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 6")
            minutes.assertTextEquals("Минут с данными · 16 из 60")
            select(3, "наблюдений нет")
            minutes.assertDoesNotExist()
            select(8, "Счётчик работал")
            minutes.assertTextEquals("Минут с данными · 1 из 5")
            select(9, "был перерыв")
            capture("android-boost-gap-125")
            select(10, "нагрузки")
            capture("android-boost-limit-125")
            rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 0")
            rule.onNodeWithText("media.test", substring = true).assertDoesNotExist()
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aFolderExplainsSkippedCassettesAndNeverReusesConsentForAReplacementPrimary() {
        val replay = BoostInventoryReplay()
        fun awaitText(text: String) {
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        try {
            rule.setContent { LerNetTheme { InstrumentAppearance(135, true) { replay.Dialog() } } }
            awaitText("Подходят для Boost · 2 из 5")
            rule.onNodeWithTag("boost-reconnect").assertDoesNotExist()
            rule.onNodeWithTag("boost_inventory").performScrollTo().performClick()
            val list = rule.onNodeWithTag("boost_inventory_list")
            list.performScrollToNode(hasText("Не выбран выход"))
            list.performScrollToNode(hasText("Зависит от другого выхода"))
            list.performScrollToNode(hasText("Этот тип выхода не подходит для Boost"))
            rule.onNodeWithText("private", substring = true).assertDoesNotExist()
            rule.onNodeWithText("secret-other-hop", substring = true).assertDoesNotExist()
            capture("android-boost-candidates-135")
            rule.onNodeWithTag("boost_inventory_back").performClick()
            rule.runOnIdle { replay.addReserve() }
            awaitText("Подходят для Boost · 3 из 5")
            val restart = rule.onNodeWithTag("boost-reconnect")
            restart.performScrollTo().assertIsEnabled()
            capture("android-boost-added-reserve")
            restart.performClick()
            val confirm = rule.onNodeWithTag("boost-reconnect-confirm")
            confirm.assertIsEnabled()
            rule.runOnIdle { replay.replacePrimary() }
            awaitText("Сеанс уже изменился")
            confirm.assertIsNotEnabled()
            rule.onNodeWithText("Назад").performClick()
            awaitText("Основной выход изменился")
            restart.assertDoesNotExist()
            rule.onNodeWithText("Основной выход изменился", substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Выход изменён или удалён из папки", substring = true).assertDoesNotExist()
            capture("android-boost-different-primary")
        } finally {
            replay.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun expiredSelectionCannotShowAnotherNetworksProbesOrMoveTheBarBeingInspected() {
        var clock = 1_790_000_000_000L
        val cable = BoostNetwork.identify("alpha", "Кабель")
        val mobile = BoostNetwork.identify("beta", "Мобильная сеть")
        var current = cable
        val dispatcher = StandardTestDispatcher()
        val runtime = BoostRuntime(CoroutineScope(dispatcher), now = { clock }, dispatcher = dispatcher)
        val members = listOf("de" to "Германия", "nl" to "Нидерланды")
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.test", "https://mail.test/"))
        val policy = FolderConnection(boost = FolderBoost(true, services = listOf(service)))
        fun record(on: BoostNetwork) = runtime.journal.record(
            BoostObservation("test", service.id, service.probeUrl, "de", on, clock, BoostOutcome.REPLY, 30)
        )
        record(cable)
        record(mobile)
        val plan = BoostPlan(
            "test", emptyList(), members.map { (id, _) -> BoostCandidate(id, id, null, id, null) },
            "block", true, BoostAutoPlan("proxy", emptyList())
        )
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { true }, { current },
                probe = { _, _ -> error("No active checks") }, select = { _, _ -> error("No switches") },
                traffic = {
                    BoostTrafficSample(
                        List(if (current == cable) 2 else 7) {
                            BoostTraffic("$clock-$it", "video.test", "proxy", clock, null, 24, 72)
                        }
                    )
                }
            )
        )
        try {
            dispatcher.scheduler.runCurrent()
            openCableTraffic(members, policy, runtime)
            val active = rule.onNodeWithTag("boost-volume-network")
            val total = rule.onNodeWithTag("boost-volume-replied")
            active.assertTextContains("Кабель")
            total.assertTextEquals("С ответом · 2")
            rule.onNodeWithTag("boost-volume-bars").performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
            val interval = rule.onNodeWithTag("boost-volume-interval")
            val label = interval.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            rule.runOnIdle {
                clock += 86_460_000L
                current = mobile
                record(mobile)
                dispatcher.scheduler.advanceTimeBy(3000)
                dispatcher.scheduler.runCurrent()
            }
            assertEquals(7L, runtime.history.record.value.periods.sumOf { it.counts.replied })
            interval.assertTextEquals(label)
            total.assertTextEquals("С ответом · 2")
            rule.onNodeWithText("Снимок на ", substring = true).assertExists()
            capture("android-boost-fixed-interval")
            rule.onNodeWithTag("boost_minute_open").performScrollTo().performClick()
            rule.onNodeWithTag("boost_minutes_summary").assertTextEquals("За интервал с ответом · 2   Без ответа · 0")
            rule.onNodeWithText("Кабель").assertExists()
            rule.onNodeWithTag("boost_minutes_back").performClick()
            interval.assertTextEquals(label)
            checkExpiredSelection()
        } finally {
            runtime.detach()
        }
    }

    @Test fun explicitlySelectedDomainDoesNotTurnIntoADifferentOneWhenHistoryRollsOver() {
        var clock = 1_790_000_000_000L
        val network = BoostNetwork.identify("wifi", "Wi-Fi")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext), now = { clock })
        fun domain(host: String) = runtime.journal.record(
            BoostObservation(
                "test", host, "https://$host/", "de",
                network, clock, BoostOutcome.REPLY, 24, automaticDomain = host
            )
        )
        domain("old.test")
        domain("news.test")
        rule.setContent {
            LerNetTheme {
                FolderConnectionDialog(
                    FolderSource(
                        "Работа",
                        members = listOf("de" to "Берлин"),
                        initial = FolderConnection(boost = FolderBoost(true)),
                        autoSwap = true,
                    ),
                    session = FolderSession(folderId = "test", boostRuntime = runtime),
                    initialPage = FolderPage.BOOST,
                    close = {},
                ) { _, _ -> error("Read only") }
            }
        }
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        val pick = rule.onNodeWithTag("boost_report_service")
        pick.performScrollTo().performClick()
        rule.onNodeWithText("old.test · проверок 1", substring = true).performClick()
        pick.assertTextContains("old.test")
        rule.runOnIdle {
            clock += 86_460_000L
            domain("new.test")
        }
        pick.performScrollTo().assertTextContains("Выбрать другой сервис")
        rule.onNodeWithText("new.test").assertDoesNotExist()
        pick.performClick()
        rule.onNodeWithText("new.test · проверок 1").performClick()
        pick.assertTextContains("new.test")
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun anOpenReportStopsCreditingTheRunningExitImmediatelyAfterStop() {
        val replay = BoostVersionReplay()
        try {
            rule.setContent { LerNetTheme { replay.Dialog() } }
            rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
            rule.onNodeWithText("93 мс", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            val previous = "Берлин · прежняя версия 1"
            rule.onNodeWithText(previous, useUnmergedTree = true).assertDoesNotExist()
            rule.runOnIdle { replay.stopBeforeFinalEvent() }
            rule.onNodeWithText("Нет подключения").performScrollTo().assertIsDisplayed()
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText(previous, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText(previous, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            rule.onNodeWithTag("boost_volume_list").performScrollToNode(hasText(previous))
            rule.onNodeWithText(previous).assertTextContains("С ответом · 3   Без ответа · 0")
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun boostReportDistinguishesAnOldSessionFromQuietObservationWithoutReopening() {
        val members = listOf("de" to "Германия", "nl" to "Нидерланды")
        val saved = FolderConnection(boost = FolderBoost(enabled = true))
        var source by mutableStateOf(BoostSession(null, VpnStatus.ONLINE))
        val dispatcher = StandardTestDispatcher()
        val runtime = BoostRuntime(CoroutineScope(dispatcher), now = { 10_000 }, dispatcher = dispatcher)
        rule.setContent {
            LerNetTheme {
                FolderConnectionDialog(
                    FolderSource("База", members = members, initial = saved, autoSwap = true),
                    session = FolderSession(folderId = "base", boostRuntime = runtime, boostSession = source),
                    initialPage = FolderPage.BOOST,
                    close = {},
                ) { _, _ -> error("Read only") }
            }
        }
        rule.onNodeWithText("Папка не выбрана источником").assertIsDisplayed()
        rule.onNodeWithText("Указать страны выходов").assertIsDisplayed()
        rule.runOnIdle { source = source.copy(selectedFolderId = "base") }
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        capture("android-boost-reconnect")
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        rule.onNodeWithText("Проверок пока нет").assertIsDisplayed()
        val plan = BoostPlan(
            "base", emptyList(), members.map { (id, _) -> BoostCandidate(id, id, null, id, null) },
            "block", true, BoostAutoPlan("proxy", emptyList())
        )
        val network = BoostNetwork.identify("fixture", "Мобильная сеть")
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("No active checks") }, select = { _, _ -> error("No switches") },
                traffic = { BoostTrafficSample(List(120) { BoostTraffic("id-$it", "video.example", "proxy", 10_000, null, 24, 72) }) }
            )
        )
        dispatcher.scheduler.runCurrent()
        rule.onNodeWithText("Boost запущен · Мобильная сеть").assertIsDisplayed()
        rule.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
        rule.onNodeWithText("Проверок пока нет").assertIsDisplayed()
        rule.onNodeWithText("video.example").assertDoesNotExist()
        rule.onNodeWithTag("boost_last_period", useUnmergedTree = true).assertTextEquals("1 ч · 120 из 120 с ответом")
        capture("android-boost-observing")
        rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
        rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 120")
        rule.onNodeWithText("video.example").assertDoesNotExist()
        capture("android-boost-traffic")
        rule.onNodeWithTag("boost-volume-bars").performTouchInput { swipeLeft() }
        rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 0")
        rule.onNodeWithText("Весь период").performScrollTo().performClick()
        rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 120")
        rule.onNodeWithText("Назад").performClick()
        runtime.detach()
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        rule.onNodeWithText("С ответом · 120   Без ответа · 0").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun boostSavesWithNoSitesAndShowsAutomaticallyDetectedDomains() {
        val members = listOf("primary" to "Франкфурт", "reserve" to "Амстердам")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext))
        var saved by mutableStateOf(FolderConnection())
        var visible by mutableStateOf(true)
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (visible) {
                        FolderConnectionDialog(
                            FolderSource("Работа", members = members, initial = saved, autoSwap = false),
                            session = FolderSession(folderId = "work", boostRuntime = runtime),
                            initialPage = FolderPage.BOOST,
                            close = { visible = false },
                        ) { _, draft ->
                            saved = draft
                            visible = false
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-toggle").performClick()
        rule.onNodeWithText("Смена выходного IP").assertIsDisplayed()
        rule.onNodeWithText("Включить Boost").performClick()
        rule.onNodeWithText("Домены определяются автоматически").assertIsDisplayed()
        rule.onNodeWithText("Сначала нажмите «Сохранить».").assertIsDisplayed()
        capture("android-boost-auto-320")
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithText("Вернитесь в настройки Boost и нажмите «Сохранить».").assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("folder-boost-save").performClick()
        rule.runOnIdle {
            check(saved.boost.enabled && saved.boost.discoversDomains && saved.boost.services.isEmpty())
            val domain = "video.example"
            runtime.journal.record(
                BoostObservation(
                    "work", "auto-video", "https://$domain/", "reserve",
                    BoostNetwork.identify("wifi", "Тестовая Wi-Fi"), System.currentTimeMillis(), BoostOutcome.REPLY,
                    delayMs = 42, automaticDomain = domain
                )
            )
            visible = true
        }
        rule.onNodeWithTag("folder-boost-statistics").performClick()
        rule.onNodeWithText("video.example").assertIsDisplayed()
        rule.onNodeWithText("42 мс").assertIsDisplayed()
    }

    private fun openCableTraffic(members: List<Pair<String, String>>, policy: FolderConnection, runtime: BoostRuntime) {
        rule.setContent {
            LerNetTheme {
                FolderConnectionDialog(
                    FolderSource("Работа", members = members, initial = policy, autoSwap = true),
                    session = FolderSession(folderId = "test", boostRuntime = runtime),
                    initialPage = FolderPage.BOOST,
                    close = {},
                ) { _, _ -> error("Read only") }
            }
        }
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithTag("boost_report_network").performScrollTo().performClick()
        rule.onNodeWithTag("choice:").assertIsSelected()
        rule.onNodeWithText("Кабель").performClick()
        rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
    }

    private fun checkExpiredSelection() {
        val active = rule.onNodeWithTag("boost-volume-network")
        val total = rule.onNodeWithTag("boost-volume-replied")
        rule.onNodeWithText("Весь период").performScrollTo().performClick()
        total.assertTextEquals("С ответом · 0")
        rule.onNodeWithText("За сутки в этой сети нет наблюдений", substring = true).assertExists()
        active.performScrollTo().performClick()
        rule.onNodeWithText("Все сети").performClick()
        total.assertTextEquals("С ответом · 7")
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("boost_report_network").performScrollTo().assertTextContains("Кабель")
        rule.onNodeWithText("За сутки в этой сети нет проверок", substring = true).performScrollTo()
        capture("android-boost-network-expired")
        rule.onNodeWithTag("boost_report_network").performClick()
        rule.onNodeWithText("Мобильная сеть").performClick()
        rule.onNodeWithText("За сутки в этой сети нет проверок", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("boost-recent").performScrollTo().assertTextContains("Последние проверки · 1")
    }
}
