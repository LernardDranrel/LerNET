package app.lernet.ui.expert

import android.app.Application
import android.app.Dialog
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostRuntime
import app.lernet.review.BoostVersionReplay
import app.lernet.review.BoostWatchReplay
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoostHistoryDialogTest : DeviceDialogFixture() {
    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aLongReportFindsTheExactExitAndNeverMixesThePreviousProbeOrAnotherNetwork() {
        val members = (1..120).map { "p$it" to "Выход $it" }
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.test", "https://mail.test/health"))
        val policy = FolderConnection(boost = FolderBoost(true, services = listOf(service)))
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext), now = { 100_000L })
        recordMixedHistory(runtime, service, members)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    FolderConnectionDialog(
                        FolderSource("Работа", members = members, initial = policy, autoSwap = true),
                        session = FolderSession(folderId = "test", boostRuntime = runtime),
                        initialPage = FolderPage.BOOST,
                        close = {},
                    ) { _, _ -> error("Read only") }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithTag("boost_report_service").assertTextContains("Почта")
        rule.onNodeWithTag("boost_report_comparison").assertDoesNotExist()
        rule.onNodeWithTag("boost_report_service").performScrollTo().performClick()
        rule.onNodeWithTag("boost_services_network").assertTextContains("Все сети").performClick()
        rule.onNodeWithText("Кабель").performClick()
        rule.onNodeWithTag("boost_services_failures").assertTextContains("Только со сбоями · 2").performClick()
        rule.onNodeWithText("Выше доля ответов у «Выход 2» · 6 из 6", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("video", substring = true, useUnmergedTree = true).assertCountEquals(0)
        capture("android-boost-services-125")
        rule.onNodeWithTag("boost_services_back").performClick()
        rule.onNodeWithTag("boost_report_network").performScrollTo().assertTextContains("Все сети")
        rule.onNodeWithTag("boost_report_network").performScrollTo().performClick()
        rule.onNodeWithText("Кабель").performClick()
        rule.onNodeWithTag("boost_report_comparison").performScrollTo().assertTextContains("Выход 2", substring = true)
        capture("android-boost-one-network-125")
        rule.onNodeWithTag("boost_report_exits").performScrollTo().performClick()
        rule.onNodeWithTag("boost_report_search").performTextReplacement("Выход 120")
        rule.onNodeWithText("Ответы · 1 из 1", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Выход 12", useUnmergedTree = true).assertDoesNotExist()
        capture("android-boost-last-exit-125")
        rule.onNodeWithTag("boost_report_back").performClick()
        rule.onNodeWithTag("boost_report_service").performScrollTo().performClick()
        val initial = searchOffset()
        rule.onNodeWithTag("choice_search").performTextReplacement("mail.test")
        assertEquals(initial, searchOffset(), 1f)
        rule.onNodeWithText("Прежний · mail.test · проверок 1").performClick()
        rule.onNodeWithText("История прежнего адреса", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Ответы · 0 из 1", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("private-test-only", substring = true, useUnmergedTree = true).assertCountEquals(0)
        capture("android-boost-previous-endpoint-125")
        rule.onNodeWithTag("boost_report_service").performClick()
        rule.onNodeWithTag("choice_search").performTextReplacement("video13.test")
        rule.onNodeWithText("video13.test · проверок 1").performClick()
        rule.onNodeWithText("История прежнего адреса", substring = true).assertDoesNotExist()
        checkFolderScopedClear(runtime)
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun hostNamesArePrivateUntilOpenedAndTheFrozenListNeverSendsAProbe() {
        val replay = BoostWatchReplay()
        val list = rule.onNodeWithTag("boost_recent_list")
        fun awaitSheet() {
            rule.onNodeWithText("Открываем список…").assertIsDisplayed()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.runOnIdle { replay.finishInspection() }
            list.assertExists()
        }
        try {
            replay.observeHosts()
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            val open = rule.onNodeWithTag("boost_recent_open")
            val reveal = tagAction("boost_recent_open")
            open.performScrollTo().performClick()
            awaitSheet()
            list.performScrollToNode(hasText("video.example"))
            rule.onNodeWithText("video.example").assertTextContains("С ответом · 0  Без ответа · 1")
            rule.onNodeWithText("private-", substring = true).assertDoesNotExist()
            capture("android-boost-recent-125")
            list.performScrollToNode(hasTestTag("boost_recent_search"))
            rule.onNodeWithTag("boost_recent_search").performTextReplacement("MUSIC")
            list.performScrollToNode(hasText("music.example"))
            rule.onNodeWithText("video.example").assertDoesNotExist()
            list.performScrollToNode(hasTestTag("boost_recent_search"))
            rule.onNodeWithTag("boost_recent_search").performTextReplacement("")
            rule.onNodeWithTag("boost_recent_unanswered").performScrollTo().performClick()
            rule.onNodeWithText("music.example").assertDoesNotExist()
            list.performScrollToNode(hasText("video.example"))
            capture("android-boost-recent-filtered-125")
            replay.lateReply()
            rule.onNodeWithText("video.example").assertTextContains("С ответом · 0  Без ответа · 1")
            rule.onNodeWithTag("boost_recent_refresh").performClick()
            awaitSheet()
            list.performScrollToNode(hasText("video.example"))
            rule.onNodeWithText("video.example").assertTextContains("С ответом · 1  Без ответа · 0")
            val previousRefresh = tagAction("boost_recent_refresh")
            rule.mainClock.advanceTimeBy(91_000, ignoreFrameDuration = true)
            rule.onNodeWithText("Список скрыт.", substring = true).assertIsDisplayed()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.runOnIdle { previousRefresh() }
            rule.waitForIdle()
            rule.runOnIdle { replay.finishInspection() }
            rule.onNodeWithText("Список скрыт.", substring = true).assertIsDisplayed()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.onNodeWithTag("boost_recent_refresh").performClick()
            awaitSheet()
            rule.onNodeWithTag("boost_recent_done").performClick()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.runOnIdle { reveal() }
            rule.waitForIdle()
            rule.runOnIdle { replay.finishInspection() }
            rule.onNodeWithText("Статистика Boost").assertExists()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            open.performScrollTo().performClick()
            awaitSheet()
            replay.close()
            rule.onNodeWithTag("boost_recent_list").assertDoesNotExist()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun quietHoursOpenOnTheDayAndStillAllowInspectingTheLastHour() {
        val replay = BoostWatchReplay()
        try {
            replay.runQuarterHour()
            replay.waitTwoHours()
            rule.setContent { LerNetTheme { InstrumentAppearance(150, true) { replay.Dialog() } } }
            rule.onNodeWithTag("boost_last_period", useUnmergedTree = true)
                .performScrollTo().assertTextEquals("24 ч · 6 из 6 с ответом")
            rule.onNodeWithText("media.test").assertDoesNotExist()
            capture("android-boost-extended")
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            val replies = rule.onNodeWithTag("boost-volume-replied")
            replies.assertTextEquals("С ответом · 6")
            capture("android-boost-extended-day")
            rule.onNodeWithTag("boost-volume-bars").performSemanticsAction(SemanticsActions.SetProgress) { it(21f) }
            rule.onNodeWithTag("boost_minute_open").performScrollTo().performClick()
            rule.onNodeWithTag("boost_minutes_summary").assertTextEquals("За интервал с ответом · 6   Без ответа · 0")
            val minutes = rule.onNodeWithTag("boost_minutes_list")
            val event = "boost_minute_${replay.trafficMinute}"
            minutes.performScrollToNode(hasTestTag(event))
            rule.onNodeWithTag(event).performTouchInput { click(center) }
            minutes.performScrollToNode(hasText("Берлин"))
            rule.onNodeWithText("Берлин").assertIsDisplayed()
            capture("android-boost-minutes-day-150")
            minutes.performScrollToNode(hasTestTag("boost_minutes_issues"))
            rule.onNodeWithTag("boost_minutes_issues").performClick().assertIsOn()
            rule.onNodeWithText("Берлин").assertDoesNotExist()
            minutes.performScrollToNode(hasText("Перерыв в наблюдении"))
            rule.onNodeWithText("Перерыв в наблюдении").assertIsDisplayed()
            rule.onNodeWithText("Часть замеров пропущена из-за нагрузки").assertExists()
            rule.onNodeWithText("media.test", substring = true).assertDoesNotExist()
            capture("android-boost-minutes-gaps-150")
            rule.onNodeWithTag("boost_minutes_back").performClick()
            replies.assertTextEquals("С ответом · 6")
            rule.onNodeWithTag("boost_volume_list").performScrollToNode(hasText("1 час"))
            rule.onNodeWithText("1 час").performScrollTo().performClick()
            replies.assertTextEquals("С ответом · 0")
            rule.onNodeWithText("24 часа").performScrollTo().performClick()
            replies.assertTextEquals("С ответом · 6")
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aDetectedDomainOpensItsCurrentExitWithoutReorderingTheSettingsOrSavingAnything() {
        val replay = BoostWatchReplay()
        try {
            replay.fillQueue()
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog(settings = true) } } }
            val open = rule.onNodeWithTag("boost_detected_services")
            open.performScrollTo().assertTextContains("автоматически · 128", substring = true).performClick()
            rule.onNodeWithText("Найденные домены").assertIsDisplayed()
            rule.onNodeWithTag("boost_services_back").performClick()
            open.assertIsDisplayed().performClick()
            rule.onNodeWithTag("choice_search").performTextReplacement("site-127.")
            val row = rule.onNodeWithText("site-127.example", substring = true)
            row.performScrollTo().assertTextContains("Сейчас · Берлин", substring = true)
            capture("android-boost-discovered")
            row.performClick()
            val active = rule.onNodeWithTag("boost_report_service")
            active.assertIsDisplayed().assertTextContains("site-127.example")
            active.assertTextContains("Сейчас · Берлин · Ждём проверки")
            capture("android-boost-current")
            rule.onNodeWithText("Назад").performClick()
            open.assertIsDisplayed()
            rule.runOnIdle { replay.finishQueue() }
            open.assertTextContains("автоматически · 37", substring = true)
            open.performClick()
            rule.onNodeWithTag("choice_search").performTextReplacement("site-127.")
            rule.onNodeWithText("Совпадений нет").assertExists()
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun aFullProbeQueueStillShowsAllPassiveCountsAndExplainsExpiredChecks() {
        val replay = BoostWatchReplay()
        try {
            replay.fillQueue()
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithTag("boost_skipped").assertTextContains("автопроверок · 1.", substring = true)
            rule.onNodeWithTag("boost_expired").assertDoesNotExist()
            rule.onNodeWithText("С ответом · 0   Без ответа · 258").assertExists()
            rule.runOnIdle { replay.finishQueue() }
            rule.onNodeWithTag("boost_expired").performScrollTo().assertTextContains("Снято с очереди · 91.", substring = true)
            capture("android-boost-queue")
            rule.onNodeWithTag("boost_report_service").performScrollTo().performClick()
            rule.onNodeWithTag("choice_search").performTextReplacement("site-36.")
            rule.onNodeWithText("site-36.example", substring = true).assertExists()
            rule.onNodeWithText("site-37.example", substring = true).assertDoesNotExist()
        } finally {
            replay.close()
        }
    }

    @Test fun changingARecordInASubscriptionKeepsTheInspectedMinuteAndUpdatesTheLiveVersionLabels() {
        val replay = BoostVersionReplay()
        try {
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            val bars = rule.onNodeWithTag("boost-volume-bars")
            val total = rule.onNodeWithTag("boost-volume-replied")
            val list = rule.onNodeWithTag("boost_volume_list")
            fun row(name: String, count: Int) {
                list.performScrollToNode(hasText(name))
                rule.onNodeWithText(name).assertTextContains("С ответом · $count   Без ответа · 0")
            }
            bars.performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
            rule.runOnIdle { replay.replace() }
            total.assertTextEquals("С ответом · 3")
            row("Берлин", 3)
            rule.onNodeWithText("прежняя версия", substring = true).assertDoesNotExist()
            capture("android-boost-revision-held")
            rule.onNodeWithTag("boost_volume_live").performScrollTo().performClick()
            list.performScrollToNode(hasTestTag("boost-volume-replied"))
            total.assertTextEquals("С ответом · 9")
            row("Берлин", 6)
            row("Берлин · прежняя версия 1", 3)
            rule.onNodeWithText("private-version", substring = true).assertDoesNotExist()
            capture("android-boost-revisions")
            list.performScrollToNode(hasTestTag("boost-volume-bars"))
            bars.performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
            total.assertTextEquals("С ответом · 9")
            row("Берлин", 6)
            row("Берлин · прежняя версия 1", 3)
            list.performScrollToNode(hasTestTag("boost_minute_open"))
            rule.onNodeWithTag("boost_minute_open").performClick()
            rule.onNodeWithTag("boost_minute_${replay.trafficMinute}").performScrollTo().performClick()
            rule.onNodeWithTag("boost_minutes_list").performScrollToNode(hasText("Берлин · прежняя версия 1"))
            rule.onNodeWithText("Берлин").assertTextContains("С ответом · 6   Без ответа · 0")
            rule.onNodeWithText("Берлин · прежняя версия 1").assertTextContains("С ответом · 3   Без ответа · 0")
            capture("android-boost-minutes-revisions")
            rule.onNodeWithTag("boost_minutes_back").performClick()
            rule.onNodeWithTag("boost_volume_back").performClick()
            val layout = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText("Берлин · прежняя версия 1", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
            val name = layout.single()
            assertEquals(1, name.lineCount)
            assertEquals(false, name.isLineEllipsized(0))
            assertEquals(name.layoutInput.text.length, name.getLineEnd(0, visibleEnd = true))
            capture("android-boost-table-revisions")
        } finally {
            replay.close()
        }
    }

    private fun recordMixedHistory(runtime: BoostRuntime, service: BoostService, members: List<Pair<String, String>>) {
        val network = BoostNetwork.identify("alpha", "Кабель")
        val alternate = BoostNetwork.identify("beta", "Мобильная сеть")
        fun add(id: String, ok: Boolean, url: String = service.probeUrl, source: BoostNetwork = network) {
            runtime.journal.record(
                BoostObservation(
                    "test", service.id, url, id, source, 96_000,
                    if (ok) BoostOutcome.REPLY else BoostOutcome.TIMEOUT, if (ok) 27 else null
                )
            )
        }
        members.forEach { (id, _) -> add(id, true) }
        repeat(5) { tick ->
            add("p1", tick > 1)
            add("p2", true)
        }
        add("p2", false, source = alternate)
        add("p2", false, "https://mail.test/private-test-only")
        for (n in 1..16) {
            runtime.journal.record(
                BoostObservation(
                    "test", "auto-$n", "https://video$n.test/",
                    "p1", network, 97_000, BoostOutcome.REPLY, 24, automaticDomain = "video$n.test"
                )
            )
        }
        runtime.journal.record(BoostObservation("keep", service.id, service.probeUrl, "other", network, 90_000, BoostOutcome.TIMEOUT))
    }

    private fun checkFolderScopedClear(runtime: BoostRuntime) {
        rule.onNodeWithTag("boost-clear").performScrollTo().performClick()
        val beforeClearing = runtime.journal.observations.value
        val back = labelAction("Назад")
        val expired = tagAction("boost_clear_confirm")
        rule.runOnIdle {
            check(back())
            check(expired())
        }
        rule.onNodeWithTag("boost-clear").performScrollTo().performClick()
        val fresh = tagAction("boost_clear_confirm")
        rule.runOnIdle {
            check(expired())
            assertEquals(beforeClearing, runtime.journal.observations.value)
            check(fresh())
            check(fresh())
        }
        rule.waitUntil(5000) { runtime.journal.observations.value.size == 1 }
        assertEquals("keep", runtime.journal.observations.value.single().folderId)
        rule.onNodeWithTag("boost_report_service").assertTextContains("Почта")
        rule.onNodeWithTag("boost-clear").assertDoesNotExist()
    }
}
