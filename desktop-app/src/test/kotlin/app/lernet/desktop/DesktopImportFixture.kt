package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.review.recordFrame
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.SubscriptionReviewHost
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

@OptIn(ExperimentalComposeUiApi::class)
abstract class DesktopImportFixture {
    protected val source = "https://updates.example.test/PRIVATE?auth=PRIVATE"
    protected val first = "trojan://PRIVATE@127.0.0.1:3101#Первый"
    protected val second = "trojan://PRIVATE@127.0.0.1:3102#Второй"
    protected val sample = """{"type":"socks","tag":"Local","server":"127.0.0.1","server_port":2033}"""
    protected val library = StoredState(
        groups = listOf(StoredGroup("lab", "Лаборатория"), StoredGroup("other", "Другие")),
        mode = "PROXY", autostart = false, crashGuard = false
    )

    protected inner class Fixture(
        val firstReader: (suspend (Path) -> String)? = null,
        val readClipboard: (() -> String?)? = null,
    ) : AutoCloseable {
        val checked = mutableListOf<String>()
        val dir = Files.createTempDirectory("lernet-desktop-import")
        val store = DesktopStore(dir).also { it.save(library) }
        val calls = AtomicInteger()
        val commits = AtomicInteger()
        var picker: Path? = null
        var clip: String? = null
        var fail = false

        @Volatile var feed: String? = null

        @Volatile var beforeReply: suspend (Int) -> Unit = {}
        val controller = DesktopController(
            store,
            SimpleTunnelGuard(
                { error("No firewall") }, { error("No adapters") },
                { error("No DHCP") }
            ),
            importer = ImportCoordinator { url, _ ->
                check(url == source)
                val response = feed
                val request = calls.incrementAndGet()
                beforeReply(request)
                if (request == 1 && response == null) {
                    RemoteTextFetcher.Result.Err("Нет ответа")
                } else {
                    RemoteTextFetcher.Result.Ok(response ?: "$first\n$second", "text/plain", mapOf("profile-update-interval" to "6"))
                }
            }
        )
        var open by mutableStateOf(true)
        val scene = ImageComposeScene(464, 720, Density(1f), content = {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    val ui by controller.state.collectAsState()
                    SubscriptionReviewHost(controller.subscriptions.approval)
                    if (firstReader != null) {
                        FirstProfilePanel(
                            { checked += it }, {}, {},
                            fileSlot = { receive -> FirstDesktopFile(receive, { picker }, firstReader) }
                        )
                    } else if (open) {
                        ImportDialog(
                            ui.saved,
                            { open = false },
                            initialFolder = "lab",
                            actions = DesktopImportActions(
                                download = controller.imports::download,
                                save = { result, folder, name ->
                                    commits.incrementAndGet()
                                    if (fail) error("PRIVATE")
                                    controller.imports.save(result, folder, name)
                                },
                                restore = { offer, links -> controller.archives.save(offer, links, false, null) },
                                choose = { picker },
                                paste = readClipboard ?: { clip },
                            ),
                        )
                    }
                }
            }
        })

        fun draw() {
            Snapshot.sendApplyNotifications()
            scene.render().close()
        }
        fun waitFor(condition: () -> Boolean) {
            val end = System.nanoTime() + 8_000_000_000
            do {
                draw()
                if (condition()) return
                Thread.sleep(12)
            } while (System.nanoTime() < end)
            Assert.fail(
                "Missing state, available tags: " + nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            )
        }
        fun nodes(): List<SemanticsNode> {
            fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
            return scene.semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
        }
        fun find(key: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == key }
        fun tag(key: String) = requireNotNull(find(key)) { key }
        fun texts() = nodes().flatMap { row ->
            row.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(row.config.getOrNull(SemanticsProperties.EditableText)?.text)
        }.joinToString(" ")
        fun enabled() = !tag("import_submit").config.contains(SemanticsProperties.Disabled)
        fun input(tag: String, raw: String) {
            assertTrue(tag(tag).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(raw)))
            repeat(3) { draw() }
        }
        fun click(key: String, twice: Boolean = false) {
            val control = tag(key)
            assertFalse(control.config.contains(SemanticsProperties.Disabled))
            val press = control.config[SemanticsActions.OnClick].action!!
            assertTrue(press())
            if (twice) press()
            repeat(3) { draw() }
        }

        fun tap(point: Offset, time: Long) {
            scene.sendPointerEvent(PointerEventType.Move, point, timeMillis = time)
            scene.sendPointerEvent(PointerEventType.Press, point, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true))
            scene.sendPointerEvent(PointerEventType.Release, point, timeMillis = time + 40)
            repeat(3) { draw() }
        }
        fun shot(name: String) {
            repeat(3) { draw() }
            scene.render().use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
                recordFrame("$name.png", scene)
            }
        }
        override fun close() {
            scene.close()
            controller.close()
        }
    }
}
