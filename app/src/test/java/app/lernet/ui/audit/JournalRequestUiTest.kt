package app.lernet.ui.audit

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.pathOrigin
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.site.SiteObservation
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.diag.DiagIntent
import app.lernet.ui.diag.DiagNavigation
import app.lernet.ui.diag.DiagSample
import app.lernet.ui.diag.DiagScreen
import app.lernet.ui.diag.DiagUiState
import app.lernet.ui.diag.JournalPath
import app.lernet.ui.diag.JournalPing
import app.lernet.ui.diag.JournalPingStage
import app.lernet.ui.diag.JournalSource
import app.lernet.ui.nav.Dest
import app.lernet.ui.nav.stripStatus
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JournalRequestUiTest : JournalUiFixture() {
    @Test fun requestDetailsKeepTheirOwnerAndLastReadingEvenAfterEviction() {
        val browser = "org.offline.player"
        Shadows.shadowOf(rule.activity.packageManager).installPackage(
            PackageInfo().apply {
                packageName = browser
                applicationInfo = ApplicationInfo().apply {
                    packageName = browser
                    uid = 10123
                    nonLocalizedLabel = "Проигрыватель"
                }
            }
        )
        val sample = rows[1].copy(app = browser, pid = 8234, status = LiveConnStatus.OPEN)
        val data = mutableStateOf(listOf(sample))
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED,
            reachability = TunnelReachability.VERIFIED,
            channel = ChannelHealth.PIPE_SILENT, pipeSilentCount = 1, pipeTunnelCount = 3
        )
        show(Dest.Diag, 115, { stripStatus(session, "Германия", null) }) {
            DiagScreen(
                DiagUiState(snapshot = session, rows = data.value, vpnUp = true, dnsOk = true),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        rule.waitUntil(5000) { rule.onAllNodesWithText("Проигрыватель").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Без ответа через основной выход · 1 из 3 запросов").assertIsDisplayed()
        shot("android-journal-identified-player")
        rule.onNodeWithText("Проигрыватель").performScrollTo().performClick()
        rule.onNodeWithText("pid 8234").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { data.value = listOf(sample.copy(status = LiveConnStatus.CLOSED, pid = 8234, downlink = 55_555)) }
        rule.waitForIdle()
        rule.runOnIdle { data.value = emptyList() }
        rule.onNodeWithTag("journal_details").assertExistsCompat()
        rule.runOnIdle { data.value = listOf(sample.copy(domain = "other.example", createdAt = sample.createdAt + 1)) }
        rule.onNodeWithTag("journal_snapshot").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("other.example").assertDoesNotExist()
        val details = hasAnyAncestor(hasTestTag("journal_details"))
        rule.onNode(details and hasText("youtube.com:443")).assertExistsCompat()
        rule.onNode(details and hasText("youtube.com")).assertDoesNotExist()
        rule.onNode(details and hasText("Проигрыватель")).assertExistsCompat()
        rule.onNode(details and hasText("↓ 54,3 КБ", substring = true)).assertExistsCompat()
        shot("android-journal-frozen-entry", dialog = true)
        rule.onNodeWithTag("journal_close").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertDoesNotExist()
    }

    @Test fun theJournalNeverMergesOldScreenshotExamplesIntoPersonalTraffic() {
        rule.activity.intent.putExtra("lernet_diag_sample", true)
        val example = DiagSample.rows(rule.activity.packageManager, rule.activity.packageName)
        check(example.any { it.uid == 10_245 } && example.any { it.uid == 1000 })
        show(Dest.Diag) { DiagScreen(DiagUiState(), {}, DiagNavigation({}), JournalSource(emptyFlow())) }
        rule.onNodeWithTag("journal_search").assertDoesNotExist()
        rule.onNodeWithText("203.0.113.50", substring = true).assertDoesNotExist()
    }

    @Test fun relatedRequestsUseTheWholeJournalAndRespectExactAddressesAsNewRowsArrive() {
        val first = rows[1].copy(id = "fresh", domain = "radio.example", rule = "Радио", observedExit = "Швеция · №2")
        val second = rows[2].copy(domain = "Radio.Example", rule = "Плеер")
        val other = rows[0].copy(domain = "old.radio.example", rule = "Радио")
        val source = mutableStateOf(listOf(first, second, other))
        show(Dest.Diag, 130) {
            DiagScreen(
                DiagUiState(rows = source.value),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        rule.onNodeWithTag("journal_filter_vpn").performScrollTo().performClick()
        rule.onNodeWithText("Швеция · №2").assertIsDisplayed()
        rule.onNodeWithText("radio.example · правило «Радио»").performClick()
        rule.onNodeWithText("через VPN · Швеция · №2").performScrollTo().assertIsDisplayed()
        shot("android-journal-observed-exit", dialog = true)
        fun related() = rule.onNodeWithTag("journal_related").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        related()
        rule.onNodeWithTag("related_exit").assertExists()
        shot("android-journal-related-choices", dialog = true)
        rule.onNodeWithTag("related_cancel").performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
        related()
        rule.onNodeWithTag("related_address").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertDoesNotExist()
        rule.onNodeWithTag("related_filter").assertIsDisplayed()
        rule.onNodeWithText("Адрес · 2").assertIsDisplayed()
        shot("android-journal-related-address")
        rule.runOnIdle { source.value = listOf(other) }
        rule.onNodeWithText("Адрес · 0").assertIsDisplayed()
        rule.onNodeWithTag("journal_restore_all").assertExistsCompat()
        shot("android-journal-related-evicted")
        rule.runOnIdle { source.value = listOf(second, other) }
        rule.onNodeWithText("Адрес · 1").assertIsDisplayed()
        rule.onNodeWithTag("related_clear").performClick()
        rule.onNodeWithTag("related_filter").assertDoesNotExist()
        rule.onNodeWithText("old.radio.example", substring = true).assertExistsCompat()
    }

    @Test fun diagWithRows() {
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(rows = rows, vpnUp = true, dnsOk = true),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        rule.onNodeWithTag("journal_search").assertExistsCompat()
        shot("android-diag-rows")
    }

    @Test fun connectionTapeStopsAtTheSameAddressAndReturnsToTheJournal() {
        val deck = JournalTape()
        val latest = rows[1].copy(id = "later", createdAt = 1_700_000_010_000)
        val pending = latest.copy(id = "pending", createdAt = 1_700_000_009_000, downlink = 0, status = LiveConnStatus.OPEN)
        val previous = pending.copy(id = "first", createdAt = 1_700_000_008_000, status = LiveConnStatus.UNFINISHED)
        val source = mutableStateOf(listOf(latest, pending, previous))
        var checked: String? = null
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(rows = source.value),
                {},
                DiagNavigation({ error("Back should close tape") }, onCheckSite = { checked = it.id }),
                JournalSource(emptyFlow()),
                deck = deck,
            )
        }
        fun press(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performTouchInput { click(center) }
        press("tape_open")
        rule.runOnIdle {
            check(deck.position?.item?.id == "first")
            source.value = emptyList()
        }
        press("tape_after")
        rule.onNodeWithText("Соединение открыто").assertIsDisplayed()
        press("tape_next")
        shot("android-tape-journal")
        press("site_check_open")
        rule.runOnIdle { check(checked == "later") }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("journal_list").assertIsDisplayed()
    }

    @Test fun anExplicitSeekPausesThePlayerThatOwnsTheFilteredTape() {
        val deck = JournalTape()
        show(Dest.Diag) {
            DiagScreen(DiagUiState(), {}, DiagNavigation({}), JournalSource(emptyFlow()), deck = deck)
        }
        rule.onNodeWithTag("tape_open").performTouchInput { click(center) }
        val play = rule.onNodeWithTag("tape_play")
        repeat(2) {
            rule.onNodeWithTag("tape_focus").performScrollTo().performClick()
            play.performScrollTo().performClick()
            play.assertContentDescriptionEquals("Пауза")
            rule.onNodeWithTag("tape_seek").performScrollTo().performTouchInput { click(Offset(2f, center.y)) }
            play.assertContentDescriptionEquals("Воспроизвести")
            rule.mainClock.advanceTimeBy(1_500L)
            rule.runOnIdle { check(deck.position?.index == 0) }
        }
    }

    @Test fun tapeDemoIsPlayableOnAnEmptyPhoneWithoutOpeningAnyService() {
        val deck = JournalTape()
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(),
                {},
                DiagNavigation({}, onCheckSite = { error("Demo must stay offline") }),
                JournalSource(emptyFlow()),
                deck = deck,
            )
        }
        rule.onNodeWithTag("tape_open").performTouchInput { click(center) }
        rule.onNodeWithTag("site_check_open").assertDoesNotExist()
        rule.onNodeWithTag("tape_seek").assertIsDisplayed()
        shot("android-tape-demo")
        rule.onNodeWithTag("tape_focus").performTouchInput { click(center) }
        rule.runOnIdle { check(deck.position?.item?.id == "demo-29") }
        shot("android-tape-focus")
        rule.onNodeWithTag("tape_after").performScrollTo().performTouchInput { click(center) }
        rule.runOnIdle { check(deck.position?.item?.id == "demo-34") }
        shot("android-tape-reply")
        rule.onNodeWithTag("tape_seek").performScrollTo().performTouchInput { click(Offset(2f, center.y)) }
        rule.runOnIdle { check(deck.position?.index == 0) }
        rule.onNodeWithTag("tape_close").performClick()
        rule.onNodeWithTag("journal_list").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h570dp-xhdpi")
    fun largePrintOnAShortScreenStillAllowsScrubbingAndReturning() {
        show(Dest.Diag, 150) { DiagScreen(DiagUiState(), {}, DiagNavigation({}), JournalSource(emptyFlow())) }
        rule.onNodeWithTag("tape_open").performScrollTo().performClick()
        rule.onNodeWithTag("tape_seek").assertIsDisplayed()
        shot("android-tape-short")
        rule.onNodeWithTag("tape_focus").performScrollTo().performClick()
        rule.onNodeWithTag("tape_after").performScrollTo().assertIsDisplayed().performClick()
        shot("android-tape-short-lower")
        rule.onNodeWithTag("tape_close").assertIsDisplayed().performClick()
        rule.onNodeWithTag("journal_list").assertExists()
    }

    @Test fun diagFilteredDirect() {
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(rows = rows, vpnUp = true, dnsOk = true),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        rule.onNodeWithTag("journal_filter_direct").performClick()
        shot("android-diag-filter-direct")
    }

    @Test fun recordedDomainAndEndpointStaySeparateAndOpeningTheSiteKeepsThePort() {
        val sample = rows[1].copy(
            domain = "radio.example", destHost = "2001:db8::8", destPort = 8443,
            method = "GET /test", headers = "Accept: text/plain", body = "sample", protocol = "http", rule = null
        )
        var site: SiteObservation? = null
        show(Dest.Diag, 130) {
            DiagScreen(
                DiagUiState(rows = listOf(sample)),
                {},
                DiagNavigation({}, onCheckSite = { site = it }),
                JournalSource(emptyFlow()),
            )
        }
        rule.onNodeWithTag("journal_search").performTextInput("2001:db8")
        rule.onNodeWithText("radio.example").performScrollTo().performClick()
        rule.onNodeWithText("[2001:db8::8]:8443").performScrollTo().assertIsDisplayed()
        shot("android-journal-ipv6", dialog = true)
        rule.onNodeWithText("GET /test", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("journal_content").performScrollTo().performClick()
        rule.onNodeWithText("GET /test", substring = true).performScrollTo().assertIsDisplayed()
        shot("android-journal-included", dialog = true)
        rule.onNodeWithTag("journal_content").performScrollTo().performClick()
        rule.onNodeWithText("GET /test", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("site_check_open").performScrollTo().performClick()
        rule.runOnIdle {
            check(site?.address?.host == "radio.example")
            check(site.port == 8443)
        }
    }

    @Test fun expertJournalConfirmationUsesTheCurrentRevisionAndHonoursCancellation() {
        val path = JournalPath(ConnectionSnapshot.idle().pathOrigin(1), JournalPath.Channel.POLICY, Any())
        val data = mutableStateOf(DiagUiState(rows = listOf(rows[1]), probePath = path))
        val intents = mutableListOf<DiagIntent>()
        show(Dest.Diag, 125) { DiagScreen(data.value, { intents.add(it) }, DiagNavigation({}), JournalSource(emptyFlow())) }
        rule.onNodeWithText("youtube.com · правило «YouTube»").performClick()
        fun probe() = rule.onNodeWithTag("journal_ping").performScrollTo().performClick()
        fun action() = rule.onNodeWithTag("journal_direct_confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        probe()
        rule.onNodeWithTag("journal_direct_warning").assertTextContains("youtube.com:443", substring = true)
        rule.onNodeWithText("Проверить по правилам Эксперта?").assertIsDisplayed()
        shot("android-journal-policy-confirm", dialog = true)
        val cancelled = action()
        rule.onNodeWithTag("journal_direct_cancel").performClick()
        probe()
        val stale = action()
        val next = path.copy(lifetime = Any())
        rule.runOnIdle { data.value = data.value.copy(probePath = next) }
        rule.onNodeWithTag("journal_direct_confirm").assertDoesNotExist()
        probe()
        val current = action()
        rule.runOnIdle {
            cancelled()
            stale()
            check(intents.isEmpty())
            current()
            current()
            check((intents.single() as DiagIntent.Ping).probe.path == next)
        }
    }

    @Test fun disconnectedRequestReviewNeedsDirectConsentAndDiscardsItOnAPathChange() {
        val idle = ConnectionSnapshot.idle()
        val path = JournalPath(idle.pathOrigin(4), JournalPath.Channel.DIRECT, Any())
        val data = mutableStateOf(DiagUiState(rows = listOf(rows[1]), probePath = path))
        val intents = mutableListOf<DiagIntent>()
        show(Dest.Diag, 125) {
            DiagScreen(data.value, { intents.add(it) }, DiagNavigation({}), JournalSource(emptyFlow()))
        }
        rule.onNodeWithText("youtube.com · правило «YouTube»").performClick()
        fun probe() = rule.onNodeWithTag("journal_ping").performScrollTo().performClick()
        probe()
        rule.onNodeWithTag("journal_direct_warning").assertTextContains("youtube.com:443", substring = true)
        shot("android-journal-direct-confirm", dialog = true)
        rule.onNodeWithTag("journal_direct_cancel").performClick()
        probe()
        rule.runOnIdle { data.value = data.value.copy(probePath = null) }
        rule.onNodeWithTag("journal_direct_confirm").assertDoesNotExist()
        rule.onNodeWithTag("journal_ping").assertDoesNotExist()
        rule.runOnIdle {
            check(intents.isEmpty())
            data.value = data.value.copy(probePath = path)
        }
        probe()
        rule.onNodeWithTag("journal_direct_confirm").performClick()
        rule.onNodeWithText("youtube.com").assertDoesNotExist()
        val direct = rule.runOnIdle { (intents.single() as DiagIntent.Ping).probe }
        rule.runOnIdle {
            check(direct.path == path && direct.owner.endpoint.host == "youtube.com")
            data.value = data.value.copy(ping = JournalPing(direct, JournalPingStage.CHECKING))
        }
        rule.onNodeWithTag("journal_ping").assertIsNotEnabled()
        rule.runOnIdle { data.value = data.value.copy(ping = JournalPing(direct, JournalPingStage.ACCEPTED, 52)) }
        rule.onNodeWithTag("journal_ping_result").performScrollTo().assertTextContains("52 мс", substring = true)
        val connected = idle.copy(state = ConnectionState.CONNECTED, counterGeneration = 2L)
        val routed = JournalPath(connected.pathOrigin(5), JournalPath.Channel.LISTENER, Any())
        rule.runOnIdle { data.value = data.value.copy(probePath = routed, snapshot = connected) }
        rule.onNodeWithTag("journal_ping_result").performScrollTo().assertTextContains("Путь изменился", substring = true)
        probe()
        rule.onNodeWithTag("journal_direct_confirm").assertDoesNotExist()
        rule.runOnIdle {
            check((intents.last() as DiagIntent.Ping).probe.path == routed)
            data.value = data.value.copy(ping = JournalPing(direct.copy(path = routed), JournalPingStage.ACCEPTED, 23))
        }
        rule.onNodeWithTag("journal_ping_result").performScrollTo().assertTextContains("23 мс", substring = true)
        shot("android-journal-tcp-current", dialog = true)
    }

    @Test fun diagDetailsSheet() {
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(rows = rows, vpnUp = true, dnsOk = true),
                {},
                DiagNavigation({}),
                JournalSource(emptyFlow()),
            )
        }
        rule.onNodeWithText("youtube.com · правило «YouTube»", substring = true).performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
        shot("android-diag-details", dialog = true)
    }
}
