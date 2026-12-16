package app.lernet.ui.status

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.lernet.config.net.AppTraffic
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.HopIssue
import app.lernet.engine.net.HopStop
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.controls.TraceSurface
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HopMapInteractionTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun awaitTag(tag: String) {
        ui.waitUntil(7_500L) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun aLongEndpointAndTheRouteDisclosureAreVisibleBeforeSendingAnything() {
        var requests = 0
        val host = "2001:0db8:8101:0000:0000:0000:0000:1234"
        val snapshot = ConnectionSnapshot.idle().copy(hopHost = host)
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    Column(Modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState())) {
                        HopPathLine(snapshot, { requests++ })
                    }
                }
            }
        }
        ui.onNodeWithTag("trace_destination").assertTextEquals(host).assertIsDisplayed()
        val groups = ui.onAllNodes(hasAnyAncestor(hasTestTag("trace_destination")), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.config.contains(SemanticsProperties.Text) }
        assertEquals(host, groups.joinToString("") { it.config[SemanticsProperties.Text].single().text })
        assertTrue(groups.map { it.boundsInRoot.top }.distinct().size > 1)
        assertTrue(groups.all { it.config[SemanticsProperties.Text].single().text.length in 4..5 })
        ui.onNodeWithTag("trace_notice").assertTextContains("мимо VPN", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("trace_start").assertIsEnabled().assertIsDisplayed()
        capture("android-trace-consent-320")
        ui.onNodeWithTag("trace_destination").performTouchInput { click() }
        ui.runOnIdle { assertEquals(0, requests) }
        ui.onNodeWithTag("trace_start").performTouchInput { click() }
        ui.runOnIdle { assertEquals(1, requests) }
    }

    @Test fun externalLookupListsOnlyEligibleObservedHopsBeforeConsentAndSupportsCancel() {
        val hops = listOf(
            HopStop("192.168.1.1", null, false), HopStop("77.88.8.8", "RU", false),
            HopStop(null, null, true), HopStop("8.8.8.8", "US", false), HopStop("1.1.1.1", null, false, synthetic = true)
        )
        val snapshot = ConnectionSnapshot.idle().copy(hops = hops, hopHost = "vpn.example", hopFinishedAt = 42_000L)
        val original = AppTraffic.route
        try {
            AppTraffic.set(AppTraffic.Route.Closed)
            ui.setContent {
                LerNetTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        HopPathLine(snapshot, { error("Unexpected live probe") })
                    }
                }
            }
            awaitTag("trace_network_source")
            ui.onNodeWithTag("trace_network_source").performScrollTo().assertTextContains("IPtoASN", substring = true)
            ui.onNodeWithTag("trace-registry").performScrollTo().performClick()
            ui.onNodeWithText("Запросить · 2").assertIsNotEnabled()
            ui.onNodeWithText("Отмена").performClick()
            ui.runOnIdle { AppTraffic.set(AppTraffic.Route.Direct) }
            ui.onNodeWithTag("trace-registry").performScrollTo().performClick()
            ui.onNodeWithText("Запросить · 2").assertIsEnabled()
            ui.onNode(hasText("192.168.1.1") and hasAnyAncestor(isDialog())).assertDoesNotExist()
            ui.onNode(hasText("1.1.1.1") and hasAnyAncestor(isDialog())).assertDoesNotExist()
            ui.onNodeWithText("Снять выбор").performScrollTo().performClick()
            ui.onNodeWithText("Запросить · 0").assertIsNotEnabled()
            ui.onNode(hasText("8.8.8.8") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
            ui.onNodeWithText("Запросить · 1").assertIsEnabled()
            ui.onNodeWithText("Отмена").performClick()
            ui.onNodeWithTag("trace-registry").assertIsDisplayed()
        } finally {
            AppTraffic.set(original)
        }
    }

    @Test fun privateOnlyRouteHasSelectableHopsButNoRegistryAction() {
        val snapshot = ConnectionSnapshot.idle().copy(
            hops = listOf(HopStop("10.0.0.1", null, false), HopStop(null, null, true)),
            hopHost = "vpn.example", hopIssue = HopIssue.NETWORK_CHANGED
        )
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    HopPathLine(snapshot, { error("Unexpected live probe") })
                }
            }
        }
        ui.onNodeWithTag("route_hop_2").performScrollTo().performClick()
        ui.onNodeWithText("Узел 2 · Без ответа").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Сеть изменилась.", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("trace-registry").assertDoesNotExist()
    }

    @Test fun recordedRouteDrawsAGapAndShowsSilentHopsOnDemand() {
        val hops = listOf(
            HopStop("192.168.1.1", null, false), HopStop("77.88.8.8", "RU", false, rttMs = 14),
            HopStop(null, null, true), HopStop("8.8.8.8", "US", false, rttMs = 72)
        )
        val snapshot = ConnectionSnapshot.idle().copy(hops = hops, hopHost = "vpn.example")
        ui.setContent {
            LerNetTheme {
                Surface(color = LightGuide.background) {
                    Box(Modifier.fillMaxSize()) {
                        HopPathLine(
                            snapshot,
                            { error("Unexpected live probe") },
                            modifier = Modifier.testTag("phone_trace")
                        )
                    }
                }
            }
        }
        ui.onNodeWithTag("route_hop_3").assertDoesNotExist()
        ui.onNodeWithText("Пунктир отмечает пропуск", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Все переходы измерения").performClick()
        ui.onNodeWithTag("route_hop_3").performClick()
        ui.onNodeWithText("Узел 3 · Без ответа").assertIsDisplayed()
        ui.onNodeWithText("Свернуть подробности").performClick()
        ui.onNodeWithTag("route_hop_4").performClick()
        ui.onNodeWithText("8.8.8.8 · 72 мс").assertIsDisplayed()
        awaitTag("trace_network_source")
        ui.onNodeWithTag("trace_network").assertTextContains("AS15169", substring = true)
        ui.onNodeWithTag("trace_network_source").assertTextContains("IPtoASN · 01.11.2026", substring = true)
        val panelHeight = ui.onNodeWithTag("phone_trace").fetchSemanticsNode().boundsInRoot.bottom.toInt()
        ui.runOnIdle {
            val view = ui.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame("android-trace-map.png", view)
            val file = File("build/reports/ui/android-trace-map.png")
            file.parentFile?.mkdirs()
            val height = panelHeight.coerceIn(1, bitmap.height)
            val panel = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, height)
            file.outputStream().use { assertTrue(panel.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            if (panel !== bitmap) panel.recycle()
            bitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h700dp-mdpi")
    fun replayPausesAtTheSameHopAndZoomDoesNotRestartMeasurement() {
        val saved = listOf(
            HopStop("84.200.69.80", "DE", false, rttMs = 24),
            HopStop(null, null, true),
            HopStop("8.8.8.8", "US", false, rttMs = 92),
        )
        val snapshot = ConnectionSnapshot.idle().copy(hops = saved, hopHost = "vpn.example")
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    HopPathLine(snapshot, { error("Replay must use saved hops") })
                }
            }
        }
        ui.onNodeWithTag("trace_zoom_in").performClick()
        ui.onNodeWithTag("trace_world_fit").performClick()
        ui.mainClock.autoAdvance = false
        ui.onNodeWithTag("trace_play").performClick()
        ui.mainClock.advanceTimeBy(320)
        ui.onNodeWithText("Пауза").assertIsDisplayed()
        val scrubber = ui.onNodeWithTag("trace_seek")
        fun progress() = scrubber.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue("The marker should be between the two map points", progress() in 0.1f..0.9f)
        ui.onNodeWithTag("trace_play").performClick()
        ui.mainClock.advanceTimeBy(50)
        val frozen = progress()
        ui.mainClock.advanceTimeBy(3000)
        assertEquals(frozen, progress(), 0f)
        ui.onNodeWithTag("trace_play").performClick()
        ui.mainClock.advanceTimeBy(510)
        ui.onNodeWithTag("trace_step").assertTextEquals("02 / 02")
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText("Все переходы измерения").performScrollTo().performClick()
        ui.onNodeWithTag("route_hop_2").performScrollTo().performClick()
        ui.onNodeWithText("Узел 2 · Без ответа").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun serverTraceCanBeOpenedFromPastedOutputWithoutADeviceProbe() {
        ui.setContent {
            LerNetTheme {
                Surface(color = LightGuide.background) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        TraceSurface({}, {}) {}
                    }
                }
            }
        }
        ui.onNodeWithTag("trace_back").assertContentDescriptionEquals("Назад")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        ui.onNodeWithTag("trace_origin_server").performClick()
        ui.onNodeWithTag("trace_import").performClick()
        ui.onNodeWithTag("trace_import_text").performTextInput("ошибка")
        ui.onNodeWithTag("trace_import_confirm").performClick()
        awaitTag("trace_import_problem")
        ui.onNodeWithText("Переходы не найдены.", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("trace_import_text").performTextReplacement(
            "1  10.1.0.1  1.51 ms\n2  * * *\n3  <1 мс * 0,305 мс dns.test [8.8.8.8]"
        )
        ui.onNodeWithTag("trace_import_confirm").performClick()
        awaitTag("trace_hops_summary")
        ui.onNodeWithText("Из вставленной трассы").assertIsDisplayed()
        ui.onNodeWithText("Переходов · 3", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Без ответа · 1", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("trace_play").assertDoesNotExist()
        awaitTag("trace_network_source")
        ui.onNodeWithTag("trace_network").performScrollTo().assertTextContains("AS15169", substring = true)
        ui.onNodeWithTag("trace_network_source").performScrollTo().assertTextContains("IPtoASN · 01.11.2026", substring = true)
        ui.onNodeWithTag("trace-registry").assertDoesNotExist()
        capture("android-trace-import-network")
        ui.onNodeWithTag("trace_samples").performScrollTo().performClick()
        awaitTag("trace_sample_values_0")
        ui.onNodeWithTag("trace_sample_values_0").assertTextEquals("<1  ·  *  ·  0,305")
        ui.onNodeWithTag("trace_sample_ip_0").assertTextEquals("8.8.8.8")
        ui.onNodeWithText("dns.test", substring = true).assertDoesNotExist()
        capture("android-trace-samples", dialog = true)
        ui.onNodeWithTag("trace_samples_close").performClick()
        ui.onNodeWithText("Все переходы измерения").performScrollTo().performClick()
        ui.onNodeWithTag("route_hop_2").performClick()
        ui.onNodeWithText("Узел 2 · Без ответа").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("trace_network_source").assertDoesNotExist()
        ui.onNodeWithTag("trace_network").assertDoesNotExist()
        ui.onNodeWithTag("trace_samples").performScrollTo().performClick()
        awaitTag("trace_sample_values_0")
        ui.onNodeWithTag("trace_sample_values_0").assertTextEquals("*  ·  *  ·  *")
        ui.onNodeWithTag("trace_samples_close").performClick()
    }

    @Test
    fun verticalGestureOverTheFittedMapScrollsToTheTraceControls() {
        val page = ScrollState(0)
        val hops = listOf(RouteMapHop(1, "84.200.69.80", "DE", 14), RouteMapHop(2, "8.8.8.8", "US", 26))
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(page)) {
                    Spacer(Modifier.height(530.dp))
                    RouteWorldMap(hops)
                    Spacer(Modifier.height(500.dp))
                }
            }
        }
        ui.onNodeWithTag("trace_play").assertIsNotDisplayed()
        ui.onNodeWithTag("route_world_glass").performTouchInput { swipeUp() }
        ui.runOnIdle { assertTrue("The map consumed the page scroll", page.value > 0) }
        ui.onNodeWithTag("trace_play").assertIsDisplayed()
    }

    @Test fun registrySelectionCannotFollowAnotherConnectionWithoutRenewedConsent() {
        val data = ConnectionSnapshot.idle().copy(
            hops = listOf(HopStop("8.8.8.8", "US", false)),
            hopHost = "vpn.example", hopFinishedAt = 42_000L
        )
        AppTraffic.set(AppTraffic.Route.Direct)
        try {
            ui.setContent {
                LerNetTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        HopPathLine(data, { error("No live probe") })
                    }
                }
            }
            ui.onNodeWithTag("trace-registry").performScrollTo().performClick()
            ui.onNodeWithText("Запросить · 1").assertIsEnabled()
            ui.runOnIdle {
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
            }
            ui.onNodeWithText("Запросить · 1").assertIsNotEnabled()
            ui.onNodeWithText("Отмена").performClick()
            ui.onNodeWithTag("trace-registry").performScrollTo().performClick()
            ui.onNodeWithText("Запросить · 1").assertIsEnabled()
            ui.onNodeWithText("Отмена").performClick()
        } finally {
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test fun playbackStepsIncludeEveryMeasuredPointEvenAtTheSameMapPosition() {
        val hops = listOf(
            RouteMapHop(1, "84.200.69.80", "DE", 9),
            RouteMapHop(2, "84.200.70.40", "DE", 11),
            RouteMapHop(3, null, null, null),
            RouteMapHop(4, "8.8.8.8", "US", 95),
            RouteMapHop(5, "8.8.4.4", "US", 98)
        )
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    RouteWorldMap(hops)
                }
            }
        }
        val timeline = ui.onNodeWithTag("trace_seek")
        fun cursor() = timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(0f, cursor(), 0f)
        ui.onNodeWithTag("route_hop_4").performScrollTo().performClick()
        ui.onNodeWithTag("trace_step").assertTextEquals("03 / 04")
        assertEquals(2f, cursor(), 0f)
        ui.onNodeWithTag("trace_reset").performScrollTo().performClick()
        ui.onNodeWithTag("trace_step").assertTextEquals("01 / 04")
        val scrub = ui.onNodeWithTag("trace_seek")
        assertEquals(3f, scrub.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive, 0f)
        for ((position, index) in listOf(0 to 1, 1 to 2, 2 to 4, 3 to 5)) {
            scrub.performSemanticsAction(SemanticsActions.SetProgress) { it(position.toFloat()) }
            ui.onNodeWithText("Узел $index · ", substring = true).assertExists()
        }
        ui.onNodeWithText("Все переходы измерения").performClick()
        ui.onNodeWithTag("route_hop_3").performClick()
        ui.onNodeWithText("Узел 3 · Без ответа").assertExists()
        assertEquals(1f, cursor(), 0f)
    }

    @Test
    @Config(qualifiers = "w320dp-h530dp-mdpi")
    fun aLargeFontStillLeavesSpaceForThePlaybackHandleAndVerticalScroll() {
        val page = ScrollState(0)
        val hops = listOf(RouteMapHop(1, "84.200.69.80", "DE", 14), RouteMapHop(2, "8.8.8.8", "US", 26))
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, false) {
                    Column(Modifier.fillMaxSize().verticalScroll(page)) {
                        RouteWorldMap(hops)
                        Spacer(Modifier.height(600.dp))
                    }
                }
            }
        }
        val seek = ui.onNodeWithTag("trace_seek").performScrollTo().assertIsDisplayed()
        val bounds = seek.fetchSemanticsNode().boundsInRoot
        assertTrue("Scrubber is squeezed to $bounds", bounds.width >= 125f)
        val before = page.value
        val initial = seek.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        seek.performTouchInput { swipeUp() }
        ui.runOnIdle { assertTrue("A vertical swipe should scroll the page", page.value > before) }
        assertEquals(initial, seek.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        seek.performScrollTo().performTouchInput { click(Offset(8f, center.y)) }
        assertEquals(0f, seek.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .02f)
    }

    @Test fun twoAddressesInOneCountryStillHaveTwoIndependentReadings() {
        val path = listOf(RouteMapHop(1, "84.200.69.80", "DE", 9), RouteMapHop(2, "84.200.70.40", "DE", 11))
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    RouteWorldMap(path)
                }
            }
        }
        ui.onNodeWithTag("trace_reset").performScrollTo().performClick()
        ui.onNodeWithTag("trace_step").assertTextEquals("01 / 02")
        ui.onNodeWithTag("trace_seek").performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        ui.onNodeWithTag("trace_step").assertTextEquals("02 / 02")
        ui.onNodeWithText("Узел 2 · ", substring = true).assertExists()
    }

    @Test fun twoOccurrencesOfOneIpKeepTheirOwnMeasuredOrLocalSource() {
        val ip = "8.8.8.8"
        val path = listOf(
            HopStop(ip, "US", false, asn = 64496, org = "Север", rttMs = 12),
            HopStop(ip, "US", false, rttMs = 23),
        )
        val snapshot = ConnectionSnapshot.idle().copy(hops = path, hopHost = "vpn.example", hopFinishedAt = 42_000L)
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    HopPathLine(snapshot, { error("Unexpected probe") })
                }
            }
        }
        ui.onNodeWithTag("route_hop_2").performScrollTo().performClick()
        ui.waitUntil(7_500L) { ui.onAllNodes(hasText("IPtoASN", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("trace_network").assertTextContains("AS15169", substring = true)
        ui.onNodeWithTag("route_hop_1").performScrollTo().performClick()
        ui.onNodeWithTag("trace_network").assertTextEquals("AS64496 · Север")
        ui.onNodeWithTag("trace_network_source").assertTextEquals("Данные измерения")
    }

    @Test fun listKeepsOriginalNumbersAndCannotShowOldDetailsAfterANewMeasurement() {
        val path = (1..30).map { index ->
            when (index) {
                2 -> HopStop(null, null, true)
                3 -> HopStop(
                    "84.200.69.80", "DE", false, asn = 64496, org = "Север",
                    name = "route.example", prefix = "84.200.69.0/24", registeredTo = "Сеть оператора", rttMs = 14
                )
                30 -> HopStop("192.0.2.30", null, false, synthetic = true)
                else -> HopStop("192.0.2.$index", null, false, rttMs = 8)
            }
        }
        val state = mutableStateOf(
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, sessionHost = "vpn.example", hopHost = "vpn.example",
                hops = path, hopFinishedAt = 42_000L
            )
        )
        var refresh = 0
        var cancelled = 0
        val visible = mutableStateOf(true)
        ui.setContent {
            LerNetTheme {
                if (visible.value) {
                    TraceScreen(
                        HomeUiState(snapshot = state.value), { refresh++ }, { cancelled++ },
                        onBack = { visible.value = false }, onJournal = {}
                    )
                }
            }
        }
        fun tap(name: String) = ui.onNodeWithTag(name).performScrollTo().assertIsDisplayed().performClick()
        awaitTag("trace_network_source")
        ui.onNodeWithTag("trace_network").performScrollTo().assertTextContains("AS64496 · Север", substring = true)
        ui.onNodeWithTag("trace_network_source").assertTextEquals("Данные измерения")
        tap("trace_details")
        ui.onNodeWithTag("trace_card_2").assertIsDisplayed()
        val search = ui.onNodeWithTag("trace_card_query")
        search.performTextReplacement("нет совпадений")
        ui.onNodeWithTag("trace_card_3").assertDoesNotExist()
        search.performTextReplacement("сЕвЕр 64496")
        ui.onNodeWithTag("trace_card_3").assertIsDisplayed()
        ui.onNode(hasText("Сеть оператора", substring = true) and hasAnyAncestor(isDialog()))
            .performScrollTo().assertIsDisplayed()
        capture("android-trace-cards", dialog = true)
        search.performTextReplacement("tcp")
        ui.onNodeWithTag("trace_card_30").assertIsDisplayed()
        ui.onNodeWithText("Сервер ответил по TCP", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("trace_cards_done").assertIsDisplayed().performClick()
        tap("trace_details")
        ui.runOnIdle { state.value = state.value.copy(hopRunning = true, hops = emptyList(), hopFinishedAt = null) }
        ui.onNodeWithTag("trace_cards").assertDoesNotExist()
        tap("trace_cancel")
        ui.runOnIdle { state.value = state.value.copy(hopRunning = false, hops = path.take(2), hopFinishedAt = 84_000L) }
        ui.onNodeWithTag("trace_cards").assertDoesNotExist()
        tap("trace_start")
        tap("trace_back")
        ui.runOnIdle {
            assertFalse(visible.value)
            assertEquals(1, refresh)
            assertEquals(1, cancelled)
        }
    }

    @Test
    @Config(qualifiers = "w590dp-h320dp-mdpi")
    fun aPastedTraceCanBeReplacedOnlyWithOneValidPathAndClearedLocally() {
        val show = mutableStateOf(true)
        ui.setContent {
            LerNetTheme {
                if (show.value) {
                    TraceScreen(
                        HomeUiState(), { error("Offline") }, { error("Offline") },
                        onBack = {}, onJournal = { show.value = false }
                    )
                }
            }
        }
        fun tap(name: String) = ui.onNodeWithTag(name).performScrollTo().assertIsDisplayed().performClick()
        tap("trace_origin_server")
        tap("trace_import")
        val box = ui.onNodeWithTag("trace_import_text")
        box.performTextReplacement("1  10.1.0.1  1 ms\n3  8.8.8.8  51 ms")
        ui.onNodeWithTag("trace_import_confirm").performClick()
        awaitTag("trace_missing_lines")
        ui.onNodeWithTag("trace_network").assertTextContains("AS15169", substring = true)
        ui.onNodeWithTag("trace_missing_lines").performScrollTo().assertTextContains("узлами · 1", substring = true)
        ui.onNodeWithTag("trace_hops_summary").assertTextContains("Без ответа · 0", substring = true)
        tap("trace_exit_journal")
        ui.onNodeWithTag("trace_workspace").assertDoesNotExist()
        ui.runOnIdle { show.value = true }
        tap("trace_import")
        val invalid = "1  192.0.2.1  2 ms\n2 * * *\n1  198.51.100.1  2 ms"
        box.performTextReplacement(invalid)
        ui.onNodeWithTag("trace_import_confirm").performClick()
        awaitTag("trace_import_problem")
        ui.onNodeWithTag("trace_import_problem").performScrollTo().assertIsDisplayed()
        box.assertTextContains(invalid)
        capture("android-trace-multiple", dialog = true)
        ui.onNodeWithText("Отмена").performClick()
        ui.onNodeWithTag("trace_missing_lines").assertExists()
        ui.onNodeWithTag("trace_network_source").assertTextContains("IPtoASN", substring = true)
        tap("trace_clear")
        ui.onNodeWithTag("trace_hops_summary").assertDoesNotExist()
        ui.onNodeWithTag("trace_network").assertDoesNotExist()
        ui.onNodeWithTag("trace_exit_observations").assertExists()
    }

    private fun capture(name: String, dialog: Boolean = false) {
        ui.runOnIdle {
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it.isShown && it.width > 0 && it.height > 0 && it !== ui.activity.window.decorView
                }
            } else {
                ui.activity.window.decorView
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame(name, view)
                val file = File("build/reports/ui/$name.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
