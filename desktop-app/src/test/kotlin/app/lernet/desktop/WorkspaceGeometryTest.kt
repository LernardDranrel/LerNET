package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.review.recordFrame
import java.awt.Insets
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class WorkspaceGeometryTest {
    @Test fun theInitialWindowFitsTheUsablePartOfItsOwnMonitor() {
        val secondary = DesktopWindowSize.workArea(Rectangle(-1093, -120, 1093, 614), Insets(0, 0, 45, 0))
        assertEquals(Rectangle(-1093, -120, 1093, 569), secondary)
        assertEquals(DpSize(1077.dp, 553.dp), DesktopWindowSize.MAIN.fit(secondary))
        assertEquals(DpSize(1077.dp, 553.dp), DesktopWindowSize.ANALYSIS.fit(secondary))
        assertEquals(DpSize(860.dp, 553.dp), DesktopWindowSize.EDITOR.fit(secondary))
        assertEquals(DpSize(560.dp, 553.dp), DesktopWindowSize.RECOVERY.fit(secondary))
        val small = DesktopWindowSize.workArea(Rectangle(1920, 0, 768, 576), Insets(24, 48, 48, 4))
        assertEquals(Rectangle(1968, 24, 716, 504), small)
        assertEquals(DpSize(370.dp, 488.dp), DesktopWindowSize.QUICK.fit(small))
        val large = Rectangle(0, 0, 1920, 1040)
        assertEquals(DpSize(1180.dp, 760.dp), DesktopWindowSize.MAIN.fit(large))
        for (window in DesktopWindowSize.entries) {
            for (area in listOf(small, secondary, large)) {
                val size = window.fit(area)
                assertTrue(size.width.value in 1f..area.width.toFloat())
                assertTrue(size.height.value in 1f..area.height.toFloat())
            }
        }
    }

    @Test fun cassetteOpensItsOwnDetailsAndTheEjectKeyOpensAnUnfocusedChooser() {
        val store = DesktopStore(Files.createTempDirectory("lernet-cassette-selection"))
        store.save(
            StoredState(
                profiles = listOf(
                    StoredProfile("a", "Основной", "VLESS", emptyList(), ""),
                    StoredProfile("b", "Резерв", "VLESS", emptyList(), ""),
                ),
                selectedProfileId = "a", mode = "PROXY", autostart = false
            )
        )
        val controller = DesktopController(
            store,
            SimpleTunnelGuard(
                { error("Unexpected firewall access") },
                { error("Unexpected adapter access") }, { error("Unexpected DHCP access") }
            )
        )
        try {
            for (width in listOf(690, 1280)) {
                val scene = ImageComposeScene(width, 870, Density(1f)) {
                    MaterialTheme(colorScheme = desktopColors) {
                        DesktopScreen(
                            controller, {}, {}, preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                            reducedMotion = true
                        )
                    }
                }
                var elapsed = 0L
                fun frames() {
                    repeat(6) {
                        elapsed += 64_000_000L
                        scene.render(elapsed).close()
                    }
                }
                fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
                fun tagged(tag: String) = scene.semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
                    .firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                fun tap(tag: String, fraction: Float) {
                    val rect = requireNotNull(tagged(tag)) { tag }.boundsInRoot
                    val position = Offset(rect.left + rect.width * fraction, rect.center.y)
                    scene.sendPointerEvent(PointerEventType.Press, position, buttons = PointerButtons(isPrimaryPressed = true))
                    scene.sendPointerEvent(PointerEventType.Release, position)
                    frames()
                }
                try {
                    frames()
                    for ((x, next) in listOf(.25f to "b", .75f to "a")) {
                        tap("home_profile_details", x)
                        assertNotNull("cassette details opened at $width / $x", tagged("cassette_inspection"))
                        assertNull(tagged("cancel_cassette_selection"))
                        requireNotNull(
                            tagged("cassette_close")
                        ).config[SemanticsActions.OnClick].action!!.invoke()
                        frames()
                        assertNull(tagged("cassette_inspection"))
                        tap("home_profile_change", .5f)
                        assertNotNull("eject opened chooser at $width", tagged("cancel_cassette_selection"))
                        assertFalse(
                            "search stays inactive",
                            requireNotNull(tagged("library_search")).config.getOrNull(SemanticsProperties.Focused) == true
                        )
                        tap("library_profile_$next", .4f)
                        assertEquals(next, controller.state.value.saved.selectedProfileId)
                        assertNull(tagged("cancel_cassette_selection"))
                    }
                } finally {
                    scene.close()
                }
            }
        } finally {
            controller.close()
        }
    }

    @Test fun railsMeetTheWholeHeaderAndKeepEveryActionInside() {
        val store = DesktopStore(Files.createTempDirectory("lernet-workspace-geometry"))
        store.save(
            StoredState(
                profiles = listOf(StoredProfile("a", "Germany", "VLESS", emptyList(), "")),
                selectedProfileId = "a", mode = "PROXY", autostart = false
            )
        )
        val controller = DesktopController(
            store,
            SimpleTunnelGuard(
                { error("Unexpected firewall access") },
                { error("Unexpected adapter access") }, { error("Unexpected DHCP access") }
            )
        )
        try {
            // Independent layout examples cover both docking boundaries, the roomier default shelf
            // for nested profiles, the proportional range and the upper bound.
            val shelves = listOf(
                690 to 0f, 736 to 0f, 760 to 0f, 761 to 254f, 1024 to 254f, 1061 to 254f, 1139 to 254f,
                1140 to 254f, 1280 to 254f, 1440 to 254f, 1480 to 258.26f, 1600 to 260f
            )
            for ((width, expectedLeft) in shelves) {
                for (scale in listOf(1f, 1.5f)) {
                    // Work areas above the taskbar, with room for the native window frame.
                    val height = when (width) {
                        736 -> 472
                        1061 -> 513
                        else -> 840
                    }
                    val scene = ImageComposeScene(width, height, Density(1f, scale), content = {
                        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                            Surface {
                                DesktopScreen(
                                    controller, {}, {}, showSidebarBrand = false, reducedMotion = true,
                                    preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                                    topChrome = { DesktopModeTabs(false, {}, WorkspaceStatus("Отключено"), true, showBrand = true) }
                                )
                            }
                        }
                    })
                    try {
                        repeat(4) { scene.render(it * 300_000_000L).close() }
                        fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
                        val nodes = scene.semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
                        fun bounds(tag: String) = nodes.firstOrNull {
                            it.config.getOrNull(SemanticsProperties.TestTag) == tag
                        }?.boundsInRoot
                        val header = requireNotNull(bounds("workspace_header"))
                        val settings = requireNotNull(bounds("top_settings"))
                        val library = bounds("workspace_library")
                        val inspector = bounds("workspace_inspector")
                        val expectedRight = if (width >= 1140) (width * .19f).coerceIn(228f, 280f) else 0f
                        assertEquals("$width left", expectedLeft, library?.width ?: 0f, 1f)
                        assertEquals("$width right", expectedRight, inspector?.width ?: 0f, 1f)
                        assertEquals(bounds("library_grip")?.right ?: 0f, header.left, 1f)
                        if (library != null) assertEquals(library.right, requireNotNull(bounds("library_grip")).left, 1f)
                        assertEquals(bounds("inspector_grip")?.left ?: width.toFloat(), header.right, 1f)
                        if (inspector != null) assertEquals(inspector.left, requireNotNull(bounds("inspector_grip")).right, 1f)
                        assertTrue("settings gutter at $width / $scale", header.right - settings.right >= 8f)
                        assertTrue(header.bottom - settings.bottom >= 4f)
                        val socket = requireNotNull(bounds("console_socket"))
                        val console = requireNotNull(bounds("home_center"))
                        val expectedDiameter = if (height < 600) {
                            128f
                        } else if (console.width >= 566 * scale) {
                            (console.width * .25f).coerceIn(145f, 190f)
                        } else {
                            (console.width * .31f).coerceIn(91f, 128f)
                        }
                        assertEquals("power fits the faceplate at $width / $scale", expectedDiameter, socket.height, 1f)
                        assertEquals("the button is round at $width / $scale", socket.height, socket.width, 1f)
                        val footer = requireNotNull(bounds("workspace_footer"))
                        assertTrue("navigation at $width: $footer", footer.bottom <= height && footer.height >= 48f)
                        assertTrue("header at $width: $header", header.top >= 0f && header.bottom < footer.top)
                        assertTrue("visible socket at $width / $scale: $socket", socket.top >= header.bottom && socket.bottom <= footer.top)
                        if (height < 600 && scale > 1f) {
                            val name = "windows-work-area-$width-150.png"
                            val directory = Files.createDirectories(Path.of("build/ux-states"))
                            scene.render(1_260_000_000L).use { frame ->
                                frame.encodeToData(EncodedImageFormat.PNG)!!.use { Files.write(directory.resolve(name), it.bytes) }
                            }
                            recordFrame(name, scene)
                        }
                        val keys = listOf("top_profiles", "top_routes", "top_diagnostics").map { requireNotNull(bounds(it)) }
                        keys.forEach { key ->
                            assertTrue("navigation hit area at $width / $scale: $key", key.height >= 48f)
                            assertTrue(key.top >= footer.top && key.bottom <= footer.bottom)
                            assertEquals(keys.first().width, key.width, 1f)
                        }
                        if (width == 1280) {
                            val frame = scene.render(1_300_000_000L).use { image ->
                                image.encodeToData(EncodedImageFormat.PNG)!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
                            }
                            for (label in listOf("Добавить конфиг или папку", "Проверить все конфиги")) {
                                val cap = nodes.first { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                                assertCentredInk(frame, cap, label)
                            }
                        }
                        if (width == 1280 && scale == 1f) {
                            val console = requireNotNull(bounds("home_center"))
                            val cassette = requireNotNull(bounds("home_profile_line"))
                            assertTrue("cassette inside the deck at $width", cassette.left > console.left && cassette.right < console.right)
                            if (console.width >= 580f) {
                                assertTrue("socket occupies the left bay", socket.left >= console.left && socket.right < cassette.left)
                                assertTrue(
                                    "cassette and socket share a row",
                                    cassette.top <= socket.bottom && socket.top <= cassette.bottom
                                )
                            } else {
                                assertEquals("power shares the deck centre", console.center.x, socket.center.x, 1f)
                                assertEquals("cassette shares the deck centre", console.center.x, cassette.center.x, 1f)
                                assertTrue("deck extends below the socket", cassette.top > socket.bottom)
                            }
                        }
                        if (library != null) {
                            val search = requireNotNull(bounds("library_search"))
                            val row = requireNotNull(bounds("library_profile_a"))
                            assertTrue(search.left - library.left >= 9f && library.right - search.right >= 9f)
                            assertTrue(row.top - search.bottom >= 10f)
                            assertTrue(search.height >= 37f)
                        }
                    } finally {
                        scene.close()
                    }
                }
            }
        } finally {
            controller.close()
        }
    }

    private fun assertCentredInk(image: BufferedImage, node: SemanticsNode, label: String) {
        val cap = node.boundsInRoot
        val ink = mutableListOf<Pair<Int, Int>>()
        for (y in cap.top.toInt() + 4 until cap.bottom.toInt() - 4) {
            for (x in cap.left.toInt() + 4 until cap.right.toInt() - 4) {
                if ((image.getRGB(x, y) shr 8 and 255) > 180) ink += x to y
            }
        }
        assertTrue("$label has a legible mark", ink.size >= 12)
        val centreX = (ink.minOf { it.first } + ink.maxOf { it.first } + 1) / 2f
        val centreY = (ink.minOf { it.second } + ink.maxOf { it.second } + 1) / 2f
        assertEquals(label, cap.center.x, centreX, 1f)
        // The recess below an unpressed cap is two pixels deeper than the lip above.
        assertEquals(label, cap.center.y - 1f, centreY, 1f)
    }
}
