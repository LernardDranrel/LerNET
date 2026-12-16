package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.parse.ImportCoordinator
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.review.ProfileEditorFixture as Fixture
import app.lernet.review.recordFrame
import app.lernet.ui.controls.ProfileProperty
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
abstract class DesktopProfileFixture {
    protected class Frame(
        val profile: StoredProfile,
        startPage: ProfileProperty,
        width: Int = 520,
        height: Int = 820,
        scale: Float = 1.25f,
    ) : AutoCloseable {
        val store = DesktopStore(Files.createTempDirectory("lernet-profile-edit"))
        private val groups = profile.subscriptionUrl?.let { listOf(StoredGroup("g", "Каталог", subscriptionUrl = it)) }.orEmpty()
        init {
            store.save(
                StoredState(
                    profiles = listOf(profile), selectedProfileId = profile.id, mode = "PROXY",
                    autostart = false, crashGuard = false, groups = groups
                )
            )
        }
        val controller = DesktopController(
            store,
            SimpleTunnelGuard(
                { error("No firewall") }, { error("No adapter") },
                { error("No DHCP") }
            ),
            runtime = WindowsRuntime(
                readDiagnostics = { CoreDiagnostics() },
                coreExecutable = { error("No native process") },
            ),
            checks = WindowsLinkChecks(networkSignature = { "fixture" }, physicalConnected = { true }),
            importer = ImportCoordinator { _, _ -> error("No external HTTP") },
        )
        var closed = 0
        private val previous = mutableStateOf<StoredState?>(null)
        fun holdLibrary() {
            previous.value = controller.state.value.saved
            render()
        }
        fun releaseLibrary() {
            previous.value = null
            render()
        }

        private val scene = ImageComposeScene(width, height, Density(1f, scale), content = {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val current = previous.value ?: controller.state.collectAsState().value.saved
                DesktopProfileEditor(
                    current.profiles.firstOrNull { it.id == profile.id } ?: profile,
                    current,
                    controller,
                    DesktopProfileActions(onClose = { closed++ }),
                    true,
                    startPage,
                )
            }
        })
        private var time = 0L
        private fun draw() {
            time += 75
            Snapshot.sendApplyNotifications()
            scene.render(time * 1_000_000L).close()
        }
        fun render() {
            repeat(6) { draw() }
            val deadline = System.nanoTime() + 10_000_000_000L
            while ((tagged("profile_pending") != null || tagged("profile_copying") != null) && System.nanoTime() < deadline) {
                Thread.sleep(6)
                draw()
            }
            assertNull(tagged("profile_pending"))
            assertNull(tagged("profile_copying"))
            draw()
        }
        fun awaitReceipt() {
            val deadline = System.nanoTime() + 10_000_000_000L
            while (tagged("message_close") == null && System.nanoTime() < deadline) {
                Thread.sleep(6)
                draw()
            }
            render()
            node("message_close")
        }

        fun capture(id: String) {
            time += 150
            scene.render(time * 1_000_000L).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-editor-$id.png").writeBytes(bytes)
                recordFrame("win-editor-$id.png", scene)
            }
        }
        fun nodes(): List<SemanticsNode> {
            fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)
            return scene.semanticsOwners.flatMap { all(it.rootSemanticsNode) }
        }
        fun tagged(id: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun node(id: String) = requireNotNull(tagged(id)) { id }
        fun act(n: SemanticsNode) {
            assertTrue(n.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }
        fun click(id: String) = act(node(id))
        fun set(id: String, text: String) {
            assertTrue(node(id).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
            render()
        }
        fun back() = act(
            nodes().first { n ->
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("К свойствам кассеты") == true
            }
        )
        fun choose(number: Int, captureName: String? = null) {
            click("profile_exit_picker")
            set("profile_exit_search", "node-$number.")
            val tag = "profile_exit_$number"
            val deadline = System.nanoTime() + 10_000_000_000L
            while (tagged(tag) == null && System.nanoTime() < deadline) {
                Thread.sleep(5)
                render()
            }
            val texts = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            assertFalse(texts.any { "PRIVATE" in it.text })
            if (captureName != null) capture(captureName)
            click(tag)
        }
        override fun close() {
            scene.close()
            controller.close()
        }
    }

    protected fun library(subscription: Boolean, start: ProfileProperty = ProfileProperty.DETAILS): Frame {
        val profile = Fixture.original(subscription)
        return Frame(
            StoredProfile(
                profile.id, profile.name, profile.source,
                profile.outbounds.map { StoredOutbound(it.id, it.tag, it.type, it.singBoxJson) }, profile.selectedOutboundId,
                dnsJson = profile.dnsJson, dnsPolicy = profile.dnsPolicy, groupId = if (subscription) "g" else null,
                subscriptionUrl = profile.subscriptionUrl
            ),
            start, 420, 690, 1.5f
        )
    }
}
