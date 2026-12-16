package app.lernet.ui.audit

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteCheckSession
import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteProbeIssue
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteReading
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.SiteTimings
import app.lernet.engine.site.TrafficEntry
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.SiteCheckNavigation
import app.lernet.ui.controls.SiteCheckSource
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.nav.Dest
import app.lernet.ui.theme.LerNetTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiteWorkspaceUiTest : ScreenFixture() {
    private val dossier = SiteObservation(
        "chosen", requireNotNull(SiteAddress.parse("paper.example")),
        SiteRoute.VPN, "Офис", "Рабочие адреса", 1712345000000L, 119L, 18L, false, port = 443, transport = "TCP"
    )
    private val previousSite = dossier.copy(id = "prior", startedAtMs = 1712344720000L, download = 29895L, port = 8443)
    private val otherSite = previousSite.copy(id = "other", address = requireNotNull(SiteAddress.parse("music.example")))

    private fun testConnection(revision: Long, size: Int) = object : SiteCheckSession {
        override val context = SiteContext(4, BoostNetwork("wifi", "Wi-Fi · Дома"), revision)
        override val primary = SiteExit("a", "Основная")
        override val reserves = (1..size).map { SiteExit("b$it", "Кассета $it", if (it == 11) "NL" else "DE") }
        override fun route(address: SiteAddress) = SiteRoute.VPN
        override fun current(exitId: String) = exitId == primary.id || reserves.any { it.id == exitId }
        override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
            error("Opening the drawer must not send a request")
        }
    }

    @Test fun siteHistoryRemainsReadableWhenLiveRowsAreEvicted() {
        val recent = mutableStateOf(listOf(dossier, previousSite))
        lateinit var device: SiteCheck
        show(Dest.SiteCheck) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, dossier) }
            SiteCheckWorkspace(
                dossier,
                recent.value,
                SiteCheckSource(readContext = { null }, readSession = { null }),
                SiteCheckNavigation(onBack = {}),
                retainedCheck = device,
            )
        }
        rule.onNodeWithTag("site_history").performScrollTo().performClick()
        rule.onNodeWithTag("site_history_prior").assertIsDisplayed()
        rule.runOnIdle { recent.value = emptyList() }
        rule.onNodeWithTag("site_history_prior").assertIsDisplayed().performClick()
        rule.runOnIdle { check(device.state.value.observation == previousSite && device.state.value.measured == null) }
        rule.onNodeWithTag("site_history").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w350dp-h600dp-mdpi")
    fun aSiteReadingCanCatchUpWithoutSendingOrConfusingTwoConnectionsWithTheSameId() {
        val open = dossier.copy(open = true, download = 0)
        val recent = mutableStateOf(listOf(dossier.copy(startedAtMs = 77L)))
        lateinit var device: SiteCheck
        var opened = 0
        show(Dest.SiteCheck, 115) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, open) }
            SiteCheckWorkspace(
                open,
                recent.value,
                SiteCheckSource(
                    readContext = { null },
                    readSession = { error("Offline session opened") },
                ),
                SiteCheckNavigation(onBack = {}, onOpenJournal = { opened++ }),
                retainedCheck = device,
            )
        }
        rule.onNodeWithTag("site_refresh_observation").assertDoesNotExist()
        rule.runOnIdle { recent.value = listOf(dossier) }
        val refresh = rule.onNodeWithTag("site_refresh_observation")
        refresh.performScrollTo().assertIsDisplayed()
        shot("android-site-refresh-reading")
        refresh.performClick()
        rule.runOnIdle { check(device.state.value.observation == dossier && device.state.value.measured == null) }
        refresh.assertDoesNotExist()
        rule.onNodeWithTag("site_check_apply").performScrollTo().performClick()
        rule.onNode(hasText("Журнал") and hasAnyAncestor(isDialog())).performClick()
        rule.runOnIdle { check(opened == 1 && device.state.value.measured == null) }
    }

    @Test
    @Config(qualifiers = "w350dp-h580dp-mdpi")
    fun siteRecentKeepsTheAddressUnderTheFingerUntilDismissed() {
        val recent = mutableStateOf(listOf(dossier, previousSite, otherSite))
        val session = testConnection(1, 4)
        lateinit var device: SiteCheck
        var opened = 0
        show(Dest.SiteCheck, 115) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, dossier).also { it.useSession(session) } }
            SiteCheckWorkspace(
                dossier,
                recent.value,
                SiteCheckSource(readContext = { session.context }, readSession = { session }),
                SiteCheckNavigation(onBack = {}, onOpenRules = { opened++ }),
                retainedCheck = device,
            )
        }
        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
        tap("site_check_apply")
        rule.onNodeWithTag("site_recent_other").assertIsDisplayed()
        rule.runOnIdle { recent.value = listOf(dossier) }
        shot("android-site-frozen-recent", dialog = true)
        rule.onNodeWithTag("site_recent_other").assertIsDisplayed().performClick()
        rule.runOnIdle { check(device.state.value.observation == otherSite) }
        tap("site_fact_dns")
        rule.onNodeWithText("В записи указано имя music.example", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Закрыть").performClick()
        tap("site_fact_rule")
        shot("android-site-observed-policy", dialog = true)
        tap("site_open_rules")
        rule.runOnIdle { check(device.state.value.measured == null && opened == 1) }
    }

    @Test
    @Config(qualifiers = "w355dp-h590dp-mdpi")
    fun siteReserveFilterCannotOutliveTheDisplayedNetworkOrHideItsReplacement() {
        var active: SiteCheckSession = testConnection(1, 12)
        lateinit var device: SiteCheck
        show(Dest.SiteCheck, 120) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, dossier).also { it.useSession(active) } }
            SiteCheckWorkspace(
                dossier,
                listOf(dossier),
                SiteCheckSource(readContext = { active.context }, readSession = { active }),
                SiteCheckNavigation(onBack = {}),
                retainedCheck = device,
            )
        }
        fun pick() = rule.onNodeWithTag("site_pick_reserve").performScrollTo().assertIsDisplayed().performClick()
        pick()
        rule.onNodeWithContentDescription("Найти кассету").performTextReplacement("nl")
        rule.onNodeWithTag("site_reserve_b11").assertIsDisplayed()
        rule.onNodeWithTag("site_reserve_b2").assertDoesNotExist()
        rule.runOnIdle {
            active = testConnection(2, 2)
            device.useSession(active)
        }
        rule.onNodeWithTag("site_reserve_b11").assertDoesNotExist()
        rule.onNodeWithText("Подключение изменилось", substring = true).assertIsDisplayed()
        shot("android-site-reserve-changed", dialog = true)
        rule.onNodeWithText("Закрыть").performClick()
        pick()
        rule.onNodeWithTag("site_reserve_b2").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { check(device.state.value.reserve?.id == "b2" && device.state.value.measured == null) }
    }

    @Test fun twoExitsKeepTheirOwnStagesAndOpeningHistoryNeverSendsAProbe() {
        val host = requireNotNull(SiteAddress.parse("news.example"))
        val chosen = SiteObservation(
            "start", host, SiteRoute.VPN, "Работа", "Новости", 1712345000000L, 119L, 0, false,
            port = 443, transport = "TCP"
        )
        val previous = chosen.copy(id = "prior", startedAtMs = 1712344720000L, download = 29895L, port = 8443)
        val blocked = previous.copy(id = "blocked", startedAtMs = 1712344610000L, download = 0, route = SiteRoute.BLOCK)
        val calls = mutableListOf<String>()
        val connection = object : SiteCheckSession {
            override val context = SiteContext(4, BoostNetwork("wifi", "Wi-Fi · Дома"), 2)
            override val primary = SiteExit("a", "Основная")
            override val reserves = listOf(SiteExit("b", "Резервная"), SiteExit("c", "Третья"))
            override fun route(address: SiteAddress) = SiteRoute.VPN
            override fun current(exitId: String) = true
            override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
                check(address == host)
                calls += exitId
                return if (exitId == "a") {
                    SiteReading(
                        SiteProbeOutcome.ERROR, 73L, reached = SiteProbeStage.CONNECT,
                        timings = SiteTimings(12L, null, null), issue = SiteProbeIssue.CERTIFICATE
                    )
                } else {
                    SiteReading(SiteProbeOutcome.REPLY, 97L, 204, timings = SiteTimings(13L, 58L, 26L))
                }
            }
        }
        show(Dest.SiteCheck) {
            val scope = rememberCoroutineScope()
            val check = remember { SiteCheck(scope, chosen) { 1712345011000L }.also { it.useSession(connection) } }
            SiteCheckWorkspace(
                chosen,
                listOf(chosen, previous, blocked),
                SiteCheckSource(readContext = { connection.context }, readSession = { connection }),
                SiteCheckNavigation(onBack = {}),
                retainedCheck = check,
            )
        }
        rule.onNodeWithTag("site_measure").performClick()
        rule.onNodeWithText("Через резерв есть ответ").assertExists()
        check(rule.onAllNodesWithText("Не прошла проверка сертификата TLS", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("site_socket_a").performScrollTo()
        shot("android-site-cert")
        rule.onNodeWithTag("site_socket_b").performScrollTo().performClick()
        rule.onNodeWithTag("site_timing_strip").performScrollTo()
        rule.onNodeWithText("58 мс").assertIsDisplayed()
        shot("android-site-phases")
        rule.onNodeWithTag("site_history").performScrollTo().performClick()
        shot("android-site-history", dialog = true)
        rule.onNodeWithTag("site_history_blocked").performClick()
        rule.onNodeWithTag("site_measure").assertDoesNotExist()
        check(rule.onAllNodesWithText("Путь заблокирован").fetchSemanticsNodes().isNotEmpty())
        rule.runOnIdle { check(calls == listOf("a", "b")) }
        rule.onNodeWithTag("site_history").performScrollTo().performClick()
        rule.onNodeWithTag("site_history_prior").performClick()
        rule.onNodeWithTag("site_pick_reserve").performScrollTo().performClick()
        rule.onNodeWithText("Только основной выход").performClick()
        rule.onNodeWithTag("site_measure").performClick()
        rule.runOnIdle { check(calls == listOf("a", "b", "a")) }
    }

    @Test
    @Config(qualifiers = "w347dp-h632dp-mdpi")
    fun trafficSearchRemainsOnTheSelectedPageWhenDrillingAndReturning() {
        val values = (1..30).map { index ->
            TrafficEntry(
                index.toString(), "Проигрыватель $index", "h$index.example", "База", 10L, 15L,
                false, 1712345000000L + index, policyRevision = 4L
            )
        }
        var result: String? = null
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, false) {
                    val state = rememberTrafficSummary<TrafficEntry> { result = it.id }
                    TrafficSummaryKey(state, values, { it })
                }
            }
        }
        rule.onNodeWithTag("traffic_summary").performClick()
        val search = rule.onNodeWithTag("flow_summary_search")
        search.performScrollTo().performTextReplacement("00")
        rule.onNodeWithText("Нет совпадений").performScrollTo().assertIsDisplayed()
        search.performScrollTo().performTextReplacement("28 проиг")
        rule.onNodeWithTag("flow_summary_matches").assertTextContains("1 из 30", substring = true)
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().assertIsDisplayed()
        shot("android-summary-filter", dialog = true)
        rule.onNodeWithTag("breakdown_group_0").performClick()
        rule.onNodeWithTag("breakdown_back").performClick()
        search.assertTextContains("28 проиг")
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_entry_0").performScrollTo().performClick()
        rule.runOnIdle { check(result == "28") }
    }

    @Test fun siteOfflineAllowsEditingAndLeavingWithoutAProbe() {
        var back = false
        val source = SiteObservation(
            "local",
            requireNotNull(SiteAddress.parse("news.example")),
            SiteRoute.VPN, "Работа", "Новости", 1712345000000, 189, 29000, false
        )
        show(Dest.SiteCheck) {
            SiteCheckWorkspace(
                source,
                listOf(source),
                SiteCheckSource(
                    readContext = { null },
                    readSession = { error("Offline session opened") },
                ),
                SiteCheckNavigation(onBack = { back = true }, onOpenJournal = {}),
            )
        }
        shot("android-site-offline")
        rule.onNodeWithTag("site_check_address").performTextReplacement("https://")
        rule.onNodeWithTag("site_check_apply").performClick()
        rule.onNodeWithText("Не удалось прочитать адрес").assertExists()
        shot("android-site-invalid")
        rule.onNodeWithTag("site_check_address").performTextReplacement("https://news.example/section?query=local")
        rule.onNodeWithTag("site_recent_local").performScrollTo().performClick()
        rule.onNodeWithText("Получены данные").assertExists()
        rule.onNodeWithTag("site_check_back").performClick()
        rule.runOnIdle { check(back) }
    }
}
