package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ProfileFacts
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteCheckSession
import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteReading
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.SiteTimings
import app.lernet.engine.site.TrafficEntry
import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbProbeSource
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SiteCheckNavigation
import app.lernet.ui.controls.SiteCheckSource
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.rememberTrafficSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioSiteTest : StudioFixture() {
    @Test fun aRepeatedProbeHighlightsAChangedRouteInTheSameDraft() {
        val memory = PcbProbeMemory()
        var deny = false
        var selected: PolicyRoutePreview? = null
        val scene = ImageComposeScene(856, 798, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                PcbPacketDialog(
                    PcbProbeSource(emptyList()),
                    {
                        val rules = listOf(
                            RuleNode(
                                id = "special", parentId = null, enabled = true, sortIndex = 0,
                                action = if (deny) RouteAction.BLOCK else RouteAction.PROXY,
                                match = RuleMatch(domains = listOf("chat.example"))
                            ),
                            RuleNode(
                                id = "else", parentId = null, enabled = true, sortIndex = 1,
                                action = RouteAction.DIRECT, match = RuleMatch()
                            )
                        )
                        BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.WINDOWS)
                    },
                    { selected = it },
                    {},
                    memory,
                )
            }
        }
        fun runDraft() {
            scene.invokeTag("pcb-probe-run")
            val end = System.nanoTime() + 8_000_000_000
            while (runCatching { scene.tag("pcb-series-summary") }.isFailure) {
                check(System.nanoTime() < end)
                Thread.sleep(12)
                scene.frame()
            }
        }
        try {
            repeat(4) { scene.frame() }
            val edit = scene.tag("pcb-probe-destination").config[SemanticsActions.SetText].action!!
            assertTrue(edit(AnnotatedString("docs.example\nchat.example:443")))
            repeat(3) { scene.frame() }
            runDraft()
            assertEquals("Адресов в тесте · 2", scene.label("pcb-series-summary"))
            scene.frame("route-first")
            scene.invokeTag("pcb-series-edit")
            runDraft()
            assertEquals("Без изменений · 2", scene.label("pcb-series-summary"))
            scene.invokeTag("pcb-series-edit")
            deny = true
            val revise = scene.tag("pcb-probe-destination").config[SemanticsActions.SetText].action!!
            assertTrue(revise(AnnotatedString("docs.example\nchat.example:443\nfirst.example")))
            repeat(3) { scene.frame() }
            runDraft()
            assertEquals("Изменений · 1 из 2", scene.label("pcb-series-summary"))
            assertEquals("Впервые в тесте · 1", scene.label("pcb-series-new"))
            scene.frame("route-delta")
            scene.invokeTag("pcb-series-filter")
            assertTrue(runCatching { scene.tag("pcb-series-row-0") }.isFailure)
            assertTrue(runCatching { scene.tag("pcb-series-row-2") }.isFailure)
            scene.invokeTag("pcb-series-row-1")
            assertNotNull(selected)
        } finally {
            scene.close()
        }
    }

    @Test fun addressCopyAndExplicitAuthenticatedCopyUseDifferentContracts() {
        val proxy = LocalProxyAccess(2080, "client", "test@only")
        val copied = mutableListOf<String>()
        val scene = ImageComposeScene(420, 690, Density(1f, 1.4f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RunningProxyPanel(proxy) { copied.add(it) }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("proxy_copy_address")
            scene.invokeTag("proxy_copy_url")
            assertEquals(listOf("127.0.0.1:2080", "http://client:test%40only@127.0.0.1:2080"), copied)
        } finally {
            scene.close()
        }
    }

    @Test fun siteActionCannotUseExitsOrAnAddressWhichHaveNotReachedTheScreen() {
        val calls = mutableListOf<String>()
        val record = SiteObservation(
            "here", requireNotNull(SiteAddress.parse("news.example")),
            SiteRoute.VPN, "Работа", "Новости", 1712345000000L, 182, 0, false
        )
        fun session(revision: Long) = object : SiteCheckSession {
            override val context = SiteContext(1, BoostNetwork("link", "Сеть $revision"), revision)
            override val primary = SiteExit("a", "Основной $revision")
            override val reserves = listOf(SiteExit("b", "Резерв $revision"))
            override fun route(address: SiteAddress) = SiteRoute.VPN
            override fun current(exitId: String) = true
            override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
                calls += "$revision ${address.host} $exitId"
                return SiteReading(SiteProbeOutcome.REPLY, 97L, 204)
            }
        }
        var active: SiteCheckSession = session(1)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val device = SiteCheck(scope, record).also { it.useSession(active) }
        val scene = ImageComposeScene(800, 655, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                SiteCheckWorkspace(
                    record,
                    listOf(record),
                    SiteCheckSource(readContext = { active.context }, readSession = { active }),
                    SiteCheckNavigation(onBack = {}),
                    retainedCheck = device,
                )
            }
        }
        try {
            repeat(6) { scene.frame() }
            val previous = scene.tag("site_measure").config[SemanticsActions.OnClick].action!!
            active = session(2)
            device.useSession(active)
            previous()
            assertTrue(calls.toString(), calls.isEmpty())
            repeat(5) { scene.frame() }
            val oldAddress = scene.tag("site_measure").config[SemanticsActions.OnClick].action!!
            device.edit("video.example")
            assertTrue(device.applyAddress())
            oldAddress()
            assertTrue(calls.toString(), calls.isEmpty())
            repeat(5) { scene.frame() }
            scene.invokeTag("site_measure")
            assertEquals(listOf("2 video.example a", "2 video.example b"), calls)
        } finally {
            scene.close()
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test fun summarySearchKeepsIndependentWordsAndOpensTheSameFrozenObservation() {
        val rows = (1..30).map { i ->
            TrafficEntry("id$i", "Плеер $i", "test$i.example", "Работа", i * 5L, i * 13L, false, 1712345000000L + i)
        }
        val source = mutableStateOf(rows)
        val names = mutableStateOf("Первая подпись")
        var chosen: TrafficEntry? = null
        val scene = ImageComposeScene(680, 644, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val name = names.value
                val summary = rememberTrafficSummary<TrafficEntry>(capture = { it.copy(route = name) }) { chosen = it }
                TrafficSummaryKey(summary, source.value, { it })
            }
        }
        try {
            repeat(3) { scene.frame() }
            names.value = "При открытии"
            repeat(3) { scene.frame() }
            scene.invokeTag("traffic_summary")
            source.value = emptyList()
            names.value = "После открытия"
            repeat(4) { scene.frame() }
            scene.tag("flow_summary_search").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("17 плеер"))
            repeat(5) { scene.frame() }
            scene.frame("summary-frozen-filter")
            scene.invokeTag("breakdown_group_0")
            scene.invokeTag("breakdown_back")
            assertEquals("17 плеер", scene.tag("flow_summary_search").config[SemanticsProperties.EditableText].text)
            scene.invokeTag("breakdown_group_0")
            scene.invokeTag("breakdown_entry_0")
            assertEquals(rows[16].copy(route = "При открытии"), chosen)
        } finally {
            scene.close()
        }
    }

    @Test fun aMovedNetworkKeepsTheOldReceiptUntilTheNewSocketsAreVisible() {
        val requests = mutableListOf<String>()
        val record = SiteObservation(
            "here", requireNotNull(SiteAddress.parse("news.example")),
            SiteRoute.VPN, "Работа", "Новости", 1712345000000L, 182, 0, false, port = 443, transport = "TCP"
        )
        fun session(name: String, revision: Long) = object : SiteCheckSession {
            override val context = SiteContext(1, BoostNetwork("link", name), revision)
            override val primary = SiteExit("a", "Германия")
            override val reserves = listOf(SiteExit("b", "Нидерланды"))
            override fun route(address: SiteAddress) = SiteRoute.VPN
            override fun current(exitId: String) = true
            override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
                requests += "$name-$exitId"
                return if (exitId == "a") {
                    SiteReading(
                        SiteProbeOutcome.TIMEOUT, 15000L, reached = SiteProbeStage.TLS,
                        timings = SiteTimings(15L, 78L, null)
                    )
                } else {
                    SiteReading(SiteProbeOutcome.REPLY, 97L, 204, timings = SiteTimings(17L, 58L, 22L))
                }
            }
        }
        var active: SiteCheckSession = session("Дома", 2L)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val device = SiteCheck(scope, record) { 1712345011000L }.also { it.useSession(active) }
        val scene = ImageComposeScene(1050, 852, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    SiteCheckWorkspace(
                        record,
                        listOf(record, record.copy(id = "prior", startedAtMs = 1712344760000L, download = 27131)),
                        SiteCheckSource(readContext = { active.context }, readSession = { active }),
                        SiteCheckNavigation(onBack = {}),
                        retainedCheck = device,
                    )
                }
            }
        }
        try {
            repeat(8) { scene.frame() }
            scene.invokeTag("site_fact_rule")
            scene.press("site_measure")
            assertEquals("Через резерв есть ответ", scene.label("site_status_title"))
            assertTrue(scene.label("site_socket_readout").contains("Таймаут на этапе HTTP"))
            scene.frame("site-timeout")
            scene.press("site_dial")
            assertEquals("HTTP 204 · 97 мс", scene.label("site_socket_readout"))
            scene.frame("site-phases")
            active = session("Рабочая сеть", 3L)
            device.useSession(active)
            repeat(6) { scene.frame() }
            assertEquals("Результат прошлого замера", scene.label("site_status_title"))
            scene.frame("site-stale")
            scene.invokeTag("site_use_current")
            assertEquals(listOf("Дома-a", "Дома-b"), requests)
            scene.invokeTag("site_measure")
            assertEquals(listOf("Дома-a", "Дома-b", "Рабочая сеть-a", "Рабочая сеть-b"), requests)
        } finally {
            scene.close()
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test fun offlineSiteWorkspaceShowsEvidenceWithoutStartingAnyMeasurement() {
        val source = SiteObservation(
            "local",
            requireNotNull(SiteAddress.parse("news.example")),
            SiteRoute.VPN, "Работа", "Новости", 1712345000000, 189, 29000, false
        )
        for (width in listOf(480, 1050)) {
            var back = false
            val scene = ImageComposeScene(width, 870, Density(1f, if (width < 500) 1.35f else 1f), coroutineContext = ui) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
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
                }
            }
            try {
                repeat(6) { scene.frame() }
                scene.frame("site-offline-" + width)
                val set = scene.tag("site_check_address").config[SemanticsActions.SetText].action!!
                assertTrue(set(AnnotatedString("https://")))
                repeat(4) { scene.frame() }
                scene.invokeTag("site_check_apply")
                repeat(3) { scene.frame() }
                assertEquals("Не удалось прочитать адрес", scene.label("site_status_title"))
                scene.frame("site-invalid-" + width)
                assertTrue(set(AnnotatedString("https://news.example/section?query=local")))
                repeat(3) { scene.frame() }
                scene.invokeTag("site_recent_local")
                assertEquals("Получены данные", scene.label("site_status_title"))
                scene.invokeTag("site_check_back")
                assertTrue(back)
            } finally {
                scene.close()
            }
        }
    }

    @Test fun summaryRemembersTheListAndOpensEveryGroupAtItsOwnStart() {
        val entries = (1..50).map { i ->
            TrafficEntry(
                "id" + i, if (i <= 25) "Браузер" else "Плеер", "test" + i + ".example", "Работа",
                1000L * i, 550L * i, true, 1712345000000L + i
            )
        }
        val scene = ImageComposeScene(765, 755, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                TrafficSummaryKey(rememberTrafficSummary<TrafficEntry> {}, entries, { it })
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("traffic_summary")
            scene.invokeTag("breakdown_group_0")
            assertTrue(scene.tag("traffic_summary_list").config[SemanticsActions.ScrollToIndex].action!!.invoke(18))
            repeat(7) { scene.frame() }
            assertTrue(scene.tag("breakdown_entry_15").boundsInRoot.height > 0)
            scene.invokeTag("breakdown_back")
            scene.invokeTag("breakdown_group_1")
            assertTrue(scene.tag("breakdown_total").boundsInRoot.height > 0)
            assertTrue(scene.tag("breakdown_entry_0").boundsInRoot.height > 0)
        } finally {
            scene.close()
        }
    }

    @Test fun compareTwoCassettesAndReturnToSelection() {
        fun slot(id: String, name: String, host: String) = ComparisonSlot(id, name, "Работа", "VLESS") {
            val json = """{"server":"$host","server_port":443,"type":"vless","uuid":"private","tls":{"enabled":true}}"""
            ProfileFacts.of(
                NormalizedOutbound("id", "main", "vless", json),
                1, null, "TUNNEL", false, false, false
            )
        }
        val slots = listOf(
            slot("nl", "Нидерланды", "nl.example"), slot("de", "Германия", "de.example"),
            slot("de2", "Резерв", "nl.example")
        ) +
            (1..40).map { slot("more" + it, "Дополнительный " + it, "other.example") }
        val scene = ImageComposeScene(924, 790, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompareProfiles("nl", slots) {}
            }
        }
        try {
            repeat(3) { scene.frame() }
            scene.frame("compare-choice")
            scene.invokeTag("compare_pick_de")
            assertTrue(scene.label("compare_count").contains("1 из"))
            scene.frame("compare-fields")
            scene.invokeTag("compare_swap")
            scene.invokeTag("compare_toggle")
            scene.frame("compare-all")
            scene.invokeTag("compare_back")
            scene.invokeTag("compare_pick_de2")
            assertTrue(scene.label("compare_count").contains("0 из"))
            scene.invokeTag("compare_back")
            assertTrue(scene.tag("compare_choices").config[SemanticsActions.ScrollToIndex].action!!.invoke(26))
            repeat(7) { scene.frame() }
            val before = scene.tag("compare_pick_more25").boundsInRoot
            assertTrue(before.height > 0)
            scene.invokeTag("compare_pick_more25")
            assertTrue(scene.label("compare_count").contains("1 из"))
            scene.invokeTag("compare_back")
            assertEquals(before.top, scene.tag("compare_pick_more25").boundsInRoot.top, 1f)
        } finally {
            scene.close()
        }
    }
}
