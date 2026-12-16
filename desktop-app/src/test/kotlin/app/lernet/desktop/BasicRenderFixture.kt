package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.review.recordFrame
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.rules.TestRule

/** Mockup 03: rules, journal and settings open from the top; «Дополнительно» in settings is folded. */
@OptIn(ExperimentalComposeUiApi::class)
internal abstract class BasicRenderFixture {
    @get:Rule val sceneThread: TestRule = SceneThreadRule()

    protected var frameTime = 0L
    protected fun nextFrame() = frameTime.also { frameTime += 100_000_000 }

    protected fun reviewShelf(checkShelf: (ImageComposeScene, DesktopController) -> Unit) {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-expert-library"))
        val socket = StoredOutbound("de", "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":1}""")
        store.save(
            StoredState(
                groups = listOf(StoredGroup("base", "База")), mode = "PROXY", autostart = false, crashGuard = false,
                profiles = listOf(StoredProfile("de", "Основной", "JSON_PASTE", listOf(socket), "de", groupId = "base")),
                selectedProfileId = "de",
            )
        )
        val controller = DesktopController(store, runtime = WindowsRuntime(coreExecutable = { error("Offline library") }))
        val shelf = DesktopShelfView()
        val scene = ImageComposeScene(460, 750, Density(1f, 1.5f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        ExpertConfigShelf(controller, shelf) { _, _ -> error("Unexpected navigation") }
                    }
                }
            }
        }
        try {
            checkShelf(scene, controller)
        } finally {
            scene.close()
            controller.close()
        }
    }

    protected fun command(scene: ImageComposeScene, key: String): () -> Boolean =
        awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            .config[SemanticsActions.OnClick].action!!

    protected fun click(scene: ImageComposeScene, title: String) {
        fun owner(node: SemanticsNode?): SemanticsNode? = when {
            node == null -> null
            node.config.getOrNull(SemanticsActions.OnClick) != null -> node
            else -> owner(node.parent)
        }
        val node = owner(
            awaitNode(scene, title) {
                title in texts(it) || title in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
        )!!
        node.config[SemanticsActions.OnClick].action!!.invoke()
        scene.render(nextFrame()).close()
    }

    protected fun awaitNode(scene: ImageComposeScene, description: String, matches: (SemanticsNode) -> Boolean): SemanticsNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            Snapshot.sendApplyNotifications()
            scene.render(nextFrame()).close()
            nodes(scene).firstOrNull(matches)?.let { return it }
            Thread.sleep(10)
        } while (System.nanoTime() < deadline)
        throw AssertionError("Missing $description. Visible: ${nodes(scene).flatMap(::texts)}")
    }

    protected fun screenshot(scene: ImageComposeScene, name: String) {
        repeat(4) { scene.render(nextFrame()).close() }
        scene.render(nextFrame()).use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }

    protected fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
    }

    protected fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
}
