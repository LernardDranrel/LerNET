package app.lernet.ui.audit

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveFeed
import app.lernet.engine.live.LiveRecorder
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.sessionMeterSlot
import app.lernet.ui.diag.AppFace
import app.lernet.ui.diag.DiagIntent
import app.lernet.ui.diag.DiagNavigation
import app.lernet.ui.diag.DiagScreen
import app.lernet.ui.diag.DiagUiState
import app.lernet.ui.diag.JournalOwner
import app.lernet.ui.diag.JournalOwners
import app.lernet.ui.diag.JournalSource
import app.lernet.ui.nav.Dest
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JournalTrafficUiTest : JournalUiFixture() {
    @Test fun technicalJournalReadsOnDemandAndRetainsSearchAcrossRefresh() {
        var reads = 0
        val intents = mutableListOf<DiagIntent>()
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(),
                { intents += it },
                DiagNavigation({ error("Back must first return to requests") }),
                JournalSource(
                    emptyFlow(),
                    readSessionJournal = { listOf("Открыт сеанс", "DNS · замер ${++reads}") },
                ),
            )
        }
        rule.runOnIdle { check(reads == 0) }
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Технический журнал").performClick()
        rule.onNodeWithTag("technical_search").performTextInput("dns")
        rule.onNodeWithText("DNS · замер 1").assertExists()
        rule.onNodeWithText("Открыт сеанс").assertDoesNotExist()
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Обновить журнал").performClick()
        rule.onNodeWithText("DNS · замер 2").assertExists()
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Сохранить весь журнал").assertIsDisplayed()
        rule.onNodeWithText("Скопировать найденное · 1").performClick()
        rule.runOnIdle { check((intents.single() as DiagIntent.CopyTechnical).entries == listOf("DNS · замер 2")) }
        rule.onNodeWithTag("technical_search").performTextReplacement("not present")
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Скопировать найденное · 0").assertIsNotEnabled()
        rule.onNodeWithText("Обновить журнал").performClick()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText(rule.activity.getString(R.string.diag_need_vpn)).assertIsDisplayed()
        rule.onNodeWithTag("technical_search").assertDoesNotExist()
        rule.onNodeWithTag("journal_search").assertDoesNotExist()
    }

    @Test fun journalCopyFreezesTheFilteredRowsAndTheFullReportIsASeparateChoice() {
        val intents = mutableListOf<DiagIntent>()
        val source = mutableStateOf(rows)
        show(Dest.Diag, scale = 125) {
            DiagScreen(
                DiagUiState(rows = source.value, recording = true),
                { intents += it },
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        fun prompt() {
            rule.onNodeWithTag("journal_more").performClick()
            rule.onNodeWithText("Скопировать…").performClick()
        }
        rule.onNodeWithTag("journal_search").performTextReplacement("youtube")
        prompt()
        rule.onNodeWithTag("journal_copy_cancel").performClick()
        rule.runOnIdle { check(intents.isEmpty()) }
        prompt()
        rule.onNodeWithTag("journal_copy_selection").assertTextContains("Запросы по фильтру · 1")
        shot("android-journal-copy-choice", dialog = true)
        rule.runOnIdle { source.value = listOf(rows[3], rows[2]) }
        rule.onNodeWithTag("journal_copy_selection").performTouchInput { click(center) }
        rule.runOnIdle {
            val command = intents.single() as DiagIntent.CopyRequests
            check(!command.full && command.rows == listOf(rows[1]))
        }
        prompt()
        rule.onNodeWithTag("journal_copy_selection").assertIsNotEnabled()
        rule.onNodeWithTag("journal_copy_full").performScrollTo().performClick()
        rule.runOnIdle {
            val command = intents.last() as DiagIntent.CopyRequests
            check(command.full && command.rows == source.value)
        }
    }

    @Test fun anEmptyJournalKeepsOnlyActiveFiltersUntilTheUserResetsThem() {
        val source = mutableStateOf(emptyList<LiveConn>())
        show(Dest.Diag) { DiagScreen(DiagUiState(rows = source.value), {}, DiagNavigation({}), JournalSource(emptyFlow())) }
        val search = rule.onNodeWithTag("journal_search")
        val filter = rule.onNodeWithTag("journal_filter_direct")
        val reset = rule.onNodeWithTag("journal_restore_all")
        search.assertDoesNotExist()
        filter.assertDoesNotExist()
        reset.assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.diag_need_vpn)).assertIsDisplayed()
        shot("android-diag-empty")
        rule.runOnIdle { source.value = rows }
        filter.assertIsDisplayed().performTouchInput { click(center) }
        search.performTextInput("unseen.example")
        reset.assertIsDisplayed()
        rule.runOnIdle { source.value = emptyList() }
        search.assertIsDisplayed()
        filter.assertIsDisplayed()
        shot("android-diag-empty-filtered")
        reset.performTouchInput { click(center) }
        search.assertDoesNotExist()
        filter.assertDoesNotExist()
        rule.runOnIdle { source.value = rows }
        rule.onNodeWithText("youtube.com · правило «YouTube»", substring = true).assertIsDisplayed()
        filter.assertIsDisplayed()
    }

    @Test fun filteredClearProtectsHiddenRequestsAndTrafficArrivingDuringConfirmation() {
        val feed = LiveFeed()
        feed.setRecording(true)
        feed.apply(true, rows)
        show(Dest.Diag, scale = 125) {
            DiagScreen(
                DiagUiState(
                    rows = feed.journal.collectAsState().value,
                    recorded = feed.recorded.collectAsState().value, recording = true
                ),
                { intent ->
                    check(intent is DiagIntent.ClearRequests)
                    feed.clearJournal(intent.requests, intent.recording)
                },
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        fun prompt() {
            rule.onNodeWithTag("journal_more").performClick()
            rule.onNodeWithText("Очистить запросы").performClick()
        }
        rule.onNodeWithTag("journal_search").performTextReplacement("youtube")
        prompt()
        val count = rule.onNodeWithTag("journal_clear_count")
        count.assertTextContains("· 1", substring = true)
        val hidden = rule.onNodeWithTag("journal_clear_hidden")
        hidden.assertIsOff().performClick()
        count.assertTextContains("· 2", substring = true)
        hidden.performClick()
        rule.onNodeWithTag("journal_clear_recording").performScrollTo().performClick()
        rule.runOnIdle {
            feed.apply(
                false,
                listOf(
                    rows[1].copy(
                        id = "later", destHost = "later.youtube.test",
                        domain = "later.youtube.test"
                    ),
                    rows[2].copy(status = LiveConnStatus.CLOSED)
                )
            )
        }
        count.performScrollTo().assertTextContains("· 1", substring = true)
        shot("android-journal-clear-filtered", dialog = true)
        rule.onNodeWithTag("journal_clear_yes").performTouchInput { click(center) }
        rule.runOnIdle {
            check(feed.journal.value.map { it.id.substringAfter(':') }.toSet() == setOf("1", "3", "4", "later"))
            check(feed.recordedCount.value == 2 && feed.recording.value)
        }
        rule.onNodeWithTag("journal_search").performTextReplacement("missing.fixture")
        prompt()
        count.assertTextContains("· 0", substring = true)
        rule.onNodeWithTag("journal_clear_yes").assertIsNotEnabled()
        hidden.performClick()
        rule.onNodeWithTag("journal_clear_yes").assertIsEnabled().performClick()
        rule.runOnIdle {
            check(feed.journal.value.single().status == LiveConnStatus.OPEN)
            check(feed.recordedCount.value == 2)
        }
    }

    @Test fun openAMomentFromTheMeterAndClearOnlyTheHistoryTheUserSelected() {
        val deck = JournalTape()
        val active = mutableStateOf(false)
        val now = rows[1].createdAt
        val trail = SessionTrail { now }
        trail.record(VpnStatus.ONLINE, "a", exitName = SessionTrail.ExitName.of("Работа"))
        val intents = mutableListOf<DiagIntent>()
        val timed = listOf(rows[1], rows[3].copy(createdAt = now + 30_001L))
        val recorded = LiveRecorder().apply {
            setRecording(true)
            apply(false, List(24) { rows[1] })
        }.window()
        show(Dest.Diag) {
            if (!active.value) {
                sessionMeterSlot(trail, {}, {
                    deck.focus(it)
                    active.value = true
                })?.invoke()
            } else {
                DiagScreen(
                    DiagUiState(rows = timed, recorded = recorded),
                    { intents += it },
                    DiagNavigation({}),
                    JournalSource(emptyFlow()),
                    deck = deck,
                )
            }
        }
        rule.onNodeWithTag("session_meter").performClick()
        rule.onNodeWithTag("session_journal").performClick()
        rule.onNodeWithTag("journal_moment").assertIsDisplayed()
        rule.onNodeWithText("youtube.com", substring = true).assertIsDisplayed()
        rule.onNodeWithText("ya.ru", substring = true).assertDoesNotExist()
        shot("android-journal-moment")
        rule.onNodeWithTag("journal_moment_reset").performClick()
        rule.onNodeWithText("ya.ru", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Очистить запросы").performClick()
        rule.onNodeWithTag("journal_clear_cancel").performClick()
        rule.runOnIdle { check(intents.isEmpty()) }
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Очистить запросы").performClick()
        rule.onNodeWithTag("journal_clear_recording").performClick()
        shot("android-journal-clear", dialog = true)
        rule.onNodeWithTag("journal_clear_yes").performClick()
        rule.runOnIdle {
            val request = intents.single() as DiagIntent.ClearRequests
            check(request.recording == recorded && request.requests == timed.toSet())
        }
    }

    @Test fun adjacentPeriodsFollowAFingerAndKeepTheSelectedRecordAfterEviction() {
        val timed = (0..27).map { i ->
            rows[1].copy(
                id = "trace-$i", createdAt = 1_755_153_600_000L - i * 22_000L,
                downlink = if (i < 2) 0 else 28_000,
                status = if (i < 2) LiveConnStatus.UNFINISHED else LiveConnStatus.CLOSED,
            )
        }
        val source = mutableStateOf(timed)
        show(Dest.Diag, 115) {
            DiagScreen(
                DiagUiState(rows = source.value),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        rule.onNodeWithTag("traffic_summary").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_compare").performClick()
        rule.onNodeWithTag("period_minutes_1").performClick()
        rule.runOnIdle { source.value = emptyList() }
        rule.onNodeWithTag("period_newer").assertIsNotEnabled()
        shot("android-summary-periods", dialog = true)
        rule.onNodeWithTag("period_chart").performTouchInput {
            down(center)
            moveTo(Offset(width * .875f, center.y))
            up()
        }
        rule.onNodeWithTag("period_newer").assertIsEnabled().performClick()
        rule.onNodeWithTag("period_newer").assertIsNotEnabled()
        rule.onNodeWithTag("period_list").performScrollToIndex(5)
        rule.onNodeWithTag("period_group_0").performScrollTo().performClick()
        shot("android-summary-period-details", dialog = true)
        rule.onNodeWithTag("period_back").performClick()
        rule.onNodeWithTag("period_list").performScrollToIndex(5)
        rule.onNodeWithTag("period_group_0").performScrollTo().performClick()
        rule.onNodeWithTag("period_entry_0_0").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
    }

    @Test fun summaryKeepsItsOwnRowsEvenWhenTheJournalDropsThem() {
        val source = mutableStateOf(rows)
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(rows = source.value),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        rule.onNodeWithTag("traffic_summary").performScrollTo().performClick()
        rule.runOnIdle { source.value = emptyList() }
        rule.onNodeWithTag("breakdown_DESTINATION").performClick()
        shot("android-summary-addresses", dialog = true)
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().performClick()
        shot("android-summary-drill", dialog = true)
        rule.onNodeWithTag("breakdown_back").performClick()
        rule.onNodeWithTag("breakdown_ROUTE").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_entry_0").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
    }

    @Test fun ownerResolutionDoesNotBlockCompositionOrResolveEveryPacketIndependently() {
        val threads = ConcurrentLinkedQueue<Thread>()
        val owners = JournalOwners { key ->
            threads.add(Thread.currentThread())
            AppFace.Uid(requireNotNull(key.uid))
        }
        val request = rows.first()
        val sources = (1..2000).map { JournalOwner.of(request.copy(pid = it.toLong())) }.toSet()
        check(sources.size == 1)
        val current = Thread.currentThread()
        runBlocking {
            repeat(2) { check(owners.resolve(sources).size == 1) }
        }
        check(threads.single() !== current)
    }

    @Test fun sharedOwnersAndUnknownRowsDoNotMasqueradeAsAConfirmedAppOrTheSystem() {
        val manager = Shadows.shadowOf(rule.activity.packageManager)
        for ((name, title) in listOf("org.reader.news" to "Новости", "org.reader.book" to "Книги")) {
            manager.installPackage(
                PackageInfo().apply {
                    packageName = name
                    applicationInfo = ApplicationInfo().apply {
                        packageName = name
                        uid = 10_251
                        nonLocalizedLabel = title
                    }
                }
            )
        }
        manager.setPackagesForUid(10_251, "org.reader.news", "org.reader.book")
        val shared = rows[0].copy(app = "?", uid = 10_251)
        val unknown = rows[1].copy(app = "?", uid = null)
        show(Dest.Diag, 150) {
            DiagScreen(
                DiagUiState(rows = listOf(shared, unknown)),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        val label = "Общий uid 10251"
        rule.waitUntil(5000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Приложение не определено").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Системное приложение").assertDoesNotExist()
        shot("android-journal-shared-150")
        val badges = rule.onAllNodes(hasAnyAncestor(hasTestTag("journal_list")) and hasText("VPN"), useUnmergedTree = true)
            .fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
        Assert.assertEquals(2, badges.size)
        listOf(label, "Приложение не определено").forEachIndexed { index, text ->
            val owner = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val route = badges[index].boundsInRoot
            Assert.assertTrue(
                "Owner $owner and route $route must not overlap",
                route.top >= owner.bottom || route.left >= owner.right
            )
        }
        rule.onNodeWithTag("journal_search").performScrollTo().performTextInput("книги")
        rule.onNodeWithText("Приложение не определено").assertDoesNotExist()
        rule.onNodeWithText(label).performScrollTo().performClick()
        rule.onNodeWithText("org.reader.news").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("org.reader.book").performScrollTo().assertIsDisplayed()
        shot("android-journal-shared-detail-150", dialog = true)
    }
}
