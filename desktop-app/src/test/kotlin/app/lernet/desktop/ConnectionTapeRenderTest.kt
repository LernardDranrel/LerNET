package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.review.recordFrame
import app.lernet.ui.controls.ConnectionTapePanel
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.TapePosition
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule

@OptIn(ExperimentalComposeUiApi::class)
class ConnectionTapeRenderTest {
    @get:Rule val sceneThread: TestRule = SceneThreadRule()

    private val dir = File("build/reports/ui/tape").apply { mkdirs() }
    private var time = 0L
    private fun ImageComposeScene.frame(name: String? = null, ms: Int = 50) {
        time += ms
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

    @Test fun demoJogAndFocusMoveTheHeadsWithoutStartingARequest() {
        val source = ConnectionTape.demonstration()
        val p = TapePosition(source)
        val scene = ImageComposeScene(920, 754, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ConnectionTapePanel(p, {}, { error("Offline demo must never request a site check") })
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.frame("windows-demo")
            scene.press("tape_focus")
            assertEquals(9, p.tape.entries.size)
            assertEquals("demo-29", p.item.id)
            scene.frame("windows-focus")
            scene.press("tape_after")
            assertEquals("demo-34", p.item.id)
            scene.frame("windows-reply")
            scene.press("tape_silent")
            assertEquals("demo-23", p.item.id)
            scene.press("tape_focus")
            assertEquals(48, p.tape.entries.size)
            assertEquals(23, p.index)
            val bounds = scene.tag("tape_seek").boundsInRoot
            fun point(at: Float) = Offset(bounds.left + bounds.width * at, bounds.center.y)
            scene.pointer(PointerEventType.Press, point(.12f), true)
            scene.pointer(PointerEventType.Move, point(.56f), true)
            assertEquals(26, p.index)
            scene.frame("windows-drag", 60)
            scene.pointer(PointerEventType.Move, point(.95f), true)
            assertEquals(45, p.index)
            scene.pointer(PointerEventType.Release, point(.95f), false)
            scene.press("tape_prev")
            assertEquals(44, p.index)
            scene.press("tape_next")
            assertEquals(45, p.index)
        } finally {
            scene.close()
        }
    }

    @Test fun seekingWhilePlayingAfterChangingTheFilterPausesThatSameTape() {
        val p = TapePosition(ConnectionTape.demonstration())
        val scene = ImageComposeScene(920, 754, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ConnectionTapePanel(p, {}, null)
            }
        }
        try {
            repeat(4) { scene.frame() }
            fun label() = scene.tag("tape_play").config[SemanticsProperties.ContentDescription].single()
            repeat(2) {
                scene.press("tape_focus")
                scene.press("tape_play")
                assertEquals("Пауза", label())
                val area = scene.tag("tape_seek").boundsInRoot
                val point = Offset(area.left + 1f, area.center.y)
                scene.pointer(PointerEventType.Press, point, true)
                scene.pointer(PointerEventType.Release, point, false)
                repeat(3) { scene.frame() }
                assertEquals(0, p.index)
                assertEquals("Воспроизвести", label())
            }
        } finally {
            scene.close()
        }
    }

    @Test fun invalidAccessibleSeekDoesNotMoveTheTape() {
        val p = TapePosition(ConnectionTape.demonstration())
        val scene = ImageComposeScene(920, 754, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ConnectionTapePanel(p, {}, null)
            }
        }
        try {
            repeat(4) { scene.frame() }
            val change = scene.tag("tape_seek").config[SemanticsActions.SetProgress].action!!
            val before = p.index
            assertFalse(change(Float.NaN))
            assertFalse(change(Float.POSITIVE_INFINITY))
            assertEquals(before, p.index)
            assertTrue(change(0f))
            assertEquals(0, p.index)
        } finally {
            scene.close()
        }
    }

    /** A complete set of native frames for the offline review. Use pointer events even at the edges. */
    @Test fun everyColumnCanBeSelectedBeforeAndAfterIsolatingRadio() {
        val source = ConnectionTape.demonstration()
        val p = TapePosition(source)
        val scene = ImageComposeScene(920, 754, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ConnectionTapePanel(p, {}, null)
            }
        }
        try {
            repeat(4) { scene.frame() }
            val bounds = scene.tag("tape_seek").boundsInRoot
            fun scrub(prefix: String) {
                for ((i, entry) in p.tape.entries.withIndex()) {
                    val target = Offset(bounds.left + bounds.width * (i + .5f) / p.tape.entries.size, bounds.center.y)
                    scene.pointer(PointerEventType.Move, target, false)
                    scene.pointer(PointerEventType.Press, target, true)
                    scene.pointer(PointerEventType.Release, target, false)
                    scene.frame(ms = 80)
                    scene.frame(prefix + i, 250)
                    assertEquals(entry.id, p.item.id)
                    assertEquals(entry.address.host, scene.tag("tape_host").config[SemanticsProperties.Text].single().text)
                    assertEquals(bounds, scene.tag("tape_seek").boundsInRoot)
                }
            }
            scrub("all-")
            p.seek(source.startIndex)
            scene.frame()
            scene.press("tape_focus")
            assertTrue(p.focused)
            scrub("radio-")
        } finally {
            scene.close()
        }
    }

    private fun row(id: String, start: Long, download: Long) =
        LiveConnection(
            id, "radio.example", "192.0.2.10:443", "", "Музыка", listOf("proxy"),
            700, download, "", "tcp", active = false, lastSeenAt = start + 23, port = 443, startedAt = start
        )

    @Test fun copyingAndErasingUseTheRowsOnScreenAtBothWindowWidths() {
        val radio = row("r", 1_790_000_000_200L, 300)
        val hidden = radio.copy(id = "h", host = "hidden.example", observationEnded = true)
        val active = hidden.copy(id = "a", host = "live.example", active = true, observationEnded = false)
        val status = TunnelSnapshot(TunnelStatus.RUNNING, logs = listOf("Начало сеанса", "DNS · замер 2"))
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-journal-selection")))
        try {
            for (width in listOf(490, 1090)) {
                val source = mutableStateOf(listOf(radio, hidden, active))
                val copies = CopyOnWriteArrayList<String>()
                val scene = ImageComposeScene(width, 902, Density(1f, 1.15f)) {
                    CompositionLocalProvider(LocalUserCopy provides { text -> copies.add(text) }) {
                        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                            Surface(Modifier.fillMaxSize()) {
                                Diagnostics(status, CoreDiagnostics(), source.value, controller)
                            }
                        }
                    }
                }
                fun activate(name: String) {
                    assertTrue(scene.tag(name).config[SemanticsActions.OnClick].action!!.invoke())
                    repeat(5) { scene.frame() }
                }
                fun search(tag: String, query: String) {
                    assertTrue(scene.tag(tag).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query)))
                    repeat(3) { scene.frame() }
                }
                fun copied(size: Int): String {
                    val end = System.nanoTime() + 6_000_000_000L
                    while (copies.size < size) {
                        check(System.nanoTime() < end)
                        scene.frame()
                        Thread.sleep(12)
                    }
                    assertEquals(size, copies.size)
                    return copies.last()
                }
                fun count(number: Int) {
                    assertTrue(scene.tag("journal_clear_count").config[SemanticsProperties.Text].single().text.endsWith("· $number"))
                }
                try {
                    repeat(5) { scene.frame() }
                    search("journal_search", "radio")
                    scene.press("journal_copy")
                    scene.frame("windows-journal-copy-$width")
                    activate("journal_copy_selection")
                    val chosen = copied(1)
                    assertTrue("radio.example" in chosen && "hidden.example" !in chosen && "DNS" !in chosen)
                    scene.press("journal_copy")
                    activate("journal_copy_full")
                    val report = copied(2)
                    assertTrue("hidden.example" in report && "DNS" in report && "live.example" in report)
                    scene.press("journal_clear")
                    count(1)
                    activate("journal_clear_hidden")
                    count(2)
                    activate("journal_clear_cancel")
                    scene.press("journal_clear")
                    count(1)
                    source.value = source.value + radio.copy(id = "later")
                    repeat(4) { scene.frame() }
                    count(1)
                    scene.frame("windows-journal-clear-$width")
                    activate("journal_clear_yes")
                    scene.press("journal_log")
                    search("technical_search", "dns")
                    scene.frame("windows-technical-filter-$width")
                    scene.press("technical_copy")
                    val log = copied(3)
                    assertTrue("DNS" in log && "Начало сеанса" !in log && "radio.example" !in log)
                    search("technical_search", "missing")
                    assertTrue(scene.tag("technical_copy").config.contains(SemanticsProperties.Disabled))
                    assertFalse(scene.tag("technical_save").config.contains(SemanticsProperties.Disabled))
                    scene.press("journal_requests")
                    scene.tag("journal_search")
                } finally {
                    scene.close()
                }
            }
        } finally {
            controller.close()
        }
    }

    @Test fun journalDoesNotGuessFromSubstringsOrUseInternalChecks() {
        val flow = row("r", 123, 0)
        assertEquals(SiteRoute.UNKNOWN, journalRoute(flow.copy(chains = emptyList())))
        assertEquals(SiteRoute.VPN, journalRoute(flow.copy(chains = listOf("pipe-indirect"))))
        assertEquals(SiteRoute.VPN, journalRoute(flow.copy(chains = listOf("north-blocks"), primaryViaVpn = true)))
        assertFalse(journalSilent(flow.copy(active = true)))
        assertFalse(journalSilent(flow.copy(chains = listOf("reject"))))
        assertNull(flow.copy(inbound = "app-in").siteObservation())
        assertEquals(SiteRoute.DIRECT, flow.copy(chains = listOf("direct")).siteObservation()?.route)
    }

    @Test fun journalFindsBothRawAndDisplayedNamesAndTheTransport() {
        val sample = row("r", 1_000, 2_000).copy(rule = "final", chains = listOf("pipe-West", "proxy"))
        for (query in listOf("tcp", "итог", "final", "WEST", "через VPN")) {
            assertTrue(query, journalMatches(sample, "Радио", query, JournalKind.ALL))
        }
        assertFalse(journalMatches(sample, "Радио", "tcp", JournalKind.DIRECT))
    }

    @Test fun detailsStayWithTheLastObservedFlowWhenTheListReusesItsId() {
        val first = row("history", 1_790_000_000_200L, 1_200).copy(active = true)
        val source = mutableStateOf(listOf(first))
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-history")))
        var sent: SiteObservation? = null
        val scene = ImageComposeScene(612, 920, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Diagnostics(
                        TunnelSnapshot(TunnelStatus.RUNNING), CoreDiagnostics(), source.value, controller,
                        initialSelectedId = first.id, onCheckSite = { sent = it }
                    )
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.tag("journal_details")
            source.value = listOf(first.copy(download = 55_555, active = false))
            repeat(3) { scene.frame() }
            source.value = emptyList()
            repeat(3) { scene.frame() }
            scene.tag("journal_details")
            source.value = listOf(first.copy(host = "other.example", startedAt = first.startedAt + 700))
            repeat(3) { scene.frame() }
            scene.tag("journal_snapshot")
            scene.frame("windows-journal-frozen-entry")
            scene.press("site_check_open")
            val checked = checkNotNull(sent)
            assertEquals("radio.example", checked.address.host)
            assertEquals(55_555L, checked.download)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun relatedConnectionsCanBeFoundWithoutOpeningANetworkTool() {
        val song = row("player", 500, 300).copy(observedExit = "Осло · №2")
        val same = song.copy(id = "next", host = "Radio.Example")
        val other = song.copy(id = "extra", host = "old.radio.example")
        val source = mutableStateOf(listOf(song, same, other))
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-related")))
        val scene = ImageComposeScene(644, 920, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Diagnostics(
                        TunnelSnapshot(TunnelStatus.RUNNING), CoreDiagnostics(), source.value, controller,
                        initialSelectedId = song.id, onCheckSite = { error("A filter cannot send traffic") }
                    )
                }
            }
        }
        fun labels(node: SemanticsNode): List<String> =
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::labels)
        try {
            repeat(6) { scene.frame() }
            scene.frame("windows-journal-observed-exit")
            assertTrue("через VPN · Осло · №2" in labels(scene.tag("journal_details")))
            scene.press("journal_related")
            scene.tag("related_exit")
            scene.frame("windows-journal-related-choices")
            scene.press("related_address")
            assertTrue("Адрес · 2" in labels(scene.tag("related_filter")))
            assertFalse(labels(scene.tag("journal_list")).any { it.contains("old.radio") })
            scene.frame("windows-journal-related-address")
            assertEquals(2, labels(scene.tag("journal_list")).count { it == "Осло · №2" })
            source.value = listOf(other)
            repeat(4) { scene.frame() }
            assertTrue("Адрес · 0" in labels(scene.tag("related_filter")))
            scene.press("related_clear")
            assertTrue(labels(scene.tag("journal_list")).any { it.contains("old.radio") })
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun snapshotStaysStableAcrossAnIncomingBatchAndHandsOffTheSelectedRecord() {
        val source = mutableStateOf(listOf(row("b", 200, 1_200), row("a", 100, 0)))
        val deck = JournalTape()
        var sent: SiteObservation? = null
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-tape")))
        val scene = ImageComposeScene(726, 820, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Diagnostics(
                        TunnelSnapshot(TunnelStatus.RUNNING), CoreDiagnostics(), source.value, controller,
                        onCheckSite = { sent = it }, deck = deck
                    )
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.press("tape_open")
            val p = checkNotNull(deck.position)
            assertEquals("a", p.item.id)
            source.value = listOf(row("new", 340, 620))
            scene.frame()
            scene.press("tape_after")
            assertEquals("b", p.item.id)
            scene.press("site_check_open")
            assertEquals("b", sent?.id)
            scene.press("tape_close")
            assertNull(deck.position)
            scene.press("tape_open")
            assertEquals("new", deck.position?.item?.id)
        } finally {
            scene.close()
            controller.close()
        }
    }
}
