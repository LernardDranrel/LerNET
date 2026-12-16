package app.lernet.ui.audit

import android.app.Activity
import android.app.Application
import android.content.Intent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.lernet.LibraryIssue
import app.lernet.LibraryRead
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.update.ClientRelease
import app.lernet.config.update.ReleaseUpdates
import app.lernet.config.update.UpdateMonitor
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.HomeConsoleHeading
import app.lernet.ui.controls.HomeTracePanel
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.SessionHistoryDialog
import app.lernet.ui.controls.TraceSurface
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.pathReadings
import app.lernet.ui.controls.sessionMeterSlot
import app.lernet.ui.home.ConfigDrawer
import app.lernet.ui.home.DrawerCatalog
import app.lernet.ui.home.LibraryOpening
import app.lernet.ui.home.LibraryRecovery
import app.lernet.ui.home.RecoveryProgress
import app.lernet.ui.home.idleDrawerActions
import app.lernet.ui.nav.Dest
import app.lernet.ui.nav.PendingCrashDialog
import app.lernet.ui.settings.AndroidUpdatePrompt
import app.lernet.ui.settings.UpdatesRows
import app.lernet.ui.theme.LerNetTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiV3ScreensTest : ScreenFixture() {
    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun openingIsDistinctFromFirstImportAndRetryDoesNotMountAnEmptyLibrary() {
        val issue = mutableStateOf<LibraryIssue?>(null)
        var retries = 0
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    LibraryOpening(issue.value, {
                        retries++
                        issue.value = null
                    })
                }
            }
        }
        rule.onNodeWithTag("first_review").assertDoesNotExist()
        rule.onNodeWithTag("library_retry").assertDoesNotExist()
        shot("android-library-opening-150")
        rule.runOnIdle { issue.value = LibraryIssue.CONFIGS }
        rule.onNodeWithText("Не удалось прочитать библиотеку").assertExists()
        shot("android-library-unavailable-150")
        rule.onNodeWithTag("library_retry").performTouchInput { click(center) }
        rule.onNodeWithText("Открываем библиотеку…").assertExists()
        rule.runOnIdle { check(retries == 1) }
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-mdpi")
    fun openingWindowFloatsAboveTheLastMountedContentAtLargeSize() {
        val issue = mutableStateOf<LibraryIssue?>(LibraryIssue.PREFERENCES)
        val edits = mutableStateOf("Первая правка")
        var count = 0
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    val original = remember { ++count }
                    Text("$original · ${edits.value}")
                    issue.value?.let {
                        LibraryOpening(
                            it,
                            { issue.value = LibraryIssue.RETRYING }, overlay = true
                        )
                    }
                }
            }
        }
        rule.onNodeWithText("Не удалось прочитать настройки").assertExists()
        shot("android-library-retry-land-150", dialog = true)
        rule.onNodeWithTag("library_retry").performTouchInput { click(center) }
        rule.onNodeWithTag("library_retry").assertDoesNotExist()
        rule.runOnIdle { issue.value = null }
        rule.onNodeWithText("1 · Первая правка").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-mdpi")
    fun openingACorruptFileAsksBeforeStartingTheDocumentPicker() {
        val activity = rule.activity
        val scope = CoroutineScope(SupervisorJob())
        val issue = LibraryIssue.DAMAGED
        val data = LibraryRead<LibrarySnapshot>(pending = false, failure = issue)
        val action = LibraryRecovery(scope, Mutex(), { data }) { error("no file") }
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, false) {
                    LibraryOpening(issue, {}, recovery = action)
                }
            }
        }
        val shadow = Shadows.shadowOf(activity)
        rule.onNodeWithTag("library_copy").performScrollTo().performClick()
        shot("android-library-copy-warning-125", dialog = true)
        rule.onNodeWithTag("library_copy_cancel").performClick()
        check(shadow.nextStartedActivityForResult == null)
        shot("android-library-corrupt-125")
        rule.onNodeWithTag("library_copy").performScrollTo().performClick()
        rule.onNodeWithTag("library_copy_confirm").performClick()
        val request = checkNotNull(shadow.nextStartedActivityForResult)
        check(request.intent.action == Intent.ACTION_CREATE_DOCUMENT)
        check(request.intent.type == "application/zip")
        rule.runOnIdle { shadow.receiveResult(request.intent, Activity.RESULT_CANCELED, Intent()) }
        rule.onNodeWithTag("library_copy").assertExists()
        check(action.progress.value == RecoveryProgress.IDLE)
        scope.coroutineContext[Job]?.cancel()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aPreviousCrashAndAConnectionDecisionComeBeforeTheAutomaticRelease() {
        val release = ClientRelease("2.0.0", ReleaseUpdates.RELEASES + "/tag/v2.0.0", "Пример", emptyList())
        val monitor = UpdateMonitor("1.0.0", { true }, {}, { 0L }, {}, { release }, { 90_000_000L })
        runBlocking { monitor.check() }
        val step = mutableStateOf(1)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    AndroidUpdatePrompt(monitor, available = step.value != 3)
                    PendingCrashDialog(step.value == 1, {}, { step.value = 2 }, {})
                    if (step.value == 2) {
                        ModeChangeDialog(true, { step.value = 3 }, { error("No user confirmation") })
                    }
                }
            }
        }
        check(monitor.state.value.announce)
        rule.onNodeWithTag("crash_dismiss").assertIsDisplayed()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.onNodeWithTag("crash_dismiss").performClick()
        rule.onNodeWithTag("mode_change_dialog").assertIsDisplayed()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.runOnIdle { step.value = 3 }
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.runOnIdle { step.value = 4 }
        rule.onNodeWithTag("update_later").assertIsDisplayed().performClick()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w480dp-h300dp-mdpi")
    fun updatePromptAtLargeSizeCanDismissOrRetryWithAnExplicitBrowserChoice() {
        val page = ReleaseUpdates.RELEASES + "/tag/v2.0.0"
        val release = ClientRelease("2.0.0", page, "Две проверки", emptyList())
        val monitor = UpdateMonitor("1.0.0", { true }, {}, { 0L }, {}, { release }, { 90_000_000L })
        runBlocking { monitor.check() }
        val opened = mutableListOf<String>()
        val opener = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
                if (opened.size == 1) error("No browser")
            }
        }
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, false) {
                    CompositionLocalProvider(LocalUriHandler provides opener) {
                        AndroidUpdatePrompt(monitor)
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            UpdatesRows(monitor)
                        }
                    }
                }
            }
        }
        check(monitor.state.value.announce) { "Expected the controlled release to be announced" }
        shot("android-update-ask-150", dialog = true)
        rule.onNodeWithTag("update_later").assertIsDisplayed()
        rule.onNodeWithTag("update_release").assertIsDisplayed().performClick()
        rule.onNodeWithText("Не удалось открыть браузер").performScrollTo().assertIsDisplayed()
        shot("android-update-browser-unavailable", dialog = true)
        rule.onNodeWithTag("update_release").performClick()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.onNodeWithTag("settings_release_notes").performScrollTo().performClick()
        rule.onNodeWithText("Две проверки").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("settings_release_open").performScrollTo().performClick()
        rule.runOnIdle { check(opened == listOf(page, page, page)) }
    }

    @Test
    @Config(qualifiers = "w480dp-h320dp-mdpi")
    fun aShortConsoleKeepsTheAssemblyControlAndTheTraceJumpReachable() {
        var site = 0
        var opened = 0
        val page = ScrollState(0)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, false) {
                    val anchor = remember { BringIntoViewRequester() }
                    Column(Modifier.fillMaxSize().verticalScroll(page)) {
                        HomeConsoleHeading("Пульт", anchor) { site++ }
                        Spacer(Modifier.height(680.dp))
                        HomeTracePanel({ opened++ }, anchor) {
                            Spacer(Modifier.height(720.dp))
                        }
                    }
                }
            }
        }
        fun tap(name: String) = rule.onNodeWithTag(name).assertIsDisplayed().performTouchInput { click(center) }
        tap("site_check_open")
        tap("home_console_menu")
        tap("cassette_cutaway")
        rule.onNodeWithTag("cassette_mesh").assertIsDisplayed()
        shot("android-cutaway-lower", dialog = true)
        tap("cassette_explode_true")
        rule.waitForIdle()
        shot("android-cutaway-split-lower", dialog = true)
        rule.onNodeWithText("Закрыть").performClick()
        tap("home_console_menu")
        tap("home_trace_jump")
        rule.waitForIdle()
        tap("home_trace_details")
        rule.runOnIdle { check(site == 1 && opened == 1) }
    }

    @Test fun traceImportKeepsBadTextForCorrectionAndReturnsToTheJournal() {
        var journal = false
        show(Dest.Trace) {
            TraceSurface({}, { journal = true }) {}
        }
        rule.onNodeWithTag("trace_origin_server").performClick()
        rule.onNodeWithTag("trace_guide").performClick()
        shot("android-trace-inbox")
        rule.onNodeWithTag("trace_exit_journal").performClick()
        rule.runOnIdle { check(journal) }
        rule.onNodeWithTag("trace_import").performClick()
        rule.onNodeWithTag("trace_import_text").performTextReplacement("example.org")
        rule.onNodeWithTag("trace_import_confirm").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("trace_import_problem").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Переходы не найдены", substring = true).assertExists()
        rule.onNodeWithText("example.org").assertExists()
        shot("android-trace-invalid", dialog = true)
        rule.onNodeWithTag("trace_import_text").performTextReplacement("1  192.0.2.1  2 ms\n2  * * *\n3  192.0.2.42  18 ms")
        rule.onNodeWithTag("trace_import_confirm").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("trace_hops_summary").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Без ответа · 1", substring = true).assertExists()
        shot("android-trace-open")
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun aTapOnTheVisibleHistoryMarkerReadsTheLastEventAtThatTime() {
        var clock = 1_755_153_600_000L
        var near: Long? = null
        val trail = SessionTrail { clock }
        trail.record(VpnStatus.ONLINE, "first", exitName = SessionTrail.ExitName.of("Берлин"))
        clock += 7_500
        trail.record(VpnStatus.CHECKING, "first", exitName = SessionTrail.ExitName.of("Берлин"))
        trail.record(VpnStatus.WAITING_NETWORK, null)
        clock += 2_500
        trail.record(VpnStatus.RECONNECTING, "first")
        show(Dest.Home) {
            SessionHistoryDialog(trail, null, openNear = { near = it }) {}
        }
        fun tap(fraction: Float, status: VpnStatus) {
            rule.onNodeWithTag("session_chart").performTouchInput {
                val edge = 2.dp.toPx()
                click(Offset(edge + fraction * (width - 2 * edge), center.y))
            }
            rule.onNodeWithTag("session_status").assertTextEquals(status.text)
        }
        tap(.5f, VpnStatus.ONLINE)
        tap(.75f, VpnStatus.WAITING_NETWORK)
        rule.onNodeWithTag("session_previous").performScrollTo().performClick()
        rule.onNodeWithTag("session_status").assertTextEquals(VpnStatus.CHECKING.text)
        tap(1f, VpnStatus.RECONNECTING)
        rule.runOnIdle {
            clock += 1_000
            trail.record(VpnStatus.OFF, null)
            clock += 1_000
            trail.record(VpnStatus.ONLINE, "first", exitName = SessionTrail.ExitName.of("Рига"))
        }
        rule.onNodeWithTag("session_refresh").performClick()
        rule.onNodeWithTag("session_exit").assertTextEquals("Выход · Рига")
        shot("android-history-reused-new", dialog = true)
        tap(.3f, VpnStatus.ONLINE)
        rule.onNodeWithTag("session_exit").assertTextEquals("Выход · Берлин")
        shot("android-history-reused-old", dialog = true)
        rule.onNodeWithTag("session_journal").performScrollTo().performClick()
        rule.runOnIdle { check(near == 1_755_153_600_000L) }
    }

    @Test fun historyKeepsOneMomentUnderTheFingerUntilRefresh() {
        var clock = System.currentTimeMillis() - 90_000
        val trail = SessionTrail { clock }
        val firstName = SessionTrail.ExitName.of("Нидерланды")
        val secondName = SessionTrail.ExitName.of("Германия")
        repeat(90) { i ->
            val status = when (i) {
                in 15..27 -> VpnStatus.WAITING_NETWORK
                in 28..32 -> VpnStatus.CHECKING
                in 60..66 -> VpnStatus.RETRYING
                in 67..72 -> VpnStatus.RECONNECTING
                else -> VpnStatus.ONLINE
            }
            trail.record(
                status, if (i < 73) "a" else "b", if (i < 73) 1L else 2L,
                i * 12_000L + i % 4 * 3_900L, i * i * 4096L, if (i < 73) firstName else secondName
            )
            clock += 1_000
        }
        show(Dest.Home) {
            sessionMeterSlot(trail, {})?.invoke()
        }
        rule.onNodeWithTag("session_meter").performClick()
        rule.onNodeWithText(VpnStatus.ONLINE.text).assertIsDisplayed()
        shot("android-history-live", dialog = true)
        rule.runOnIdle { trail.record(VpnStatus.OFF, null) }
        rule.onNodeWithTag("session_previous").performClick()
        rule.onNodeWithText("Смена выхода · Нидерланды → Германия").assertIsDisplayed()
        shot("android-history-switch", dialog = true)
        rule.onNodeWithTag("session_chart").performTouchInput {
            down(center)
            moveTo(Offset(width * .24f, center.y))
            advanceEventTime(70)
            up()
        }
        rule.onNodeWithText(VpnStatus.WAITING_NETWORK.text).assertIsDisplayed()
        rule.onNodeWithText("Состояние длилось · 13 с").assertIsDisplayed()
        shot("android-history-wait", dialog = true)
        rule.onNodeWithTag("session_clear").performScrollTo().performClick()
        fun control(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val cancel = control("session_clear_cancel")
        val expired = control("session_clear_yes")
        val before = trail.snapshot()
        rule.runOnIdle {
            check(cancel())
            check(expired())
            check(trail.snapshot() == before)
        }
        rule.onNodeWithText(VpnStatus.WAITING_NETWORK.text).assertIsDisplayed()
        rule.onNodeWithTag("session_refresh").performClick()
        rule.onNodeWithText(VpnStatus.OFF.text).assertIsDisplayed()
        rule.onNodeWithTag("session_clear").performScrollTo().performClick()
        val accept = control("session_clear_yes")
        rule.runOnIdle {
            check(expired())
            check(trail.snapshot() == before)
            check(accept())
            check(accept())
        }
        rule.runOnIdle { check(trail.snapshot().isEmpty()) }
    }

    @Test fun reachableServerDoesNotMarkTunnelHealthy() {
        val readings = pathReadings(false, 24L, TunnelReachability.NO_REPLY)
        check(readings.single { it.label == "Сервер VPN" }.value == "Ответ за 24 мс")
        check(readings.single { it.label == "Трафик через VPN" }.value == "Нет ответа")
    }

    @Test fun drawer() {
        // The drawer has an endless animation; time is advanced by hand (as in HomeStatesScreenshotTest).
        rule.mainClock.autoAdvance = false
        val actions = idleDrawerActions
        rule.setContent {
            LerNetTheme {
                Box(Modifier.fillMaxSize().instrumentDesk()) {
                    ModalDrawerSheet {
                        ConfigDrawer(
                            DrawerCatalog(
                                profiles,
                                groups = groups,
                                activeProfileId = "nl",
                                probes = emptyMap(),
                            ),
                            actions,
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        shot("android-drawer")
    }
}
