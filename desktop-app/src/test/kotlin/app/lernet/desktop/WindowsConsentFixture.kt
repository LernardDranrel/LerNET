package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.desktop.protection.SimpleTunnelGuardTest
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.instrumentDesk
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Only synthetic loopback configurations, a simulated process and an in-memory UAC result. */
@OptIn(ExperimentalComposeUiApi::class)
internal abstract class WindowsConsentFixture {
    protected class Fixture(mixedFolder: Boolean = false) {
        val dir = Files.createTempDirectory("lernet-mode-confirm")
        val store = DesktopStore(dir)
        val launches = CopyOnWriteArrayList<WindowsSimpleRestorationTest.FakeProcess>()
        val readings = AtomicInteger()
        val manual = AtomicReference<(() -> TunnelHealthResult)?>(null)
        val network = AtomicReference("fixture")
        val budget = HandshakeBudget()
        val elapsedOffset = AtomicLong()
        fun elapsed() = System.nanoTime() / 1_000_000L + elapsedOffset.get()
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        private fun member(id: String, name: String, port: Int) = StoredProfile(
            id, name, "JSON_PASTE",
            listOf(
                StoredOutbound(
                    id, "proxy", "socks",
                    """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":$port,"version":"5"}"""
                )
            ),
            id, groupId = "base"
        )
        init {
            val first = member("a", "Основной", 39011)
            val second = member("b", "Резерв", 39012)
            store.save(
                StoredState(
                    profiles = listOf(
                        if (mixedFolder) first.copy(modeOverride = "PROXY") else first, second,
                        StoredProfile("bad", "Пустая кассета", "JSON_PASTE", emptyList(), "")
                    ),
                    groups = listOf(StoredGroup("base", "База", connection = policy)),
                    mode = if (mixedFolder) "FULL_VPN" else "PROXY",
                    selectedProfileId = if (mixedFolder) "b" else "a", selectedFolderId = "base".takeIf { mixedFolder },
                    crashGuard = false
                )
            )
        }
        val sessions = CopyOnWriteArrayList<SimpleTunnelGuardTest.FakeSession>()
        val guardedAtLaunch = CopyOnWriteArrayList<Boolean>()
        val beforeRead = AtomicReference<(() -> Unit)?>(null)
        val guard = SimpleTunnelGuard(
            openSession = { SimpleTunnelGuardTest.FakeSession().also(sessions::add) },
            adapterLuid = { 37L }, dhcpServicePath = { null }, sleep = {}
        )
        val process = WindowsBoxProcess(dir, { _, _ ->
            guardedAtLaunch.add(guard.isEngaged())
            WindowsSimpleRestorationTest.FakeProcess().also(launches::add)
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        val controller = DesktopController(
            store,
            simpleGuard = guard,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = {
                    beforeRead.getAndSet(null)?.invoke()
                    readings.incrementAndGet()
                    CoreDiagnostics()
                },
                coreExecutable = { it.resolve("controlled.exe") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ -> manual.getAndSet(null)?.invoke() ?: TunnelHealthResult(latencyMs = 12) },
                networkSignature = network::get,
                physicalConnected = { network.get().isNotEmpty() },
                handshakeBudget = budget,
                elapsedMs = ::elapsed,
            ),
        )
        val saved get() = controller.state.value.saved
        val tunnel get() = controller.tunnel.state.value
        suspend fun ready(count: Int) = withTimeout(85_000) {
            while (controller.liveSession.runningProfileId() == null ||
                controller.state.value.busy ||
                tunnel.status != TunnelStatus.RUNNING ||
                launches.size < count
            ) {
                delay(15)
            }
            assertEquals(count, launches.size)
        }
        fun choice(id: String, folder: Boolean = false) = requireNotNull(controller.choices.selection(saved, id, folder, tunnel))
    }

    protected fun useSession(elevated: Boolean = true, test: suspend Fixture.() -> Unit) = runBlocking {
        val previous = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = elevated
        try {
            val f = Fixture()
            f.controller.use {
                it.connect()
                f.ready(1)
                f.test()
            }
        } finally {
            WindowsElevation.overrideForTests = previous
        }
    }

    protected fun workspace(width: Int, height: Int, content: @Composable () -> Unit) =
        ImageComposeScene(width, height, Density(1f, 1.5f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        Box(Modifier.fillMaxSize().instrumentDesk().padding(10.dp)) { content() }
                    }
                }
            }
        }

    protected fun findTag(scene: ImageComposeScene, tag: String): SemanticsNode? {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        draw(scene)
        return scene.semanticsOwners.reversed().firstNotNullOfOrNull { find(it.rootSemanticsNode) }
    }

    protected fun tagged(scene: ImageComposeScene, tag: String): SemanticsNode =
        checkNotNull(findTag(scene, tag)) { "Не найдено «$tag»" }

    protected fun toggle(scene: ImageComposeScene, tag: String) {
        assertTrue(tagged(scene, tag).config[SemanticsActions.OnClick].action!!.invoke())
        draw(scene)
    }

    protected fun scene(width: Int, height: Int, content: @Composable ColumnScope.() -> Unit) =
        scene(width, height, 150, content)

    protected fun scene(width: Int, height: Int, scale: Int, content: @Composable ColumnScope.() -> Unit) =
        ImageComposeScene(width, height, Density(1f), content = {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(scale, true) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        Column(
                            Modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp), content = content
                        )
                    }
                }
            }
        })

    protected fun draw(scene: ImageComposeScene) = repeat(6) {
        Snapshot.sendApplyNotifications()
        scene.render().close()
    }

    protected fun press(scene: ImageComposeScene, text: String) {
        buttonAction(scene, text)()
        draw(scene)
    }

    protected fun buttonAction(scene: ImageComposeScene, text: String): () -> Boolean {
        fun find(node: SemanticsNode): SemanticsNode? {
            val values = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            if (text in values && node.config.getOrNull(SemanticsActions.OnClick) != null) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        draw(scene)
        val key = scene.semanticsOwners.reversed().firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        return checkNotNull(key) { "Не найдено «$text»" }.config[SemanticsActions.OnClick].action!!
    }

    protected fun shot(scene: ImageComposeScene, name: String) {
        draw(scene)
        scene.render().use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }
}
