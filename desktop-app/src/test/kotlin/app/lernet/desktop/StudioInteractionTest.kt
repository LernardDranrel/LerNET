package app.lernet.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ProfileFacts
import app.lernet.config.net.LocalProxyAccess
import app.lernet.desktop.expert.BranchRuleInspector
import app.lernet.desktop.expert.DesktopBranchWorkspace
import app.lernet.desktop.expert.DesktopRuleBranches
import app.lernet.desktop.expert.ExpertRuleEditor
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ObservedRoute
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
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
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionJson
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkChoice
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.ConnectionPathStrip
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.JournalMoment
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.controls.PcbAddress
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbDirectory
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbLocatorDialog
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.RouteDecisionButton
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RouteValueEditor
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SessionHistoryDialog
import app.lernet.ui.controls.SimulationNetworkEditor
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.controls.SnapshotRoutePanel
import app.lernet.ui.controls.TraceWorkspace
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.readablePcbCamera
import app.lernet.ui.controls.rememberPcbPanelHeight
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.controls.sessionMeterSlot
import app.lernet.ui.routes.RouteMapHop
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** No screenshots or interactions in the review should enumerate the host's programme list. */
internal object ReviewPrograms : ProgramSource {
    override fun current() = listOf(
        WindowsAppEntry("Почта", File("C:\\Tools\\Mail.exe"), running = true),
        WindowsAppEntry("Плеер", File("D:\\Media\\Player.exe"), running = true),
        WindowsAppEntry("Монтаж", File("D:\\Video\\Studio.exe"), running = true),
    )
    override fun entries() = listOf(
        WindowsAppEntry("Архив", File("C:\\Backup\\!Archive.exe"), installed = true),
        WindowsAppEntry("Другая копия", File("D:\\Lab\\Mail.exe"), installed = true),
    )
    override fun icon(entry: WindowsAppEntry) = null
    override fun choose() = File("C:\\Tools\\My Window.exe")
}

@OptIn(ExperimentalComposeUiApi::class)
class StudioInteractionTest {
    private val dir = File("build/reports/ui/studio").apply { mkdirs() }

    // A real window returns from IO on its UI thread. Unconfined can instead write state on the worker during a frame.
    private val ui = StandardTestDispatcher()
    private var time = 0L

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun ImageComposeScene.frame(name: String? = null, ms: Int = 50) {
        time += ms
        ui.scheduler.advanceTimeBy(ms.toLong())
        ui.scheduler.runCurrent()
        render(time * 1_000_000L).use { image ->
            if (name != null) {
                requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use {
                    dir.resolve("$name.png").writeBytes(it.bytes)
                    recordFrame("$name.png", this)
                }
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

    /** Deliver changes from the IO worker before reading the lazy rows. Never retry a click. */
    private fun ImageComposeScene.awaitTag(wanted: String) {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            Snapshot.sendApplyNotifications()
            frame()
            if (runCatching { tag(wanted) }.isSuccess) return
            Thread.sleep(8)
        } while (System.nanoTime() < deadline)
        tag(wanted)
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
        val firstName = SessionTrail.ExitName.of("Нидерланды")
        val secondName = SessionTrail.ExitName.of("Германия")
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
            trail.record(
                state, if (i < 75) "a" else "b", if (i < 75) 1L else 2L, sent, received,
                if (i < 75) firstName else secondName
            )
            clock += 1_000
        }
        var journal: Long? = null
        val scene = ImageComposeScene(864, 746, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        ConnectionPathStrip("Исходная сеть", "Работа", "Через VPN", {}, {}, {})
                        sessionMeterSlot(trail, { error("Missing selected time") }, { journal = it })?.invoke()
                    }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            // Advance the same clock that records the samples. Image encoding can take
            // longer than a pulse on a busy runner and must not age the measurement.
            trail.record(VpnStatus.ONLINE, "b", 2L, sent + 14_000L, received + 300_000L, secondName)
            clock += 600
            trail.record(VpnStatus.ONLINE, "b", 2L, sent + 54_000L, received + 800_000L, secondName)
            assertEquals(833_333L, trail.latest.value?.downBps)
            // Render through the interval. A single render after a jump may still present
            // the cached layer while Compose processes that frame's invalidation.
            repeat(9) { scene.frame(ms = 19) }
            scene.frame("pulse-a", 19)
            repeat(9) { scene.frame(ms = 19) }
            scene.frame("pulse-b", 19)
            val (upA, downA) = scene.pulseHeads("pulse-a")
            val (upB, downB) = scene.pulseHeads("pulse-b")
            assertTrue(
                "Expected upload to move right, observed $upA then $upB",
                upA != null && upB != null && upB > upA + 80
            )
            assertTrue(
                "Expected download to move left, observed $downA then $downB",
                downA != null && downB != null && downB < downA - 80
            )
            repeat(12) { scene.frame() }
            scene.frame("pulse-ended")
            repeat(3) { scene.frame() }
            scene.frame("pulse-idle")
            assertEquals(null to null, scene.pulseHeads("pulse-ended"))
            assertTrue(
                "No new sample should leave the conductors still after a pulse",
                dir.resolve("pulse-ended.png").readBytes().contentEquals(dir.resolve("pulse-idle.png").readBytes())
            )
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
            assertFalse(slider(Float.NaN))
            assertFalse(slider(Float.NEGATIVE_INFINITY))
            assertEquals(VpnStatus.RECONNECTING.text, scene.label("session_status"))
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
            val end = trail.snapshot().last().timeMs
            assertEquals(end, journal)
            val filter = JournalMoment(checkNotNull(journal))
            assertTrue(filter.includes(end - 30_000L) && filter.includes(end + 30_000L))
            assertTrue(!filter.includes(0L) && !filter.includes(end - 30_001L) && !filter.includes(end + 30_001L))
        } finally {
            scene.close()
        }
    }

    @Test fun theRenderedMarkerAndTheTimeUnderThePointerAgreeAtAnEdgeAndAtCoincidentEvents() {
        var clock = 1_755_153_600_000L
        var near: Long? = null
        val trail = SessionTrail { clock }
        trail.record(VpnStatus.ONLINE, "first", exitName = SessionTrail.ExitName.of("Берлин"))
        clock += 7_500
        trail.record(VpnStatus.CHECKING, "first", exitName = SessionTrail.ExitName.of("Берлин"))
        trail.record(VpnStatus.WAITING_NETWORK, null)
        clock += 2_500
        trail.record(VpnStatus.RECONNECTING, "first")
        val scene = ImageComposeScene(920, 955, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                SessionHistoryDialog(trail, null, openNear = { near = it }) {}
            }
        }
        try {
            repeat(4) { scene.frame() }
            fun read(fraction: Float, status: VpnStatus) {
                val bounds = scene.tag("session_chart").boundsInRoot
                val point = Offset(bounds.left + 2f + fraction * (bounds.width - 4f), bounds.center.y)
                scene.pointer(PointerEventType.Press, point, true)
                scene.pointer(PointerEventType.Release, point, false)
                repeat(3) { scene.frame() }
                assertEquals(status.text, scene.label("session_status"))
            }
            read(.5f, VpnStatus.ONLINE)
            read(.75f, VpnStatus.WAITING_NETWORK)
            scene.invokeTag("session_previous")
            assertEquals(VpnStatus.CHECKING.text, scene.label("session_status"))
            read(1f, VpnStatus.RECONNECTING)
            clock += 1_000
            trail.record(VpnStatus.OFF, null)
            clock += 1_000
            trail.record(VpnStatus.ONLINE, "first", exitName = SessionTrail.ExitName.of("Рига"))
            scene.invokeTag("session_refresh")
            assertEquals("Выход · Рига", scene.label("session_exit"))
            scene.frame("windows-history-reused-new")
            read(.30f, VpnStatus.ONLINE)
            assertEquals("Выход · Берлин", scene.label("session_exit"))
            scene.frame("windows-history-reused-old")
            scene.invokeTag("session_journal")
            assertEquals(1_755_153_600_000L, near)
        } finally {
            scene.close()
        }
    }

    @Test fun compareStartsByPolicyInAFrozenSampleAndFollowTheOriginalConnection() {
        val base = 1_755_153_600_000L
        val rows = (0..35).map { i ->
            TrafficEntry(
                "row$i", if (i % 3 == 0) "Браузер" else "Музыка", "radio.example", "Работа",
                300, if (i == 0 || i == 2) 0 else 2048, false, base - i * 18_000L,
                policyRevision = if (i < 3) 24 else 23, failed = i == 2
            )
        }
        val source = mutableStateOf(rows)
        var selected: TrafficEntry? = null
        val scene = ImageComposeScene(920, 955, Density(1f, 1.1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val summary = rememberTrafficSummary<TrafficEntry> { selected = it }
                TrafficSummaryKey(summary, source.value, { it })
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("traffic_summary")
            source.value = emptyList()
            scene.invokeTag("breakdown_REVISION")
            scene.invokeTag("breakdown_compare")
            scene.invokeTag("period_minutes_1")
            val latest = scene.label("period_range")
            scene.frame("summary-periods")
            val bounds = scene.tag("period_chart").boundsInRoot
            val point = Offset(bounds.left + bounds.width * .875f, bounds.center.y)
            scene.pointer(PointerEventType.Press, point, true)
            scene.pointer(PointerEventType.Release, point, false)
            repeat(4) { scene.frame() }
            assertNotEquals(latest, scene.label("period_range"))
            scene.invokeTag("period_newer")
            assertEquals(latest, scene.label("period_range"))
            assertTrue(scene.tag("period_list").config[SemanticsActions.ScrollToIndex].action!!.invoke(5))
            repeat(4) { scene.frame() }
            scene.invokeTag("period_group_0")
            assertEquals("Версия 24", scene.label("period_title"))
            scene.frame("summary-period-details")
            scene.invokeTag("period_back")
            assertTrue(scene.tag("period_list").config[SemanticsActions.ScrollToIndex].action!!.invoke(0))
            repeat(4) { scene.frame() }
            assertEquals(latest, scene.label("period_range"))
            assertTrue(scene.tag("period_list").config[SemanticsActions.ScrollToIndex].action!!.invoke(5))
            repeat(4) { scene.frame() }
            scene.invokeTag("period_group_0")
            assertEquals("Версия 24", scene.label("period_title"))
            scene.invokeTag("period_entry_0_0")
            assertSame(rows.first(), selected)
        } finally {
            scene.close()
        }
    }

    @Test fun summarizeAFilteredBatchEvenWhenTheLiveJournalIsReplaced() {
        val entries = listOf(
            TrafficEntry("one", "Браузер", "news.example", "Работа", 290228, 1856100, true, 1712345000000),
            TrafficEntry("two", "Браузер", "mail.example", "Напрямую", 5708, 0, false, 1712344000000),
            TrafficEntry("three", "Плеер", "radio.example", "Напрямую", 18050, 789101, true, 1712346000000),
        )
        val source = mutableStateOf(entries)
        var selected: TrafficEntry? = null
        val scene = ImageComposeScene(855, 795, Density(1f, 1.12f), coroutineContext = ui) {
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
        } finally {
            scene.close()
        }
    }

    @Test fun aRouteUsesTheSampleDnsAndCanCompareTheSameIpAtTwoTimes() {
        val before = NetworkSnapshot(
            platform = "Windows", startedAt = 1710938522000,
            adapters = listOf(
                ObservedAdapter("a", 9, "Wi-Fi", up = true, dns = listOf("198.51.100.35")),
                ObservedAdapter("b", 10, "Работа", up = true)
            ),
            routes = listOf(ObservedRoute("0.0.0.0/0", "192.0.2.1", "a", 9, 0, 25))
        )
        val after = before.copy(
            startedAt = before.startedAt + 93000, finishedAt = before.finishedAt + 93000, baseline = before,
            routes = before.routes + ObservedRoute("198.51.100.0/24", "192.0.2.2", "b", 10, 5, 65)
        )
        val scene = ImageComposeScene(574, 1040, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { Column { SnapshotRoutePanel(after) } }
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
        } finally {
            scene.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun changingTheBranchSearchInvalidatesOldHitsEvenBeforeTheNextFrame() {
        fun rule(id: String) = PolicyNode(
            id, title = "Вход", target = PolicyTarget.Block,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("$id.office.example"))))
        )
        val tree = PolicyTree(PolicyScope.Device, listOf(rule("employees"), rule("guests")))
        val branches = DesktopRuleBranches(tree)
        val selected = mutableListOf<String?>()
        val scene = ImageComposeScene(966, 735, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopBranchWorkspace(
                    tree, branches, null, onSelect = { selected += it?.id },
                    targetName = { "Блок" }, inactiveReason = { null }, canAdd = { true }, add = {},
                    move = { _, _ -> }, arrange = {}, edit = {}, scopePicker = {},
                    compilePacket = { error("Unrequested test") }, inspector = { _, _, _, _ -> },
                )
            }
        }
        try {
            fun open() {
                scene.invokeTag("branch-workspace-menu")
                scene.invokeTag("branch-search")
            }
            fun show(term: String) {
                scene.changeText("branch-search-field", term)
                repeat(5) { scene.frame() }
            }
            repeat(5) { scene.frame() }
            open()
            show("office.example")
            val old = scene.action("branch-search-result:employees")
            scene.changeText("branch-search-field", "guests.")
            old()
            assertTrue(selected.isEmpty())
            repeat(5) { scene.frame() }
            val guest = scene.action("branch-search-result:guests")
            scene.frame("windows-branch-search-verified")
            scene.action("branch-search-close")()
            guest()
            assertTrue(selected.isEmpty())
            repeat(5) { scene.frame() }
            open()
            show("office.example")
            val guests = scene.action("branch-search-result:guests")
            guests()
            guests()
            assertEquals(listOf("guests"), selected)
            repeat(5) { scene.frame() }
            open()
            show("employees.")
            val retired = scene.action("branch-search-result:employees")
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            retired()
            assertEquals(listOf("guests", "employees"), selected)
        } finally {
            scene.close()
        }
    }

    @Test
    fun aBranchWithTheSameLabelStaysBoundToTheCurrentPolicy() {
        val rule = PolicyNode("desk", title = "Приложения", target = PolicyTarget.Block)
        val tree = PolicyTree(PolicyScope.Device, listOf(rule))
        val branches = DesktopRuleBranches(tree)
        val selected = mutableListOf<Pair<Int, String?>>()
        val revision = mutableStateOf(1)
        val scene = ImageComposeScene(960, 720, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val shown = revision.value
                DesktopBranchWorkspace(
                    tree, branches, null, onSelect = { selected += shown to it?.id },
                    targetName = { "Блок" }, inactiveReason = { null }, canAdd = { true }, add = {},
                    move = { _, _ -> }, arrange = {}, edit = {}, scopePicker = {},
                    compilePacket = { error("Unrequested test") }, inspector = { _, _, _, _ -> },
                )
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("branch-list-open")
            scene.tag("branch-list-node:desk")
            revision.value = 2
            Snapshot.sendApplyNotifications()
            repeat(4) { scene.frame() }
            scene.invokeTag("branch-list-node:desk")
            assertEquals(listOf(2 to "desk"), selected)
        } finally {
            scene.close()
        }
    }

    @Test fun editingTheActiveWindowsProcessConditionPreservesSpacesAndRejectsAnAccidentalPath() {
        val conditions = mutableStateOf(RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.PROCESS))))
        val scene = ImageComposeScene(690, 776, Density(1f, 1.2f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteConditionsEditor(conditions.value, { conditions.value = it }, ConditionKind.entries)
                    }
                }
            }
        }
        try {
            fun input(value: String) {
                assertTrue(scene.tag("pattern_input").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
                repeat(4) { scene.frame() }
            }
            repeat(4) { scene.frame() }
            scene.press("pattern_add")
            input("C:\\Program Files\\Work App.exe")
            assertTrue(scene.tag("pattern_apply").config.contains(SemanticsProperties.Disabled))
            scene.frame("windows-process-path")
            input("Beta.exe")
            assertFalse(scene.tag("pattern_apply").config.contains(SemanticsProperties.Disabled))
            input("Work App.exe\nTools, Ltd.exe")
            scene.invokeTag("pattern_apply")
            assertEquals(listOf("Work App.exe", "Tools, Ltd.exe"), conditions.value.blocks.single().values)
            scene.invokeTag("pattern_value_1")
            scene.invokeTag("pattern_except_true")
            scene.invokeTag("pattern_apply")
            scene.frame("windows-process-and-or")
            scene.invokeTag("condition-split-0")
            scene.invokeTag("condition-split-accept")
            assertEquals(MatchJoin.AND, conditions.value.join)
            assertEquals(listOf("!Tools, Ltd.exe"), conditions.value.blocks.last().values)
        } finally {
            scene.close()
        }
    }

    @Test fun geoRulesAndTheObservedCountryAreDifferentChoicesOnWindows() {
        val rule = mutableStateOf(ConditionBlock(ConditionKind.GEOIP))
        val localOnly = mutableStateOf(ConditionBlock(ConditionKind.PRIVATE, listOf("private")))
        val fact = mutableStateOf<String?>(null)
        val scene = ImageComposeScene(670, 692, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteConditionBlockEditor(rule.value, { rule.value = it }, {})
                        RouteConditionBlockEditor(localOnly.value, { localOnly.value = it }, {})
                        DestinationCountry(fact.value) { fact.value = it }
                    }
                }
            }
        }
        try {
            fun find(value: String) {
                scene.tag("country_query").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value))
                repeat(4) { scene.frame() }
            }
            repeat(4) { scene.frame() }
            scene.press("country_!private")
            assertEquals(listOf("!private"), localOnly.value.values)
            scene.press("country_open")
            find("Нидерланды")
            scene.invokeTag("country_item_nl")
            scene.invokeTag("country_mode_EXCLUDE")
            find("ОАЭ")
            scene.invokeTag("country_item_ae")
            scene.frame("windows-country-catalog")
            scene.invokeTag("country_apply")
            assertEquals(listOf("nl", "!ae"), rule.value.values)
            scene.invokeTag("country_fact")
            find("DE")
            scene.invokeTag("country_item_de")
            assertEquals("DE", fact.value)
        } finally {
            scene.close()
        }
    }

    @Test fun startupRetryHonoursTheSavedSwitchAndAProfileCanGoBackToItsSharedMode() {
        val dir = Files.createTempDirectory("lernet-sign-in-controls")
        val store = DesktopStore(dir)
        val outbound = StoredOutbound(
            "office-exit", "proxy", "socks",
            """{"type":"socks","server":"office.example","server_port":1080}"""
        )
        val office = StoredProfile("office", "Почта", "JSON_PASTE", listOf(outbound), outbound.id, modeOverride = "FULL_VPN")
        store.save(StoredState(profiles = listOf(office), selectedProfileId = office.id, mode = "PROXY", autostart = false))
        val calls = CopyOnWriteArrayList<Boolean>()
        val gate = CountDownLatch(1)
        val controller = DesktopController(store, signInSync = {
            calls.add(it)
            if (calls.size == 1) {
                WindowsAutostart.Outcome.Failed("Системная служба недоступна. Повторите попытку.")
            } else {
                check(gate.await(18, TimeUnit.SECONDS))
                WindowsAutostart.Outcome.Done
            }
        })
        val locked = mutableStateOf(true)
        val scene = ImageComposeScene(664, 856, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Settings(
                        controller.state.collectAsState().value.saved, controller, { error("No elevation") },
                        locked = locked.value
                    )
                }
            }
        }
        fun await(tag: String) {
            val end = System.nanoTime() + 8_000_000_000L
            do {
                scene.frame()
                if (runCatching { scene.tag(tag) }.isSuccess) return
                Thread.sleep(12)
            } while (System.nanoTime() < end)
            scene.tag(tag)
        }
        try {
            controller.syncAutostart()
            await("settings_open_integration")
            scene.invokeTag("settings_open_integration")
            await("retry_autostart")
            scene.frame("windows-startup-retry")
            scene.press("retry_autostart")
            await("startup_pending")
            assertTrue(runCatching { scene.tag("retry_autostart") }.isFailure)
            assertFalse(controller.state.value.saved.autostart)
            gate.countDown()
            await("startup_done")
            assertEquals(listOf(false, false), calls.toList())
            assertEquals("Запуск при входе выключен", scene.label("startup_done"))
            assertTrue(controller.state.value.message.isBlank())
            scene.frame("windows-startup-confirmed")
            scene.press("settings_back")
            scene.invokeTag("settings_open_runtime")
            assertTrue(scene.tag("mode_follow_global").config.contains(SemanticsProperties.Disabled))
            assertFalse(controller.clearModeOverride(office.copy(name = "Старая почта")))
            assertEquals("FULL_VPN", controller.state.value.saved.profiles.single().modeOverride)
            locked.value = false
            repeat(3) { scene.frame() }
            scene.frame("windows-mode-profile")
            scene.invokeTag("mode_follow_global")
            assertTrue(runCatching { scene.tag("mode_follow_global") }.isFailure)
            assertEquals("PROXY", store.load().mode)
            assertNull(store.load().profiles.single().modeOverride)
        } finally {
            gate.countDown()
            scene.close()
            controller.close()
        }
    }

    @Test fun anExceptionFollowsTheFileNameExactlyAndTheCatalogueKeepsLiteralNames() {
        val dir = Files.createTempDirectory("lernet-exception-list")
        val store = DesktopStore(dir)
        store.save(StoredState(bypassApps = listOf("mail.exe")))
        val controller = DesktopController(store)
        val scene = ImageComposeScene(590, 866, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    val saved = controller.state.collectAsState().value.saved
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(saved.bypassApps, false, controller::setBypassApps, Modifier.fillMaxSize())
                    }
                }
            }
        }
        fun await(tag: String) = scene.awaitTag(tag)
        fun type(name: String, raw: String) {
            assertTrue(scene.tag(name).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(raw)))
            repeat(5) { scene.frame() }
        }
        fun current() = DesktopStore(dir).load().bypassApps
        try {
            repeat(6) { scene.frame() }
            await("program_Mail.exe")
            val checked = SemanticsProperties.ToggleableState
            assertEquals(ToggleableState.On, scene.tag("program_Mail.exe").config[checked])
            assertEquals(ToggleableState.Off, scene.tag("program_mail.exe").config[checked])
            scene.frame("windows-programs-case")
            scene.press("program_Mail.exe")
            assertEquals(listOf("Mail.exe", "mail.exe"), current())
            scene.invokeTag("program_mail.exe")
            assertEquals(listOf("Mail.exe"), current())
            scene.invokeTag("programs_name")
            type("programs_filename", "C:\\Games\\My Game.exe")
            assertTrue(scene.tag("programs_add").config.contains(SemanticsProperties.Disabled))
            scene.frame("windows-programs-name")
            scene.invokeTag("programs_use_name")
            scene.invokeTag("programs_add")
            assertEquals(listOf("Mail.exe", "My Game.exe"), current())
            scene.invokeTag("programs_choose")
            scene.invokeTag("program-INSTALLED")
            await("program-item-1")
            assertTrue(runCatching { scene.tag("program-path-true") }.isFailure)
            assertEquals(ToggleableState.On, scene.tag("program-item-1").config[checked])
            scene.invokeTag("program-item-0")
            scene.invokeTag("program-SELECTED")
            scene.frame("windows-programs-choices")
            scene.invokeTag("program-apply")
            val all = listOf("!Archive.exe", "Mail.exe", "My Game.exe")
            assertEquals(all, current())
            assertFalse(controller.setBypassApps(emptyList(), expected = listOf("Mail.exe")))
            assertFalse(controller.setBypassApps(all + "D:\\Other\\Mail.exe"))
            type("programs_search", "arc")
            scene.invokeTag("programs_reset")
            scene.invokeTag("programs_reset_cancel")
            assertEquals(all, current())
            scene.invokeTag("programs_reset")
            scene.invokeTag("programs_reset_confirm")
            assertTrue(current().isEmpty())
        } finally {
            scene.close()
            controller.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun removingTheLastFilteredProgramDoesNotMoveTheNextOneUnderTheMouse() {
        val absent = "Unavailable Studio 2027 for Windows x86_64.exe"
        val original = listOf("Mail.exe", absent)
        val exceptions = mutableStateOf(original)
        val scene = ImageComposeScene(548, 868, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(exceptions.value, false, { next, previous ->
                            check(previous == exceptions.value)
                            exceptions.value = next.toList()
                            true
                        }, Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            scene.awaitTag("program_Studio.exe")
            scene.invokeTag("programs_exceptions")
            fun search(query: String) {
                val input = scene.tag("programs_search").config[SemanticsActions.SetText].action
                assertTrue(checkNotNull(input).invoke(AnnotatedString(query)))
                repeat(4) { scene.frame() }
            }
            search("player")
            assertTrue(scene.label("programs_status").startsWith("В исключениях нет совпадений"))
            scene.frame("windows-programs-filtered-empty")
            search("")
            fun rows() = original.map { scene.tag("program_$it").boundsInRoot }
            val before = rows()
            scene.frame("windows-programs-review-before")
            scene.press("program_Mail.exe")
            assertEquals(listOf(absent), exceptions.value)
            assertEquals(before, rows())
            scene.press("program_$absent")
            assertTrue(exceptions.value.isEmpty())
            scene.frame("windows-programs-review-after")
            assertEquals(before, rows())
            scene.press("program_Mail.exe")
            assertEquals(listOf("Mail.exe"), exceptions.value)
            scene.invokeTag("programs_exceptions")
            assertTrue(runCatching { scene.tag("program_$absent") }.isFailure)
            scene.tag("program_Studio.exe")
        } finally {
            scene.close()
        }
    }

    @Test fun aSecondClickOnTheSameProgramDoesNotChangeTheNeighbour() {
        val exceptions = mutableStateOf(emptyList<String>())
        val scene = ImageComposeScene(548, 834, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(exceptions.value, false, { next, previous ->
                            check(previous == exceptions.value)
                            exceptions.value = next.toList()
                            true
                        }, Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            val names = listOf("Mail.exe", "Player.exe", "Studio.exe")
            scene.awaitTag("program_Studio.exe")
            repeat(4) { scene.frame() }
            fun rows() = names.map { scene.tag("program_$it").boundsInRoot }
            val before = rows()
            scene.frame("windows-programs-all")
            scene.press("program_Studio.exe")
            assertEquals(listOf("Studio.exe"), exceptions.value)
            scene.frame("windows-programs-exception")
            assertEquals(before, rows())
            val point = before.last().center
            scene.pointer(PointerEventType.Press, point, true)
            scene.pointer(PointerEventType.Release, point, false)
            repeat(4) { scene.frame() }
            assertEquals(emptyList<String>(), exceptions.value)
            assertEquals(before, rows())
        } finally {
            scene.close()
        }
    }

    @Test fun refreshingTheRunningListKeepsRowsWhileReadingAndAfterFailure() {
        checkListRefresh(548, 868, 1.15f)
        checkListRefresh(360, 1270, 1.65f)
    }

    private fun checkListRefresh(width: Int, height: Int, font: Float) {
        val suffix = if (width < 400) "-narrow" else ""
        val gate = CountDownLatch(1)
        val reads = AtomicInteger()
        val source = object : ProgramSource by ReviewPrograms {
            override fun current(): List<WindowsAppEntry> = when (reads.incrementAndGet()) {
                1 -> ReviewPrograms.current()
                2 -> {
                    check(gate.await(10, TimeUnit.SECONDS))
                    throw CancellationException("Only this scan was interrupted")
                }
                else -> listOf(WindowsAppEntry("Текст", File("C:\\Tools\\Writer.exe"), running = true))
            }
        }
        val selections = mutableStateOf(listOf("Mail.exe"))
        val scene = ImageComposeScene(width, height, Density(1f, font), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides source) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(selections.value, false, { next, previous ->
                            check(previous == selections.value)
                            selections.value = next.toList()
                            true
                        })
                    }
                }
            }
        }
        try {
            scene.awaitTag("program_Studio.exe")
            val before = scene.tag("program_Studio.exe").boundsInRoot
            scene.invokeTag("programs_refresh")
            assertTrue(scene.tag("programs_refresh").config.contains(SemanticsProperties.Disabled))
            assertEquals(before, scene.tag("program_Studio.exe").boundsInRoot)
            scene.frame("windows-programs-refresh$suffix")
            gate.countDown()
            scene.awaitTag("programs_unavailable")
            assertEquals(before, scene.tag("program_Studio.exe").boundsInRoot)
            scene.frame("windows-programs-refresh-failed$suffix")
            scene.press("program_Studio.exe")
            assertEquals(listOf("Mail.exe", "Studio.exe"), selections.value)
            scene.invokeTag("programs_refresh")
            scene.awaitTag("program_Writer.exe")
            scene.tag("program_Studio.exe")
            assertTrue(runCatching { scene.tag("program_Player.exe") }.isFailure)
            assertTrue(runCatching { scene.tag("programs_unavailable") }.isFailure)
            assertEquals(3, reads.get())
        } finally {
            gate.countDown()
            scene.close()
        }
    }

    @Test fun anUnavailableProcessListDoesNotBlockInstalledProgramsOrUndoAChoice() {
        val reads = AtomicInteger()
        val source = object : ProgramSource by ReviewPrograms {
            override fun current(): List<WindowsAppEntry> {
                if (reads.incrementAndGet() == 1) throw SecurityException("No access to running programs")
                return ReviewPrograms.current()
            }

            override fun entries() = ReviewPrograms.entries().take(1)
        }
        val applied = mutableListOf<List<String>>()
        val scene = ImageComposeScene(548, 820, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides source) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    WindowsProgramPicker(emptyList(), false, {}) { applied += it }
                }
            }
        }
        try {
            scene.awaitTag("program-retry")
            assertTrue(scene.tag("program-item-0").config.contains(SemanticsProperties.Disabled))
            scene.invokeTag("program-path-true")
            scene.press("program-item-0")
            scene.frame("windows-programs-installed-only")
            scene.invokeTag("program-retry")
            scene.awaitTag("program-item-3")
            assertTrue(runCatching { scene.tag("program-retry") }.isFailure)
            scene.invokeTag("program-INSTALLED")
            assertEquals(ToggleableState.On, scene.tag("program-item-0").config[SemanticsProperties.ToggleableState])
            scene.invokeTag("program-apply")
            assertEquals(listOf(listOf(File("C:\\Backup\\!Archive.exe").absolutePath)), applied)
            assertEquals(2, reads.get())
        } finally {
            scene.close()
        }
    }

    @Test fun anExpertRuleCanSelectOneOfTwoSameNamedFilesAndTheBasicPickerCanSelectBothByName() {
        val first = File("C:\\Work\\client.exe")
        val second = File("D:\\Preview\\client.exe")
        val chosen = File("C:\\Apps\\My App.exe")
        var count = 0
        val source = object : ProgramSource {
            override fun current() = listOf(WindowsAppEntry("Филиал", first, running = true))
            override fun entries(): List<WindowsAppEntry> {
                count++
                if (count == 1) error("test catalog temporarily unavailable")
                return listOf(WindowsAppEntry("Резерв", second, installed = true))
            }
            override fun choose() = chosen
            override fun icon(entry: WindowsAppEntry) = null
        }
        val original = PolicyNode(
            "desk", title = "Приложения", target = PolicyTarget.Block,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.PROCESS)))
        )
        val tree = PolicyTree(PolicyScope.Device, listOf(original))
        val expert = mutableStateOf(true)
        val state = ExpertUiState(NetworkPolicy(device = tree), administrator = true)
        val saved = mutableListOf<PolicyNode>()
        val basic = mutableStateOf(ConditionBlock(ConditionKind.PROCESS))
        val scene = ImageComposeScene(800, 824, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides source) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    if (expert.value) {
                        ExpertRuleEditor(original, tree, state, {}) { saved += it }
                    } else {
                        RouteConditionBlockEditor(basic.value, { basic.value = it }, {})
                    }
                }
            }
        }
        try {
            fun programs() {
                scene.invokeTag("route_process_pick")
                val deadline = System.nanoTime() + 4_000_000_000L
                while (runCatching { scene.tag("program-item-1") }.isFailure && System.nanoTime() < deadline) {
                    if (runCatching { scene.tag("program-retry") }.isSuccess) {
                        scene.frame("windows-program-retry")
                        scene.invokeTag("program-retry")
                    } else {
                        scene.frame()
                    }
                }
                scene.tag("program-item-1")
            }
            repeat(4) { scene.frame() }
            assertEquals(0, count)
            programs()
            scene.press("program-item-1")
            scene.frame("windows-program-path")
            scene.invokeTag("program-apply")
            scene.invokeTag("route-modal-save")
            val values = saved.single().conditions.blocks.single().values
            assertEquals(listOf(second.absolutePath), values)
            val actual = ConditionJson.of(saved.single().conditions)
            assertEquals(setOf("process_path"), actual.keys)
            assertEquals(
                PolicyMatchResult.NO_MATCH,
                PolicyFlowMatcher.match(actual, PolicySimulationInput().withWindowsProcess(first.absolutePath)).result
            )
            expert.value = false
            repeat(4) { scene.frame() }
            programs()
            scene.invokeTag("program-RUNNING")
            scene.invokeTag("program-item-0")
            scene.invokeTag("program-INSTALLED")
            assertEquals(
                ToggleableState.On,
                scene.tag("program-item-0").config[SemanticsProperties.ToggleableState]
            )
            scene.frame("windows-program-name")
            scene.invokeTag("program-cancel")
            assertTrue(basic.value.values.isEmpty())
            programs()
            scene.invokeTag("program-item-0")
            scene.invokeTag("program-SELECTED")
            scene.invokeTag("program-remove-0")
            scene.invokeTag("program-ALL")
            scene.invokeTag("program-file")
            val deadline = System.nanoTime() + 4_000_000_000L
            while (scene.tag("program-apply").config.contains(SemanticsProperties.Disabled) &&
                System.nanoTime() < deadline
            ) {
                scene.frame()
            }
            scene.invokeTag("program-SELECTED")
            scene.tag("program-remove-0")
            scene.frame("windows-programs-chosen-file")
            scene.invokeTag("program-apply")
            assertEquals(listOf("My App.exe"), basic.value.values)
        } finally {
            scene.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun keepingABranchIsTheDefaultAndAnEarlierChoiceDoesNotSurviveCancellation() {
        val draft = StoredRule("work", "p", sortIndex = 0, title = "Работа", domains = listOf("private.example"))
        val rows = listOf(
            draft, StoredRule("files", "p", "work", 0, domains = listOf("docs.example")),
            StoredRule("tail", "p", "work", 1, action = "BLOCK"), StoredRule("default", "p", sortIndex = 1)
        )
        val edits = mutableListOf<Pair<StoredRule, Boolean>>()
        val scene = ImageComposeScene(690, 590, Density(1f, 1.4f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RouteRuleEditor(
                    draft, rows, false, { error("Editor lost its draft") }, { error("Unexpected save") },
                    onReplace = { updated, keep -> edits += updated to keep }
                )
            }
        }
        try {
            repeat(6) { scene.frame() }
            scene.invokeTag("route_convert_branch")
            scene.invokeTag("route_outcome_direct")
            scene.invokeTag("route-modal-save")
            scene.frame("windows-route-existing-fork")
            scene.invokeTag("route_keep_branch")
            scene.frame("windows-route-remove-fork")
            scene.invokeTag("route_loss_stay")
            assertTrue(edits.isEmpty())
            scene.invokeTag("route-modal-save")
            scene.invokeTag("route_loss_accept")
            assertEquals(draft.copy(action = "DIRECT") to true, edits.single())
        } finally {
            scene.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun aFirstNamedConnectionCanBeCreatedOnWindowsAndEscDoesNotLoseIt() {
        val original = StoredRule("start", "p", sortIndex = 0, title = "Чат", domains = listOf("chat.example"))
        val saved = mutableListOf<StoredRule>()
        var closed = false
        val scene = ImageComposeScene(662, 638, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RouteRuleEditor(original, listOf(original), false, { closed = true }, { saved += it })
            }
        }
        try {
            repeat(6) { scene.frame() }
            scene.invokeTag("route_mode_NAMED")
            assertTrue(scene.tag("route-modal-save").config.contains(SemanticsProperties.Disabled))
            assertTrue(
                scene.tag("route_channel_name").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("  Второй выход  "))
            )
            repeat(6) { scene.frame() }
            scene.invokeTag("route_outcome_direct")
            scene.invokeTag("route_outcome_proxy")
            assertEquals("  Второй выход  ", scene.tag("route_channel_name").config[SemanticsProperties.EditableText].text)
            assertTrue(scene.tag("route_title").config[SemanticsActions.RequestFocus].action!!.invoke())
            repeat(5) { scene.frame() }
            scene.sendKeyEvent(
                KeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyDown
                )
            )
            scene.sendKeyEvent(
                KeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyUp
                )
            )
            repeat(5) { scene.frame() }
            assertTrue(!closed && saved.isEmpty())
            scene.frame("windows-route-cancel")
            scene.invokeTag("route-modal-stay")
            scene.invokeTag("route-modal-save")
            assertEquals(original.copy(pipeName = "Второй выход"), saved.single())
        } finally {
            scene.close()
        }
    }

    @Test fun theDesktopRuleEditorMovesByConditionAndReusesAChannelBeyondTheFirstPage() {
        val draft = StoredRule("start", "p", sortIndex = 0, title = "Сервис", domains = listOf("mine.example"), pipeName = "Офис")
        val cases = (1..600).map {
            StoredRule(
                "case$it", "p", sortIndex = it, title = "Работа", domains = listOf("move$it.example"),
                pipeName = if (it <= 36) "Сеть $it" else ""
            )
        }
        val saved = mutableListOf<StoredRule>()
        val scene = ImageComposeScene(730, 780, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RouteRuleEditor(draft, listOf(draft) + cases, false, { error("unexpected cancel") }, { saved += it })
            }
        }
        try {
            fun input(tag: String, value: String) {
                val set = scene.tag(tag).config[SemanticsActions.SetText].action!!
                assertTrue(set(AnnotatedString(value)))
                repeat(5) { scene.frame() }
            }
            repeat(5) { scene.frame() }
            scene.invokeTag("route_parent")
            input("route_parent_search", "MOVE600.example")
            scene.frame("windows-route-parent-600")
            scene.invokeTag("route_parent:case600")
            assertTrue(scene.label("route_parent_detail").contains("move600.example"))
            scene.invokeTag("route_channel_existing")
            input("route_channel_search", "Сеть 36")
            scene.frame("windows-route-channel-36")
            scene.invokeTag("route_channel_option")
            scene.invokeTag("route-modal-save")
            assertEquals("case600", saved.single().parentId)
            assertEquals("Сеть 36", saved.single().pipeName)
            assertEquals(draft.domains, saved.single().domains)
        } finally {
            scene.close()
        }
    }

    private fun patternScene(block: ConditionBlock, saved: (ConditionBlock) -> Unit): ImageComposeScene =
        ImageComposeScene(550, 780, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { Column { RouteConditionBlockEditor(block, saved, {}) } }
            }
        }.also { scene -> repeat(4) { scene.frame() } }

    private fun ImageComposeScene.changeText(name: String, text: String) {
        assertTrue(tag(name).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
    }

    private fun networkScene(
        inventory: ConnectionNetworkInventory,
        saved: (ConnectionNetworkSelector) -> Unit
    ): ImageComposeScene {
        val selected = mutableStateOf(ConnectionNetworkSelector("cellular"))
        return ImageComposeScene(440, 500, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalConnectionNetworkInventory provides inventory) {
                    Surface(Modifier.fillMaxSize()) {
                        Column {
                            RouteConditionBlockEditor(
                                ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = selected.value),
                                { block ->
                                    selected.value = requireNotNull(block.connection)
                                    saved(selected.value)
                                }, {}
                            )
                        }
                    }
                }
            }
        }.also { scene -> repeat(4) { scene.frame() } }
    }

    @Test fun aSlotAndACardPromiseDifferentThingsBeforeAndAfterSelection() {
        val slot = ConnectionNetworkFacts("cellular", simSlot = 2, subscriptionName = "Работа")
        val esim = slot.copy(subscription = "phone:7")
        for (current in listOf(slot, esim)) {
            val updates = mutableListOf<ConnectionNetworkSelector>()
            val scene = networkScene(ConnectionNetworkInventory(current), updates::add)
            try {
                val known = current == esim
                val suffix = if (known) "esim" else "slot"
                scene.frame("windows-current-$suffix-125")
                val button = scene.label("network_current_label")
                assertEquals(known, "Работа" in button)
                assertEquals(!known, "любая SIM в слоте 2" in button)
                scene.invokeTag("network_use_current")
                val selected = updates.single()
                assertEquals(known, selected.matches(esim.copy(simSlot = 1)))
                assertEquals(!known, selected.matches(slot.copy(subscription = "phone:2")))
                val hint = scene.label("network_sim_hint")
                assertTrue(hint, if (known) "другом слоте" in hint else "любая SIM в слоте 2" in hint)
                scene.frame("windows-selected-$suffix-125")
            } finally {
                scene.close()
            }
        }
    }

    @Test fun aMenuCannotChooseASecondSlotWhileClosing() {
        val updates = mutableListOf<ConnectionNetworkSelector>()
        val scene = networkScene(ConnectionNetworkInventory(), updates::add)
        try {
            scene.invokeTag("network_sim_slot")
            val first = scene.action("network_sim_slot_option_1")
            val second = scene.action("network_sim_slot_option_2")
            first()
            second()
            first()
            assertEquals(listOf(1), updates.map { it.simSlot })
            repeat(6) { scene.frame() }
            scene.invokeTag("network_sim_slot")
            second()
            scene.invokeTag("network_sim_slot_option_2")
            assertEquals(listOf(1, 2), updates.map { it.simSlot })
        } finally {
            scene.close()
        }
    }

    @Test fun manualSimSlotRejectsOldTextCancelledAndRepeatedActions() {
        val updates = mutableListOf<ConnectionNetworkSelector>()
        val scene = networkScene(ConnectionNetworkInventory(), updates::add)
        try {
            fun number(text: String) {
                scene.invokeTag("network_sim_slot")
                scene.invokeTag("network_sim_slot_option_3")
                scene.changeText("network_sim_number", text)
                repeat(5) { scene.frame() }
            }
            number("3")
            val old = scene.action("network_sim_apply")
            scene.changeText("network_sim_number", "4")
            old()
            assertTrue(updates.isEmpty())
            repeat(5) { scene.frame() }
            val cancelled = scene.action("network_sim_apply")
            scene.action("network_sim_cancel")()
            cancelled()
            assertTrue(updates.isEmpty())
            repeat(5) { scene.frame() }
            number("5")
            cancelled()
            old()
            val apply = scene.action("network_sim_apply")
            apply()
            apply()
            assertEquals(listOf(5), updates.map { it.simSlot })
        } finally {
            scene.close()
        }
    }

    @Test fun filteringASimListRetiresAnOlderChoiceEvenBeforeTheNextFrame() {
        val updates = mutableListOf<ConnectionNetworkSelector>()
        val cards = (1..10).map { ConnectionNetworkChoice("id-$it", "Карта $it") }
        val scene = networkScene(ConnectionNetworkInventory(subscriptions = cards), updates::add)
        try {
            scene.invokeTag("network_subscription")
            val old = scene.action("choice:1")
            scene.changeText("choice_search", "Карта 9")
            old()
            assertTrue(updates.isEmpty())
            repeat(5) { scene.frame() }
            old()
            val choice = scene.action("choice:9")
            choice()
            choice()
            assertEquals(listOf("id-9"), updates.map { it.subscription })
        } finally {
            scene.close()
        }
    }

    @Test fun networkExamplesDistinguishCardsWithTheSameNameAndIgnoreAliasOnlyChanges() {
        val same = "0".repeat(64)
        val home = ConnectionNetworkSelector("cellular", subscription = "$same:1", subscriptionName = "Работа")
        val office = home.copy(subscription = "$same:2")
        fun branch(id: String, network: ConnectionNetworkSelector, kind: ConditionKind = ConditionKind.CONNECTION_NETWORK) =
            PolicyNode(
                id, title = id,
                conditions = RuleConditions(blocks = listOf(ConditionBlock(kind, connection = network))),
                target = PolicyTarget.Direct
            )
        val nodes = listOf(
            branch("Первый", home), branch("Второй", office), branch("Копия", home.copy(subscriptionName = "Старое")),
            branch("Скрытый", home.copy(subscription = "$same:3"), ConditionKind.PORT)
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes, PolicyTarget.Block))
        val current = mutableStateOf(ConnectionNetworkFacts("cellular", subscription = office.subscription, subscriptionName = "Новая"))
        val scene = ImageComposeScene(440, 620, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column { SimulationNetworkEditor(current.value, policy, true) { current.value = requireNotNull(it) } }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            val key = "network_rule_example"
            val selected = scene.tag(key).config[SemanticsProperties.ContentDescription].single()
            assertTrue(selected, selected.endsWith("Работа · …000000:2"))
            assertFalse(same in selected)
            scene.invokeTag(key)
            assertFalse(runCatching { scene.tag("${key}_option_2") }.isSuccess)
            scene.frame("windows-network-identities-125")
            scene.invokeTag("${key}_option_0")
            assertEquals(home.subscription, current.value.subscription)
            assertEquals("Работа", current.value.subscriptionName)
            assertTrue(scene.tag(key).config[SemanticsProperties.ContentDescription].single().endsWith("Работа · …000000:1"))
        } finally {
            scene.close()
        }
    }

    @Test fun boardPartKeepsItsFullPrintAndHitAreaWhenTallerThanTheWindow() {
        val blocks = (1..28).map { ConditionBlock(ConditionKind.DOMAIN, listOf("service-$it.example")) }
        val panel = PcbRulePanel("Корпоративная сеть", pcbRuleReadout(RuleConditions(blocks = blocks), false, emptyList()))
        val width = 408f
        var height = 0f
        var clicks = 0
        val scale = mutableStateOf(.23f)
        val scene = ImageComposeScene(320, 340, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val measure = rememberPcbPanelHeight()
                val zoom = scale.value
                height = measure(panel, width)
                val place = Offset((320f - width * zoom) / 2f, 324f - height * zoom)
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        RouteEditorPositioned(Offset.Zero, RouteCanvasTransform(zoom, place)) {
                            RoutePcbModule(
                                panel, "VPN", "1", true, false, false,
                                PcbFrame(width, height, Modifier.testTag("test-module").clickable { clicks++ })
                            )
                        }
                    }
                }
            }
        }
        try {
            for (zoom in listOf(.23f, .72f)) {
                scale.value = zoom
                repeat(6) { scene.frame() }
                val bounds = scene.tag("test-module").boundsInRoot
                val caption = "windows-pcb-long-" + if (zoom < .5f) "whole" else "end"
                scene.frame(caption)
                assertTrue(height > 2 * 340f)
                assertEquals(width * zoom, bounds.width, 1f)
                assertEquals(324f, bounds.bottom, 1f)
                val point = Offset(160f, 310f)
                scene.pointer(PointerEventType.Move, point, false)
                scene.pointer(PointerEventType.Press, point, true)
                scene.pointer(PointerEventType.Release, point, false)
                assertEquals(if (zoom < .5f) 1 else 2, clicks)
            }
        } finally {
            scene.close()
        }
    }

    @Test fun anImportedConditionCanBeReadAndSearchedWithoutScrollingPastFiveThousandItemsToEdit() {
        val values = (1..5200).map { "site-$it.department.office.example" }
        val rules = RuleConditions(
            MatchJoin.AND, listOf(ConditionBlock(ConditionKind.DOMAIN, values), ConditionBlock(ConditionKind.PORT, listOf("!443")))
        )
        val node = PolicyNode("import", title = "Филиалы", conditions = rules)
        val branches = DesktopRuleBranches(PolicyTree(PolicyScope.Device, listOf(node)))
        var edits = 0
        val scene = ImageComposeScene(688, 824, Density(2f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    BranchRuleInspector(
                        node, branches, Modifier.fillMaxSize(), InspectorDismissal(), null,
                        { error("Unexpected navigation") }, null, "VPN", { edits++ }, null, {}
                    )
                }
            }
        }
        try {
            repeat(5) { scene.frame() }
            scene.frame("windows-pcb-giant-inspector")
            scene.invokeTag("condition-directory")
            assertEquals(0, edits)
            scene.frame("windows-pcb-conditions-all")
            scene.changeText("condition-filter", "  SITE-5200.  ")
            repeat(5) { scene.frame() }
            assertEquals(values.last(), scene.label("condition-entry-0-5199"))
            assertTrue(runCatching { scene.tag("condition-entry-0-0") }.isFailure)
            assertEquals("1 из 5201", scene.label("condition-filter-count"))
            scene.frame("windows-pcb-conditions-found")
            scene.changeText("condition-filter", "!443")
            repeat(5) { scene.frame() }
            assertEquals("!443", scene.label("condition-entry-1-0"))
            scene.changeText("condition-filter", "unused.example")
            repeat(5) { scene.frame() }
            assertEquals("0 из 5201", scene.label("condition-filter-count"))
            scene.invokeTag("condition-directory-close")
            assertEquals(0, edits)
            scene.invokeTag("condition-directory")
            scene.tag("condition-entry-0-0")
            scene.invokeTag("condition-directory-close")
            scene.invokeTag("inspector-edit")
            assertEquals(1, edits)
        } finally {
            scene.close()
        }
    }

    @Test fun pcbSearchFindsTheLastDomainBeyondTheSingleLayerLimit() {
        val values = (1..5200).map { "site-$it.department.office.example" }
        val conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, values)))
        val panel = PcbRulePanel("Корпоративная сеть", pcbRuleReadout(conditions, false, emptyList()))
        val directory = PcbDirectory(mapOf("long" to panel), mapOf("long" to null), emptyList())
        val branches = listOf(PcbBranchKey("long", panel.title, "1"))
        val locating = mutableStateOf(false)
        val found = mutableStateOf<PcbAddress?>(null)
        val viewport = Size(1080f, 1100f)
        var height = 0f
        var clicks = 0
        var visits = 0
        var dismissals = 0
        val scene = ImageComposeScene(1080, 1100, Density(2f, 1.35f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val measure = rememberPcbPanelHeight()
                val board = RouteBoardLayout.arrange(listOf(RouteLayoutNode("long", null)), null, 0, true) { _, w ->
                    measure(panel, w)
                }
                val part = board.rules.getValue("long").pcbRect()
                height = part.height
                val camera = found.value?.let { readablePcbCamera(board.plate.pcbRect(), it.bounds, viewport, 2f, it.focus) }
                val transform = if (camera == null) {
                    RouteCanvasTransform(1f, Offset(540f - part.center.x * 2f, 1078f - part.bottom * 2f))
                } else {
                    RouteCanvasTransform(camera.scale, camera.offset)
                }
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        RouteEditorPositioned(part.topLeft, transform) {
                            RoutePcbModule(
                                panel, "VPN", "1", true, false, false,
                                PcbFrame(part.width, height, Modifier.testTag("test-module").clickable { clicks++ })
                            )
                        }
                        if (locating.value) {
                            PcbLocatorDialog(
                                board, branches, directory, {
                                    visits++
                                    found.value = it
                                }, { error("Unexpected fit") },
                                {
                                    dismissals++
                                    locating.value = false
                                }
                            )
                        }
                    }
                }
            }
        }
        try {
            repeat(3) { scene.frame() }
            assertTrue(height * 2f > 262142f)
            assertEquals(1078f, scene.tag("test-module").boundsInRoot.bottom, 2f)
            scene.frame("windows-pcb-giant-end")
            val point = Offset(540f, 1040f)
            scene.pointer(PointerEventType.Move, point, false)
            scene.pointer(PointerEventType.Press, point, true)
            scene.pointer(PointerEventType.Release, point, false)
            assertEquals(1, clicks)
            locating.value = true
            repeat(6) { scene.frame() }
            val key = "pcb-locate:rule:long"
            val old = scene.action(key)
            scene.changeText("pcb-find", values.last().uppercase())
            old()
            assertEquals(0, visits)
            assertEquals(0, dismissals)
            repeat(5) { scene.frame() }
            scene.frame("windows-pcb-giant-query")
            val choose = scene.action(key)
            choose()
            choose()
            repeat(5) { scene.frame() }
            scene.frame("windows-pcb-giant-found")
            assertEquals(1, visits)
            assertEquals(1, dismissals)
            val target = requireNotNull(found.value)
            assertEquals("long", target.rule)
            assertEquals(height, target.bounds.height, .1f)
            val line = requireNotNull(target.focus)
            assertTrue(line.center.y > height * .99f)
            assertTrue(line.height in 12f..130f)
            assertTrue(scene.tag("test-module").boundsInRoot.bottom in 450f..950f)
        } finally {
            scene.close()
        }
    }

    @Test fun changingAHostOrItsScopeRetiresTheOldConfirmation() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = patternScene(ConditionBlock(ConditionKind.DOMAIN), saved::add)
        try {
            scene.invokeTag("pattern_add")
            scene.changeText("pattern_input", "office.example")
            repeat(5) { scene.frame() }
            val exact = scene.action("pattern_apply")
            scene.action("pattern_suffix_true")()
            exact()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            val wildcard = scene.action("pattern_apply")
            scene.action("pattern_cancel")()
            wildcard()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            scene.invokeTag("pattern_add")
            scene.changeText("pattern_input", "office.example")
            repeat(4) { scene.frame() }
            val old = scene.action("pattern_apply")
            scene.changeText("pattern_input", "media.example")
            old()
            assertTrue(saved.isEmpty())
            repeat(4) { scene.frame() }
            old()
            val apply = scene.action("pattern_apply")
            apply()
            apply()
            assertEquals(listOf(listOf("media.example")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun anOldLinkHintCannotReplaceANewDomain() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = patternScene(ConditionBlock(ConditionKind.DOMAIN), saved::add)
        try {
            scene.invokeTag("pattern_add")
            scene.changeText("pattern_input", "https://office.example/path")
            repeat(5) { scene.frame() }
            val extract = scene.action("pattern_host")
            scene.changeText("pattern_input", "safe.example")
            extract()
            repeat(5) { scene.frame() }
            assertEquals("safe.example", scene.label("pattern_summary"))
            scene.invokeTag("pattern_apply")
            assertEquals(listOf("safe.example"), saved.single().values)
        } finally {
            scene.close()
        }
    }

    @Test fun applyingCountriesRequiresTheReviewedSelectionAndOneDecision() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = patternScene(ConditionBlock(ConditionKind.GEOIP), saved::add)
        try {
            scene.invokeTag("country_open")
            scene.changeText("country_query", "nl")
            repeat(5) { scene.frame() }
            val empty = scene.action("country_apply")
            scene.action("country_item_nl")()
            empty()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            empty()
            assertTrue(saved.isEmpty())
            val ready = scene.action("country_apply")
            ready()
            ready()
            assertEquals(listOf(listOf("nl")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun closingTheObservedCountryChooserCannotEraseTheFact() {
        val saved = mutableListOf<String?>()
        val scene = ImageComposeScene(520, 720, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { Column { DestinationCountry("DE", saved::add) } }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("country_fact")
            val clear = scene.action("country_clear")
            scene.action("country_back")()
            clear()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            scene.invokeTag("country_fact")
            scene.changeText("country_query", "nl")
            repeat(5) { scene.frame() }
            val choose = scene.action("country_item_nl")
            choose()
            choose()
            assertEquals(listOf("NL"), saved)
        } finally {
            scene.close()
        }
    }

    private fun routeEditor(block: ConditionBlock, saved: (ConditionBlock) -> Unit): ImageComposeScene =
        ImageComposeScene(520, 800, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { Column { RouteValueEditor(block, saved) } }
            }
        }.also { scene -> repeat(4) { scene.frame() } }

    private fun ImageComposeScene.action(name: String) = tag(name).config[SemanticsActions.OnClick].action!!

    @Test fun changingTheMeaningOfAPortDisarmsTheOldButton() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = routeEditor(ConditionBlock(ConditionKind.PORT), saved::add)
        try {
            scene.invokeTag("route_value_add")
            scene.invokeTag("route_port_443")
            val old = scene.action("route_value_accept")
            scene.action("route_exclude_true")()
            old()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            old()
            assertTrue(saved.isEmpty())
            val fresh = scene.action("route_value_accept")
            fresh()
            fresh()
            assertEquals(listOf(listOf("!443")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun editingTheBatchBeforeTheNextFrameCannotApproveEitherVersion() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = routeEditor(ConditionBlock(ConditionKind.CIDR), saved::add)
        try {
            scene.invokeTag("route_prefix_batch")
            fun update(text: String) {
                assertTrue(scene.tag("route_prefix_values").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
            }
            update("192.0.2.0/24")
            repeat(4) { scene.frame() }
            val old = scene.action("route_batch_accept")
            update("!198.51.100.19/24")
            old()
            assertTrue(saved.isEmpty())
            repeat(4) { scene.frame() }
            val fresh = scene.action("route_batch_accept")
            old()
            assertTrue(saved.isEmpty())
            fresh()
            fresh()
            assertEquals(listOf(listOf("!198.51.100.0/24")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun cancellingTheSplitMustKeepTheOriginalGateAndBothExceptions() {
        val ports = ConditionBlock(ConditionKind.PORT, listOf("!443", "!80"))
        val conditions = mutableStateOf(RuleConditions(blocks = listOf(ports)))
        val changes = mutableListOf<RuleConditions>()
        val scene = ImageComposeScene(568, 852, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteConditionsEditor(conditions.value, {
                            changes.add(it)
                            conditions.value = it
                        }, ConditionKind.entries)
                    }
                }
            }
        }
        try {
            repeat(6) { scene.frame() }
            assertTrue(scene.label("condition-warning-0").contains("Порт 443 подходит под «Кроме 80»"))
            scene.frame("windows-route-exclusions")
            scene.invokeTag("condition-split-0")
            assertEquals("Порт 443 больше не подойдёт.", scene.label("condition-split-example"))
            scene.frame("windows-route-exclusions-review")
            val stale = scene.action("condition-split-accept")
            scene.action("condition-split-cancel")()
            stale()
            assertTrue(changes.isEmpty())
            repeat(5) { scene.frame() }
            assertEquals(MatchJoin.OR, conditions.value.join)
            scene.invokeTag("condition-split-0")
            val accept = scene.action("condition-split-accept")
            accept()
            accept()
            assertEquals(1, changes.size)
            assertEquals(MatchJoin.AND, conditions.value.join)
            assertEquals(listOf("!443", "!80"), conditions.value.blocks.map { it.values.single() })
        } finally {
            scene.close()
        }
    }

    @Test fun portNetworkAndDecisionAreReachableInTheNarrowDesktopLayout() {
        val port = mutableStateOf(ConditionBlock(ConditionKind.PORT))
        val network = mutableStateOf(ConditionBlock(ConditionKind.NETWORK))
        val scene = ImageComposeScene(690, 710, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteValueEditor(port.value) { port.value = it }
                        RouteValueEditor(network.value) { network.value = it }
                        if (port.value.filled() && network.value.filled()) {
                            val conditions = RuleConditions(MatchJoin.AND, listOf(port.value, network.value))
                            val rules = listOf(
                                RuleNode(
                                    "office", null, true, 0, ConditionCodec.project(conditions),
                                    RouteAction.PROXY, conditions = conditions
                                ),
                                RuleNode("other", null, true, 1, RuleMatch(), RouteAction.DIRECT)
                            )
                            val program = BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.WINDOWS)
                            RouteDecisionButton(PolicyFlowMatcher.preview(program, PolicySimulationInput(destinationPort = 443))) {
                                if (it == "office") "Рабочие приложения" else "Остальные пакеты"
                            }
                        }
                    }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.press("route_network_tcp")
            assertEquals(listOf("tcp"), network.value.values)
            scene.press("route_value_add")
            scene.invokeTag("route_port_443")
            scene.frame("port-443-690")
            scene.invokeTag("route_value_accept")
            assertEquals(listOf("443"), port.value.values)
            scene.press("route_decision_open")
            scene.invokeTag("route_decision_rule_0")
            scene.frame("decision-missing-690")
            scene.invokeTag("route_decision_close")
            scene.press("route_network_udp")
            assertEquals(listOf("tcp", "udp"), network.value.values)
            scene.press("route_network_tcp")
            assertEquals(listOf("udp"), network.value.values)
        } finally {
            scene.close()
        }
    }

    @Test fun aRepeatedProbeHighlightsAChangedRouteInTheSameDraft() {
        val memory = PcbProbeMemory()
        var deny = false
        var selected: PolicyRoutePreview? = null
        val scene = ImageComposeScene(856, 798, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                PcbPacketDialog(emptyList(), {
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
                SiteCheckWorkspace(record, listOf(record), { active.context }, { active }, {}, retainedCheck = device)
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
                        record, listOf(record, record.copy(id = "prior", startedAtMs = 1712344760000L, download = 27131)),
                        { active.context }, { active }, {}, retainedCheck = device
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
                            source, listOf(source), { null }, { error("Offline session opened") },
                            { back = true }, onOpenJournal = {}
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

    private fun replayScene(): ImageComposeScene {
        val path = listOf(
            RouteMapHop(1, "84.200.69.80", "DE", 15),
            RouteMapHop(2, "84.200.70.40", "DE", 17),
            RouteMapHop(3, null, null, null),
            RouteMapHop(4, "8.8.8.8", "US", 95),
            RouteMapHop(5, "1.1.1.1", "AU", 177)
        )
        return ImageComposeScene(664, 900, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { RouteWorldMap(path) }
            }
        }.also { scene -> repeat(4) { scene.frame() } }
    }

    private fun ImageComposeScene.playhead() = tag("trace_seek").config[SemanticsProperties.ProgressBarRangeInfo].current

    @Test fun displayedHopAndSliderAgreeWithoutHidingOtherMarkers() {
        val scene = replayScene()
        try {
            assertEquals("01 / 04", scene.label("trace_step"))
            assertEquals(0f, scene.playhead(), 0f)
            val first = scene.tag("route_hop_1").boundsInRoot
            scene.press("route_hop_4")
            assertEquals("03 / 04", scene.label("trace_step"))
            assertEquals(2f, scene.playhead(), 0f)
            assertEquals(first, scene.tag("route_hop_1").boundsInRoot)
            scene.frame("trace-chosen")
            scene.invokeTag("trace_play")
            assertTrue(scene.playhead() in 2.01f..2.99f)
            scene.invokeTag("trace_play")
            assertEquals("03 / 04", scene.label("trace_step"))
        } finally {
            scene.close()
        }
    }

    @Test fun playPauseAndSeekKeepTheirBoundsAsTheCaptionChanges() {
        val scene = replayScene()
        try {
            scene.invokeTag("trace_reset")
            fun geometry() = listOf("trace_play", "trace_reset", "trace_seek").map { scene.tag(it).boundsInRoot }
            val idle = geometry()
            scene.press("trace_play")
            assertTrue(scene.playhead() in .01f..1f)
            assertEquals(idle, geometry())
            scene.frame("trace-playing")
            scene.press("trace_play")
            val frozen = scene.playhead()
            scene.frame("trace-paused", 1500)
            assertEquals(frozen, scene.playhead(), 0f)
            assertEquals(idle, geometry())
        } finally {
            scene.close()
        }
    }

    @Test fun traceWorkspaceDoesNotStartANewProbeOrDiscardTheImportedPathWhenVisitingTheJournal() {
        val trace = mutableStateOf(
            TraceSnapshot(
                "vpn.example",
                hops = listOf(
                    TraceHop(1, "84.200.69.80", 14, "DE"), TraceHop(2, "84.200.70.40", 18, "DE"),
                    TraceHop(3), TraceHop(4, "8.8.8.8", 73, "US")
                ),
                finishedAt = 42_000L
            )
        )
        val selected = mutableStateOf("vpn.example")
        val visible = mutableStateOf(true)
        val state = TraceWorkspace()
        val calls = mutableListOf<String>()
        val scene = ImageComposeScene(635, 710, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    if (visible.value) {
                        DesktopTracePage(
                            selected.value, trace.value, state,
                            { calls += it }, { calls += "cancel" }, { calls += "back" }, { visible.value = false }
                        )
                    }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("trace_reset")
            assertEquals("01 / 03", scene.label("trace_step"))
            scene.tag("trace_seek").config[SemanticsActions.SetProgress].action!!.invoke(1f)
            repeat(3) { scene.frame() }
            assertEquals("02 / 03", scene.label("trace_step"))
            scene.frame("trace-local-step")
            scene.invokeTag("trace_details")
            scene.invokeTag("trace_details")
            scene.invokeTag("trace_origin_server")
            scene.invokeTag("trace_import")
            val set = scene.tag("trace_import_text").config[SemanticsActions.SetText].action!!
            assertTrue(set(AnnotatedString("1  10.1.0.1  5 ms\n4  203.0.113.8  14 ms")))
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_import_confirm")
            scene.awaitTag("trace_missing_lines")
            assertTrue(scene.label("trace_missing_lines").contains("узлами · 2"))
            scene.invokeTag("trace_exit_journal")
            assertFalse(visible.value)
            visible.value = true
            repeat(4) { scene.frame() }
            assertTrue(scene.label("trace_hops_summary").contains("Переходов · 2"))
            scene.frame("trace-return")
            scene.invokeTag("trace_clear")
            scene.invokeTag("trace_origin_device")
            selected.value = "other.example"
            repeat(3) { scene.frame() }
            assertEquals("—", scene.label("trace_step"))
            assertTrue(calls.isEmpty())
            scene.invokeTag("trace_start")
            trace.value = TraceSnapshot(target = "other.example", running = true)
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_cancel")
            scene.invokeTag("trace_back")
            assertEquals(listOf("other.example", "cancel", "back"), calls)
        } finally {
            scene.close()
        }
    }

    @Test fun traceImportKeepsBadTextForCorrectionAndReturnsToTheJournal() {
        var journal = false
        val state = TraceWorkspace()
        val scene = ImageComposeScene(730, 1024, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    DesktopTracePage("", TraceSnapshot(), state, { error("Unexpected probe") }, {}, {}, { journal = true })
                }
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
            scene.awaitTag("trace_import_problem")
            assertEquals("example.org", scene.tag("trace_import_text").config[SemanticsProperties.EditableText].text)
            scene.frame("trace-invalid")
            assertTrue(
                scene.tag("trace_import_text").config[SemanticsActions.SetText].action!!(
                    AnnotatedString("1  192.0.2.1  2 ms\n2  * * *\n3  8.8.8.8  18.030 ms * 1.1.1.1 22,4 ms")
                )
            )
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_import_confirm")
            scene.awaitTag("trace_network_source")
            assertTrue(scene.label("trace_network").contains("AS15169"))
            assertTrue(scene.label("trace_network_source").contains("IPtoASN · 01.11.2026"))
            assertTrue(runCatching { scene.tag("trace-registry") }.isFailure)
            assertTrue(scene.label("trace_hops_summary").contains("Без ответа · 1"))
            val reading = scene.tag("trace_network_source").boundsInRoot
            assertTrue(reading.height > 8f && reading.bottom <= 1024f)
            scene.frame("trace-open")
            scene.invokeTag("trace_samples")
            scene.awaitTag("trace_sample_values_1")
            assertEquals("18,030  ·  *", scene.label("trace_sample_values_0"))
            assertEquals("1.1.1.1", scene.label("trace_sample_ip_1"))
            assertEquals("22,4", scene.label("trace_sample_values_1"))
            scene.frame("trace-samples")
            scene.invokeTag("trace_samples_close")
            scene.awaitTag("trace_hops_summary")
        } finally {
            scene.close()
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
