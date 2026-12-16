package app.lernet.desktop

import androidx.compose.foundation.layout.Column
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
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.review.recordFrame
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class PaneInteractionTest {
    @Test fun traceDetailsAndCountryPinsUseTheSameRecordedRoute() {
        val trace = TraceSnapshot(
            target = "vpn.example",
            message = "Маршрут до сервера найден", outcome = TraceOutcome.REACHED,
            hops = listOf(
                TraceHop(1, "192.168.1.1"),
                TraceHop(2), TraceHop(3, "77.88.8.8", 14, "RU"), TraceHop(4, "8.8.8.8", 72, "US", 15169)
            )
        )
        val scene = ImageComposeScene(620, 1100, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface {
                    Column {
                        HopJourney(trace, trace.target) { error("Unexpected live tracert") }
                    }
                }
            }
        }
        var clock = 0L
        fun settle() {
            repeat(6) {
                clock += 50
                scene.render(clock * 1_000_000L).close()
            }
        }
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
        fun nodes() = scene.semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
        fun tagged(key: String) = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == key }
        fun click(key: String) {
            assertTrue(tagged(key).single().config[SemanticsActions.OnClick].action!!.invoke())
            settle()
        }
        try {
            settle()
            val hint = tagged("trace_notice").single().config[SemanticsProperties.Text].single().text
            assertTrue(hint.contains("только по кнопке") && hint.contains("мимо VPN"))
            assertEquals(trace.target, tagged("trace_destination").single().config[SemanticsProperties.Text].single().text)
            click("route_hop_4")
            click("trace_details")
            assertEquals(1, tagged("route_world").size)
            assertTrue(nodes().any { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "AS15169" in it.text } })
            scene.render((clock + 300) * 1_000_000L).use { frame ->
                frame.encodeToData(EncodedImageFormat.PNG)!!.use {
                    val file = File("build/ux-states/windows-trace-map.png")
                    file.parentFile.mkdirs()
                    file.writeBytes(it.bytes)
                    recordFrame(file.name, scene)
                }
            }
        } finally {
            scene.close()
        }
    }

    @Test fun selectFolderResizeAndRestoreWithoutOpeningAConnection() {
        Workspace().use { frame -> frame.checkPanels() }
    }

    private class Workspace : AutoCloseable {
        private val store = DesktopStore(Files.createTempDirectory("lernet-adjustable-panes"))

        init {
            store.save(
                StoredState(
                    profiles = listOf(
                        StoredProfile("de", "Germany", "VLESS", emptyList(), "", groupId = "work"),
                        StoredProfile("nl", "Netherlands", "VLESS", emptyList(), "", groupId = "work")
                    ),
                    groups = listOf(StoredGroup("work", "Работа")), selectedProfileId = "de", mode = "PROXY", autostart = false
                )
            )
        }

        private val controller = DesktopController(
            store,
            SimpleTunnelGuard(
                { error("Unexpected firewall access") },
                { error("Unexpected adapter access") }, { error("Unexpected DHCP access") }
            )
        )
        private val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface {
                    DesktopScreen(
                        controller,
                        DesktopNavigation({}, onOpenNetwork = {}),
                        preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                        appearance = DesktopAppearance(reducedMotion = true, showSidebarBrand = false),
                    )
                }
            }
        }
        private var clock = 0L
        private fun settle() {
            repeat(6) {
                clock += 50
                scene.render(clock * 1_000_000L).close()
            }
        }
        private fun hierarchy(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::hierarchy)
        private fun find(tag: String) = scene.semanticsOwners.flatMap { hierarchy(it.unmergedRootSemanticsNode) }
            .firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        private fun tagged(tag: String) = requireNotNull(find(tag)) { tag }
        private fun assertCountryPosition(id: String, code: String, name: String) {
            val title = hierarchy(tagged("library_profile_" + id)).first { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name }
            }.boundsInRoot
            val flag = tagged("flag_" + code).boundsInRoot
            assertEquals("flag belongs to the text column", title.left, flag.left, 1f)
            assertTrue("flag sits below the name", flag.top >= title.bottom - 1f)
            assertEquals("4:3 flag", flag.width * 3f, flag.height * 4f, 3f)
        }
        private fun click(tag: String) {
            assertTrue(tagged(tag).config[SemanticsActions.OnClick].action!!.invoke())
            settle()
        }
        private fun resize(tag: String, delta: Float) {
            val point = tagged(tag).boundsInRoot.center
            fun pointer(type: PointerEventType, at: Offset, down: Boolean = false) {
                clock += 20
                scene.sendPointerEvent(type, at, timeMillis = clock, buttons = PointerButtons(isPrimaryPressed = down))
                settle()
            }
            pointer(PointerEventType.Move, point)
            pointer(PointerEventType.Press, point, true)
            pointer(PointerEventType.Move, point + Offset(delta * .3f, 0f), true)
            pointer(PointerEventType.Move, point + Offset(delta, 0f), true)
            pointer(PointerEventType.Release, point + Offset(delta, 0f))
        }
        fun checkPanels() {
            settle()
            assertCountryPosition("de", "DE", "Germany")
            assertCountryPosition("nl", "NL", "Netherlands")
            click("library_expand_work")
            assertNull(find("library_profile_de"))
            assertNull(store.load().selectedFolderId)
            click("library_folder_work")
            assertEquals("work", store.load().selectedFolderId)
            assertNull(find("library_profile_de"))
            click("library_expand_work")
            val left = tagged("workspace_library").boundsInRoot.width
            val right = tagged("workspace_inspector").boundsInRoot.width
            resize("library_grip", 72f)
            val newLeft = tagged("workspace_library").boundsInRoot.width
            assertTrue("library resized: $left to $newLeft", newLeft > left + 40f)
            assertEquals(right, tagged("workspace_inspector").boundsInRoot.width, 1f)
            resize("inspector_grip", -56f)
            val newRight = tagged("workspace_inspector").boundsInRoot.width
            assertTrue(newRight > right + 26f)
            click("library_open")
            assertNull(find("workspace_library"))
            click("inspector_toggle")
            assertNull(find("workspace_inspector"))
            click("library_open")
            click("inspector_toggle")
            assertEquals(newLeft, tagged("workspace_library").boundsInRoot.width, 1f)
            assertEquals(newRight, tagged("workspace_inspector").boundsInRoot.width, 1f)
            assertCountryPosition("de", "DE", "Germany")
            assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            scene.render((clock + 300) * 1_000_000L).use { frame ->
                frame.encodeToData(EncodedImageFormat.PNG)!!.use {
                    val file = File("build/ux-states/workspace-panels.png")
                    file.parentFile.mkdirs()
                    file.writeBytes(it.bytes)
                    recordFrame(file.name, scene)
                }
            }
        }

        override fun close() {
            scene.close()
            controller.close()
        }
    }
}
