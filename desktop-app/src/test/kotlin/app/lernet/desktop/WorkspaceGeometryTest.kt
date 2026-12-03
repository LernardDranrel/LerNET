package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.desktop.protection.SimpleTunnelGuard
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class WorkspaceGeometryTest {
    @Test fun railsMeetTheWholeHeaderAndKeepEveryActionInside() {
        val store = DesktopStore(Files.createTempDirectory("lernet-workspace-geometry"))
        store.save(StoredState(profiles = listOf(StoredProfile("a", "Germany", "VLESS", emptyList(), "")),
            selectedProfileId = "a", mode = "PROXY", autostart = false))
        val controller = DesktopController(store, SimpleTunnelGuard({ error("Unexpected firewall access") },
            { error("Unexpected adapter access") }, { error("Unexpected DHCP access") }))
        try {
            for (width in listOf(690, 760, 761, 1024, 1139, 1140, 1280, 1440)) {
                for (scale in listOf(1f, 1.5f)) {
                    val scene = ImageComposeScene(width, 840, Density(1f, scale), content = {
                        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                            Surface {
                                DesktopScreen(controller, {}, {}, showSidebarBrand = false, reducedMotion = true,
                                    preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                                    topChrome = { DesktopModeTabs(false, {}, WorkspaceStatus("Отключено"), true, showBrand = true) })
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
                        val expectedLeft = if (width > 760) (width * .21f).coerceIn(228f, 278f) else 0f
                        val expectedRight = if (width >= 1140) (width * .23f).coerceIn(255f, 324f) else 0f
                        assertEquals("$width left", expectedLeft, library?.width ?: 0f, 1f)
                        assertEquals("$width right", expectedRight, inspector?.width ?: 0f, 1f)
                        assertEquals(bounds("library_grip")?.right ?: 0f, header.left, 1f)
                        if (library != null) assertEquals(library.right, requireNotNull(bounds("library_grip")).left, 1f)
                        assertEquals(bounds("inspector_grip")?.left ?: width.toFloat(), header.right, 1f)
                        if (inspector != null) assertEquals(inspector.left, requireNotNull(bounds("inspector_grip")).right, 1f)
                        assertTrue("settings gutter at $width / $scale", header.right - settings.right >= 8f)
                        assertTrue(header.bottom - settings.bottom >= 4f)
                        val socket = requireNotNull(bounds("console_socket"))
                        val expectedDiameter = if (width <= 760) 133f else (width * .15f).coerceIn(123f, 179f)
                        assertEquals("power uses the viewport at $width / $scale", expectedDiameter, socket.height, 1f)
                        if (width == 1280) {
                            val frame = scene.render(1_300_000_000L).use { image ->
                                image.encodeToData(EncodedImageFormat.PNG)!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
                            }
                            for (label in listOf("Добавить конфиг или папку", "Действия библиотеки")) {
                                val cap = nodes.first { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                                assertCentredInk(frame, cap, label)
                            }
                        }
                        if (width == 1280 && scale == 1f) {
                            val console = requireNotNull(bounds("home_center"))
                            val cassette = requireNotNull(bounds("home_profile_line"))
                            assertEquals("power shares the deck centre", console.center.x, socket.center.x, 1f)
                            assertEquals("cassette shares the deck centre", console.center.x, cassette.center.x, 1f)
                            assertTrue("deck extends below the socket", cassette.top > socket.bottom)
                            assertTrue("cassette fits between the fasteners", cassette.width in 260f..386f)
                        }
                        if (library != null) {
                            val search = requireNotNull(bounds("library_search"))
                            val row = requireNotNull(bounds("library_profile_a"))
                            assertTrue(search.left - library.left >= 9f && library.right - search.right >= 9f)
                            assertTrue(row.top - search.bottom >= 10f)
                            assertTrue(search.height >= 37f)
                        }
                    } finally { scene.close() }
                }
            }
        } finally { controller.close() }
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
