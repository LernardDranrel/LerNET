package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ObservedRoute
import androidx.compose.ui.text.AnnotatedString
import app.lernet.routing.*
import app.lernet.routing.policy.*
import app.lernet.ui.controls.*
import androidx.compose.ui.semantics.SemanticsActions
import java.io.File
import javax.imageio.ImageIO
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class StudioInteractionTest {
    private val dir = File("build/reports/ui/studio").apply { mkdirs() }
    private var time = 0L
    private fun ImageComposeScene.frame(name: String? = null, ms: Int = 50) {
        time += ms
        render(time * 1_000_000L).use { image ->
            if (name != null) requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use {
                dir.resolve("$name.png").writeBytes(it.bytes)
            }
        }
    }

    private fun ImageComposeScene.tag(name: String): SemanticsNode {
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        val nodes = semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
        return requireNotNull(nodes.singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == name }) {
            "$name missing in " + nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        }
    }

    private fun ImageComposeScene.pointer(event: PointerEventType, point: Offset, pressed: Boolean) {
        sendPointerEvent(event, point, timeMillis = time + 1, buttons = PointerButtons(isPrimaryPressed = pressed))
        frame(ms = 20)
    }

    private fun ImageComposeScene.press(name: String) {
        val point = tag(name).boundsInRoot.center
        pointer(PointerEventType.Move, point, false)
        pointer(PointerEventType.Press, point, true)
        pointer(PointerEventType.Release, point, false)
        repeat(3) { frame(ms = 100) }
    }

    private fun ImageComposeScene.invokeTag(name: String) {
        assertTrue(name, tag(name).config[SemanticsActions.OnClick].action!!.invoke())
        repeat(5) { frame() }
    }

    private fun ImageComposeScene.label(name: String) =
        tag(name).config[SemanticsProperties.Text].joinToString { it.text }

    private fun ImageComposeScene.pulseHeads(frame: String): Pair<Int?, Int?> {
        val strip = tag("traffic_conductors").boundsInRoot
        val image = ImageIO.read(dir.resolve("$frame.png"))
        // Only the moving heads are white. The copper and the resting LEDs stay tinted.
        fun head(top: Int, bottom: Int) = (strip.left.toInt() until strip.right.toInt()).firstOrNull { x ->
            (top until bottom).any { y ->
                val rgb = image.getRGB(x, y)
                (rgb shr 16 and 255) > 238 && (rgb shr 8 and 255) > 238 && (rgb and 255) > 238
            }
        }
        val mid = strip.center.y.toInt()
        return head(strip.top.toInt(), mid) to head(mid, strip.bottom.toInt())
    }

    @Test fun pulseScrubberFreezesMeasurementsAndCanFindTheLastInterruption() {
        var clock = 1_712_345_000_000L
        val trail = SessionTrail { clock }
        var sent = 0L
        var received = 0L
        repeat(112) { i ->
            val state = when (i) {
                in 20..29 -> VpnStatus.WAITING_NETWORK
                in 30..32 -> VpnStatus.CHECKING
                in 62..69 -> VpnStatus.RETRYING
                in 70..74 -> VpnStatus.RECONNECTING
                else -> VpnStatus.ONLINE
            }
            sent += if (i in 47..70) 290_000L else 16_000L + i % 4 * 1_500L
            received += when (i) {
                in 53..74 -> 0L
                in 4..15, in 90..103 -> 1_100_000L + (i % 5) * 28_000L
                else -> (i % 9) * 77_000L
            }
            trail.record(state, if (i < 75) "a" else "b", if (i < 75) 1L else 2L, sent, received)
            clock += 1_000
        }
        var journal = false
        val scene = ImageComposeScene(864, 746, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Column {
                        ConnectionPathStrip("Исходная сеть", "Работа", "Через VPN", {}, {}, {})
                        sessionMeterSlot(trail, { if (it == "a") "Нидерланды" else "Германия" }, { journal = true })?.invoke()
                    }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            // Advance the same clock that records the samples. Image encoding can take
            // longer than a pulse on a busy runner and must not age the measurement.
            trail.record(VpnStatus.ONLINE, "b", 2L, sent + 14_000L, received + 300_000L)
            clock += 600
            trail.record(VpnStatus.ONLINE, "b", 2L, sent + 54_000L, received + 800_000L)
            assertEquals(833_333L, trail.latest.value?.downBps)
            // Render through the interval. A single render after a jump may still present
            // the cached layer while Compose processes that frame's invalidation.
            repeat(9) { scene.frame(ms = 19) }
            scene.frame("pulse-a", 19)
            repeat(9) { scene.frame(ms = 19) }
            scene.frame("pulse-b", 19)
            val (upA, downA) = scene.pulseHeads("pulse-a")
            val (upB, downB) = scene.pulseHeads("pulse-b")
            assertTrue("Expected upload to move right, observed $upA then $upB",
                upA != null && upB != null && upB > upA + 80)
            assertTrue("Expected download to move left, observed $downA then $downB",
                downA != null && downB != null && downB < downA - 80)
            repeat(12) { scene.frame() }
            scene.frame("pulse-ended")
            repeat(3) { scene.frame() }
            scene.frame("pulse-idle")
            assertEquals(null to null, scene.pulseHeads("pulse-ended"))
            assertTrue("No new sample should leave the conductors still after a pulse",
                dir.resolve("pulse-ended.png").readBytes().contentEquals(dir.resolve("pulse-idle.png").readBytes()))
            scene.press("session_meter")
            scene.frame("history-latest")
            assertEquals(VpnStatus.ONLINE.text, scene.label("session_status"))
            trail.record(VpnStatus.OFF, null)
            scene.frame()
            assertEquals(VpnStatus.ONLINE.text, scene.label("session_status"))
            scene.invokeTag("session_previous")
            assertEquals("Смена выхода · Нидерланды → Германия", scene.label("session_exit"))
            scene.frame("history-switch")
            scene.invokeTag("session_previous")
            assertEquals(VpnStatus.RECONNECTING.text, scene.label("session_status"))
            val slider = scene.tag("session_chart").config[SemanticsActions.SetProgress].action!!
            val offline = trail.snapshot().indexOfFirst { it.status == VpnStatus.WAITING_NETWORK }
            assertTrue(offline >= 0)
            assertTrue(slider(offline.toFloat()))
            repeat(3) { scene.frame() }
            assertEquals(VpnStatus.WAITING_NETWORK.text, scene.label("session_status"))
            assertEquals("Состояние длилось · 10 с", scene.label("session_duration"))
            scene.frame("history-wait")
            scene.invokeTag("session_refresh")
            assertEquals(VpnStatus.OFF.text, scene.label("session_status"))
            scene.invokeTag("session_journal")
            assertTrue(journal)
        } finally { scene.close() }
    }

    @Test fun summarizeAFilteredBatchEvenWhenTheLiveJournalIsReplaced() {
        val entries = listOf(
            TrafficEntry("one", "Браузер", "news.example", "Работа", 290228, 1856100, true, 1712345000000),
            TrafficEntry("two", "Браузер", "mail.example", "Напрямую", 5708, 0, false, 1712344000000),
            TrafficEntry("three", "Плеер", "radio.example", "Напрямую", 18050, 789101, true, 1712346000000),
        )
        val source = mutableStateOf(entries)
        var selected: TrafficEntry? = null
        val scene = ImageComposeScene(855, 795, Density(1f, 1.12f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val summary = rememberTrafficSummary<TrafficEntry> { selected = it }
                if (source.value.isNotEmpty()) TrafficSummaryKey(summary, source.value, { it })
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("traffic_summary")
            source.value = emptyList()
            scene.frame("summary-apps")
            assertTrue(scene.label("breakdown_total").contains("· 3"))
            scene.invokeTag("breakdown_ROUTE")
            scene.frame("summary-exits")
            scene.invokeTag("breakdown_group_0")
            scene.frame("summary-drill")
            scene.invokeTag("breakdown_back")
            scene.invokeTag("breakdown_DESTINATION")
            scene.invokeTag("breakdown_group_0")
            scene.invokeTag("breakdown_entry_0")
            assertSame(entries.first(), selected)
        } finally { scene.close() }
    }

    @Test fun aRouteUsesTheSampleDnsAndCanCompareTheSameIpAtTwoTimes() {
        val before = NetworkSnapshot(platform = "Windows", startedAt = 1710938522000,
            adapters = listOf(ObservedAdapter("a", 9, "Wi-Fi", up = true, dns = listOf("198.51.100.35")),
                ObservedAdapter("b", 10, "Работа", up = true)),
            routes = listOf(ObservedRoute("0.0.0.0/0", "192.0.2.1", "a", 9, 0, 25)))
        val after = before.copy(startedAt = before.startedAt + 93000, finishedAt = before.finishedAt + 93000, baseline = before,
            routes = before.routes + ObservedRoute("198.51.100.0/24", "192.0.2.2", "b", 10, 5, 65))
        val scene = ImageComposeScene(574, 1040, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { androidx.compose.foundation.layout.Column { SnapshotRoutePanel(after) } }
            }
        }
        try {
            repeat(3) { scene.frame() }
            scene.invokeTag("snapshot_dns_example")
            scene.invokeTag("snapshot_run")
            scene.invokeTag("snapshot_alternatives")
            assertEquals("Приоритет по таблице", scene.label("path_reason_0"))
            assertEquals("Есть более точное правило", scene.label("path_reason_1"))
            scene.frame("path-now")
            scene.invokeTag("snapshot_earlier_true")
            scene.frame("path-before")
            assertEquals("Приоритет по таблице", scene.label("path_reason_0"))
            assertTrue(runCatching { scene.tag("path_reason_1") }.isFailure)
        } finally { scene.close() }
    }

    @Test fun aRepeatedProbeHighlightsAChangedRouteInTheSameDraft() {
        val memory = PcbProbeMemory()
        var deny = false
        var selected: PolicyRoutePreview? = null
        val scene = ImageComposeScene(856, 798, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                PcbPacketDialog(emptyList(), {
                    val rules = listOf(
                        RuleNode(id = "special", parentId = null, enabled = true, sortIndex = 0,
                            action = if (deny) RouteAction.BLOCK else RouteAction.PROXY,
                            match = RuleMatch(domains = listOf("chat.example"))),
                        RuleNode(id = "else", parentId = null, enabled = true, sortIndex = 1,
                            action = RouteAction.DIRECT, match = RuleMatch()))
                    BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.WINDOWS)
                }, { selected = it }, {}, memory)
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
        } finally { scene.close() }
    }

    @Test fun addressCopyAndExplicitAuthenticatedCopyUseDifferentContracts() {
        val proxy = app.lernet.config.net.LocalProxyAccess(2080, "client", "test@only")
        val copied = mutableListOf<String>()
        val scene = ImageComposeScene(420, 690, Density(1f, 1.4f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RunningProxyPanel(proxy) { copied.add(it) }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("proxy_copy_address")
            scene.invokeTag("proxy_copy_url")
            assertEquals(listOf("127.0.0.1:2080", "http://client:test%40only@127.0.0.1:2080"), copied)
        } finally { scene.close() }
    }

    @Test fun offlineSiteWorkspaceShowsEvidenceWithoutStartingAnyMeasurement() {
        val source = app.lernet.engine.site.SiteObservation("local",
            requireNotNull(app.lernet.engine.site.SiteAddress.parse("news.example")),
            app.lernet.engine.site.SiteRoute.VPN, "Работа", "Новости", 1712345000000, 189, 29000, false)
        for (width in listOf(480, 1050)) {
            var back = false
            val scene = ImageComposeScene(width, 870, Density(1f, if (width < 500) 1.35f else 1f)) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        SiteCheckWorkspace(source, listOf(source), { null }, { error("Offline session opened") },
                            { back = true }, onOpenJournal = {})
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
            } finally { scene.close() }
        }
    }

    @Test fun traceImportKeepsBadTextForCorrectionAndReturnsToTheJournal() {
        var journal = false
        val scene = ImageComposeScene(730, 810, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { TraceSurface({}, { journal = true }) {} }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("trace_origin_server")
            scene.invokeTag("trace_guide")
            scene.frame("trace-inbox")
            scene.invokeTag("trace_exit_journal")
            assertTrue(journal)
            scene.invokeTag("trace_import")
            val set = scene.tag("trace_import_text").config[SemanticsActions.SetText].action!!
            assertTrue(set(AnnotatedString("example.org")))
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_import_confirm")
            assertEquals("example.org", scene.tag("trace_import_text").config[SemanticsProperties.EditableText].text)
            scene.frame("trace-invalid")
            assertTrue(scene.tag("trace_import_text").config[SemanticsActions.SetText].action!!(
                AnnotatedString("1  192.0.2.1  2 ms\n2  * * *\n3  192.0.2.42  18 ms")))
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_import_confirm")
            assertTrue(scene.label("trace_hops_summary").contains("Без ответа · 1"))
            scene.frame("trace-open")
        } finally { scene.close() }
    }

    @Test fun summaryRemembersTheListAndOpensEveryGroupAtItsOwnStart() {
        val entries = (1..50).map { i ->
            TrafficEntry("id" + i, if (i <= 25) "Браузер" else "Плеер", "test" + i + ".example", "Работа",
                1000L * i, 550L * i, true, 1712345000000L + i)
        }
        val scene = ImageComposeScene(765, 755, Density(1f)) {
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
        } finally { scene.close() }
    }

    @Test fun compareTwoCassettesAndReturnToSelection() {
        fun slot(id: String, name: String, host: String) = ComparisonSlot(id, name, "Работа", "VLESS") {
            val json = """{"server":"$host","server_port":443,"type":"vless","uuid":"private","tls":{"enabled":true}}"""
            app.lernet.config.model.ProfileFacts.of(app.lernet.config.model.NormalizedOutbound("id", "main", "vless", json),
                1, null, "TUNNEL", false, false, false)
        }
        val slots = listOf(slot("nl", "Нидерланды", "nl.example"), slot("de", "Германия", "de.example"),
            slot("de2", "Резерв", "nl.example")) +
            (1..40).map { slot("more" + it, "Дополнительный " + it, "other.example") }
        val scene = ImageComposeScene(924, 790, Density(1f)) {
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
        } finally { scene.close() }
    }
}
