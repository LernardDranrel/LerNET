package app.lernet.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import app.lernet.desktop.protection.SimpleTunnelGuard
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class LibraryGestureTest {
    @Test fun smallMovementsDoNotReparentAndTheSameShelfWorksInBothModes() {
        ShelfFixture().use {
            it.checkSelectionAndDrag()
            it.checkFolderAndImport()
            it.checkFilterAcrossModes()
        }
    }

    private class ShelfFixture : AutoCloseable {
        private val store = DesktopStore(Files.createTempDirectory("lernet-library-input"))
        private fun profile(id: String, folder: String?) = StoredProfile(id, id, "JSON", emptyList(), "", groupId = folder)
        private val seed = listOf(profile("a", "work"), profile("b", "work"), profile("c", "home"), profile("loose", null))

        init {
            store.save(
                StoredState(
                    profiles = seed, groups = listOf(StoredGroup("work", "Работа"), StoredGroup("home", "Дом")),
                    selectedProfileId = "b", mode = "PROXY", autostart = false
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
        private val normalized = controller.state.value.saved.profiles
        private val expert = mutableStateOf(true)
        private val inspected = mutableListOf<String>()
        private val shelf = DesktopShelfView()
        private val scene = ImageComposeScene(320, 920, Density(1f), content = {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Box(Modifier.fillMaxSize()) {
                    if (expert.value) {
                        ExpertConfigShelf(controller, shelf) { id, _ -> inspected += id }
                    } else {
                        val ui by controller.state.collectAsState()
                        ConfigList(
                            DesktopShelfSource(
                                ui.saved,
                                tunnel = TunnelSnapshot(TunnelStatus.STOPPED),
                                probes = emptyMap(),
                            ),
                            controller,
                            commands = ShelfCommands(
                                onImport = {},
                                onGroupRoutes = {},
                                onExportGroup = {},
                                onSelect = {},
                            ),
                            shelfView = shelf,
                        ) {}
                    }
                }
            }
        })
        private var time = 0L
        private fun render() {
            time += 35
            scene.render(time * 1_000_000L).close()
        }
        private fun nodes(): List<SemanticsNode> {
            fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
            return scene.semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
        }
        private fun tag(key: String) =
            requireNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == key }) { key }
        private fun hasText(node: SemanticsNode, value: String) =
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
        private fun act(node: SemanticsNode) {
            assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
            repeat(5) { render() }
        }
        private fun press(type: PointerEventType, at: Offset, down: Boolean = false) {
            time += 17
            scene.sendPointerEvent(type, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = down))
            render()
        }
        private fun begin(): Offset {
            val point = tag("library_profile_a").boundsInRoot.center
            press(PointerEventType.Move, point)
            press(PointerEventType.Press, point, true)
            return point
        }
        private fun drop(end: Offset) {
            press(PointerEventType.Move, end, true)
            press(PointerEventType.Release, end)
            repeat(4) { render() }
        }
        private fun folder() = store.load().profiles.first { it.id == "a" }.groupId

        fun checkSelectionAndDrag() {
            repeat(6) { render() }
            assertEquals(false, tag("library_profile_b").config[SemanticsProperties.Selected])
            expert.value = false
            repeat(5) { render() }
            assertEquals(true, tag("library_profile_b").config[SemanticsProperties.Selected])
            expert.value = true
            repeat(5) { render() }
            assertEquals(false, tag("library_profile_b").config[SemanticsProperties.Selected])
            for (shift in listOf(1f, 4f, 7f)) {
                drop(begin() + Offset(shift, 0f))
                assertEquals(seed, store.load().profiles)
            }
            assertEquals(listOf("a", "a", "a"), inspected)
            drop(begin() + Offset(12f, 0f))
            assertEquals(seed, store.load().profiles)
            begin()
            drop(Offset(130f, 866f))
            assertEquals(seed, store.load().profiles)
            begin()
            drop(tag("library_folder_home").boundsInRoot.center)
            assertEquals("home", folder())
            act(tag("undo_delete"))
            assertEquals(normalized, store.load().profiles)
            begin()
            drop(tag("library_folder_home").boundsInRoot.center)
            assertEquals("home", folder())
            for (after in listOf(false, true)) {
                begin()
                val target = tag("library_profile_b").boundsInRoot
                drop(Offset(target.center.x, if (after) target.bottom - 5f else target.top + 5f))
                assertEquals(
                    if (after) listOf("b", "a") else listOf("a", "b"),
                    store.load().profiles.filter { it.groupId == "work" }.map { it.id }
                )
            }
            val start = begin()
            press(PointerEventType.Move, start + Offset(12f, 0f), true)
            drop(
                requireNotNull(nodes().firstOrNull { hasText(it, "На верхний уровень") }) { "Root pocket during drag" }.boundsInRoot.center
            )
            assertNull(folder())
            assertEquals("b", store.load().selectedProfileId)
            val snapshot = store.load().profiles
            controller.library.dropProfile("a", "missing", null, false)
            controller.library.dropProfile("a", "a", "work", true)
            controller.library.dropProfile("a", "loose", "work", false)
            assertEquals(snapshot, store.load().profiles)
        }

        private fun addMenu() = act(
            nodes().first {
                "Добавить конфиг или папку" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
        )

        fun checkFolderAndImport() {
            addMenu()
            act(nodes().first { hasText(it, "Создать папку") })
            val field = tag("library_rename_input")
            field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Студия"))
            render()
            act(nodes().first { hasText(it, "Сохранить") && it.config.contains(SemanticsActions.OnClick) })
            assertTrue(store.load().groups.any { it.name == "Студия" })
            addMenu()
            act(nodes().first { hasText(it, "Импортировать конфиг") })
            val importField = tag("import_input")
            importField.config[SemanticsActions.SetText].action!!.invoke(
                AnnotatedString("""{"outbounds":[{"type":"socks","tag":"Lab","server":"192.0.2.1","server_port":1080}]}""")
            )
            render()
            repeat(180) {
                if (tag("import_submit").config.contains(SemanticsProperties.Disabled)) {
                    Thread.sleep(8)
                    render()
                }
            }
            assertFalse(tag("import_submit").config.contains(SemanticsProperties.Disabled))
            act(tag("import_submit"))
            repeat(110) {
                if (store.load().profiles.size == seed.size ||
                    nodes().any {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "import_dialog"
                    }
                ) {
                    Thread.sleep(12)
                    render()
                }
            }
            assertEquals(seed.size + 1, store.load().profiles.size)
        }

        fun checkFilterAcrossModes() {
            val added = store.load().profiles.single { p -> seed.none { it.id == p.id } }
            expert.value = false
            repeat(5) { render() }
            assertNotNull(tag("library_profile_" + added.id))
            expert.value = true
            repeat(5) { render() }
            assertNotNull(tag("library_profile_" + added.id))
            val search = tag("library_search")
            search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("192.0.2.1 1080"))
            repeat(80) {
                if (!nodes().any { hasText(it, "Найдено · 1") }) {
                    Thread.sleep(12)
                    render()
                }
            }
            assertTrue(nodes().any { hasText(it, "Найдено · 1") })
            assertNotNull(tag("library_profile_" + added.id))
            assertFalse(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "library_profile_loose" })
            act(tag("library_filter"))
            act(nodes().first { hasText(it, "Из подписок") && it.config.contains(SemanticsActions.OnClick) })
            assertNotNull(tag("library_empty_filter"))
            act(tag("library_filter_reset"))
            assertNotNull(tag("library_profile_" + added.id))
            assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
        }

        override fun close() {
            scene.close()
            controller.close()
        }
    }
}
