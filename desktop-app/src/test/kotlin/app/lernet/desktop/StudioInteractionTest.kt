package app.lernet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ObservedRoute
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.TrafficEntry
import app.lernet.ui.controls.ConnectionPathStrip
import app.lernet.ui.controls.JournalMoment
import app.lernet.ui.controls.SessionHistoryDialog
import app.lernet.ui.controls.SnapshotRoutePanel
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.controls.sessionMeterSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioInteractionTest : StudioFixture() {
    private inner class TrafficScrubber {
        var clock = 1_712_345_000_000L
        val trail = SessionTrail { clock }
        val firstName = SessionTrail.ExitName.of("Нидерланды")
        val secondName = SessionTrail.ExitName.of("Германия")
        var sent = 0L
        var received = 0L

        init {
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

        private fun verifyPulse() {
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
        }

        private fun verifyScrubber() {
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
        }

        fun verify() {
            try {
                verifyPulse()
                verifyScrubber()
            } finally {
                scene.close()
            }
        }
    }

    @Test fun pulseScrubberFreezesMeasurementsAndCanFindTheLastInterruption() {
        TrafficScrubber().verify()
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
}
