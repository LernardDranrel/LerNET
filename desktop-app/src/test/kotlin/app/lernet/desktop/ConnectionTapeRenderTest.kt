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
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.ui.controls.ConnectionTapePanel
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.TapePosition
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ConnectionTapeRenderTest {
    private val dir = File("build/reports/ui/tape").apply { mkdirs() }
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
        } finally { scene.close() }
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
        } finally { scene.close() }
    }

    private fun row(id: String, start: Long, download: Long) =
        LiveConnection(id, "radio.example", "192.0.2.10:443", "", "Музыка", listOf("proxy"),
            700, download, "", "tcp", active = false, lastSeenAt = start + 23, port = 443, startedAt = start)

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

    @Test fun snapshotStaysStableAcrossAnIncomingBatchAndHandsOffTheSelectedRecord() {
        val source = mutableStateOf(listOf(row("b", 200, 1_200), row("a", 100, 0)))
        val deck = JournalTape()
        var sent: SiteObservation? = null
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-tape")))
        val scene = ImageComposeScene(726, 820, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Diagnostics(TunnelSnapshot(TunnelStatus.RUNNING), CoreDiagnostics(), source.value, controller,
                        onCheckSite = { sent = it }, deck = deck)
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
        } finally { scene.close(); controller.close() }
    }
}
