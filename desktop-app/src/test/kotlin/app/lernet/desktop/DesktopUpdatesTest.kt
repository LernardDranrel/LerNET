package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.config.net.AppTraffic
import app.lernet.config.update.ClientRelease
import app.lernet.config.update.ReleaseAsset
import app.lernet.config.update.ReleaseUpdates
import app.lernet.config.update.UpdateMonitor
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.DesktopExpertChrome
import app.lernet.desktop.expert.ExpertPageRequests
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.ModeChangeDialog
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class DesktopUpdatesTest {
    private val bytes = ByteArray(130_000) { (it % 255).toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val version = "1.5.0"
    private val name = "LerNET-$version-install.exe"
    private val asset = ReleaseAsset(name, "${ReleaseUpdates.RELEASES}/download/v$version/$name", bytes.size.toLong(), digest)
    private val release = ClientRelease(version, "${ReleaseUpdates.RELEASES}/tag/v$version", "", listOf(asset))
    private val redirect = "https://release-assets.githubusercontent.com/payload?id=test"

    /** The interceptor terminates both requests in memory, before DNS or a socket. */
    private fun receive(location: String, duringRead: (Int) -> Unit = {}, calls: MutableList<String> = mutableListOf()): VerifiedInstaller {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls.add(request.url.host)
            val reply = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Fixture")
            if (request.url.host == "github.com") {
                reply.code(302).header("Location", location).body(ByteArray(0).toResponseBody()).build()
            } else {
                reply.code(200).body(bytes.toResponseBody()).build()
            }
        }.build()
        return VerifiedInstaller.receive(release, client, AppTraffic.bind(), progress = duringRead)
    }

    private inner class OfflineUpdates(override val installed: Boolean = true) : DesktopUpdateHost {
        override val separate = false
        var opened = ""
        var canOpen = false
        var downloading = false
        var attempts = 0
        var accepted = 0
        val files = mutableListOf<Path>()

        @Volatile var launchRequests = 0
        override fun openPage(url: String) {
            check(canOpen)
            opened = url
        }
        override suspend fun download(release: ClientRelease, progress: (Int) -> Unit): VerifiedInstaller {
            assertEquals(this@DesktopUpdatesTest.release, release)
            attempts++
            if (downloading) {
                progress(17)
                awaitCancellation()
            }
            return receive(redirect, progress).also { files.add(it.file) }
        }
        override fun recordDownload(success: Boolean, size: Long) {
            if (success && size == bytes.size.toLong()) accepted++
        }
        override fun runInstaller(verified: VerifiedInstaller) {
            launchRequests++
            verified.handOff { error("Simulated refusal. Nothing is executed.") }
        }
    }

    private fun monitor() = UpdateMonitor("1.0.0", { true }, {}, { 0 }, {}, { release }, { 90_000_000L }).also {
        runBlocking { it.check() }
        assertTrue(it.state.value.announce)
    }

    private class Window(content: @Composable () -> Unit) : AutoCloseable {
        private var elapsed = 0L
        private val scene = ImageComposeScene(492, 327, Density(1f, 1.4f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) { content() }
            }
        }
        fun draw(name: String? = null) {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                scene.render(++elapsed * 80_000_000).close()
            }
            if (name != null) {
                scene.render(++elapsed * 80_000_000).use { image ->
                    val out = File("build/reports/ui/studio").apply { mkdirs() }.resolve("windows-$name.png")
                    out.writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes })
                    recordFrame(out.name, scene)
                }
            }
        }
        fun node(tag: String): SemanticsNode? {
            fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)
            return scene.semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
                .singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        }
        fun require(tag: String): SemanticsNode {
            val timeout = System.nanoTime() + 3_000_000_000L
            do {
                draw()
                node(tag)?.let { return it }
                Thread.sleep(10)
            } while (System.nanoTime() < timeout)
            error("Missing $tag")
        }
        fun press(tag: String) {
            assertTrue(require(tag).config[SemanticsActions.OnClick].action!!.invoke())
            draw()
        }
        override fun close() = scene.close()
    }

    @Test
    fun aReleaseWaitsForTheRouteWorkspaceToReturnToThePanel() {
        val store = DesktopStore(Files.createTempDirectory("lernet-route-prompts"))
        store.save(StoredState(autostart = false, crashGuard = false))
        val guard = SimpleTunnelGuard({ error("No firewall") }, { null }, { null })
        DesktopController(
            store,
            guard,
            runtime = WindowsRuntime(coreExecutable = { error("No core") }),
            checks = WindowsLinkChecks(physicalConnected = { false }),
        ).use { controller ->
            val home = mutableStateOf(0)
            val updates = monitor()
            val host = OfflineUpdates()
            Window {
                InstrumentAppearance(100, true) {
                    DesktopUpdatePrompt(updates, host)
                    DesktopScreen(
                        controller,
                        DesktopNavigation({}, onOpenNetwork = {}, homeRequest = home.value),
                        preview = DesktopScreenPreview(page = "ROUTES"),
                        appearance = DesktopAppearance(reducedMotion = true, topChrome = {}),
                    )
                }
            }.use { ui ->
                ui.draw()
                assertNull(ui.node("update_prompt_body"))
                home.value++
                ui.require("update_prompt_body")
                ui.press("update_later")
                assertEquals(0, host.attempts)
            }
        }
    }

    @Test
    fun aReleaseWaitsUntilTheExpertHasLeftTheExitList() {
        val state = ExpertUiState(NetworkPolicy(), reducedMotion = true)
        val exits = mutableStateOf(true)
        val overview = mutableStateOf(false)
        val updates = monitor()
        val host = OfflineUpdates()
        val ready = mutableStateOf(false)
        Window {
            InstrumentAppearance(100, true) {
                DesktopUpdatePrompt(updates, host, available = ready.value)
                DesktopExpert(
                    state,
                    {},
                    chrome = DesktopExpertChrome(topChrome = {}),
                    requests = ExpertPageRequests(
                        overviewRequested = overview.value,
                        onOverviewShown = { overview.value = false },
                        exitsRequested = exits.value,
                        onExitsShown = { exits.value = false },
                    ),
                )
            }
        }.use { ui ->
            ui.draw()
            assertFalse(exits.value)
            ready.value = true
            ui.draw()
            assertNull(ui.node("update_prompt_body"))
            overview.value = true
            ui.require("update_prompt_body")
            assertFalse(overview.value)
            ui.press("update_later")
        }
    }

    @Test
    fun aReleaseDoesNotTakeFocusWhileTypingInAnOpenShelfOrUsingItsMenu() {
        val updates = monitor()
        val host = OfflineUpdates()
        val editing = mutableStateOf(true)
        val menu = mutableStateOf(false)
        val ready = mutableStateOf(false)
        val field = FocusRequester()
        Window {
            InstrumentAppearance(100, true) {
                DesktopUpdatePrompt(updates, host, available = ready.value)
                if (editing.value) {
                    InstrumentField("Дома", {}, Modifier.testTag("editing").focusRequester(field))
                }
                InstrumentMenu(menu.value, { menu.value = false }) {
                    Text("Мои кассеты")
                }
            }
        }.use { ui ->
            ui.require("editing")
            field.requestFocus()
            ui.draw()
            ready.value = true
            ui.draw()
            assertNull(ui.node("update_prompt_body"))
            menu.value = true
            editing.value = false
            ui.draw()
            assertNull(ui.node("update_prompt_body"))
            menu.value = false
            ui.require("update_prompt_body")
            ui.press("update_later")
        }
    }

    @Test fun anAutomaticReleaseCannotCoverAnOpenConnectionDecision() {
        val switching = mutableStateOf(true)
        val updates = monitor()
        val host = OfflineUpdates()
        Window {
            InstrumentAppearance(100, true) {
                DesktopUpdatePrompt(updates, host)
                if (switching.value) ModeChangeDialog(true, { switching.value = false }, { error("No user confirmation") })
            }
        }.use { ui ->
            ui.require("mode_change_dialog")
            ui.draw()
            assertNull(ui.node("update_prompt_body"))
            switching.value = false
            ui.require("update_prompt_body")
            assertNull(ui.node("mode_change_dialog"))
            ui.press("update_later")
            switching.value = true
            ui.require("mode_change_dialog")
            switching.value = false
            ui.draw()
            assertNull(ui.node("update_prompt_body"))
            assertEquals(0, host.attempts)
        }
    }

    @Test fun anArchiveThatFinishedReadingInTheTrayReturnsBeforeTheReleaseAndKeepsTheLibraryOnCancel() {
        val dir = Files.createTempDirectory("lernet-window-prompts")
        val store = DesktopStore(dir)
        val library = StoredState(groups = listOf(StoredGroup("one", "Примеры")), mode = "PROXY", autostart = false, crashGuard = false)
        store.save(library)
        val archive = Files.writeString(dir.resolve("other.lernet.json"), DesktopTransfer.export(library))
        val guard = SimpleTunnelGuard({ error("No firewall") }, { null }, { null })
        DesktopController(
            store,
            guard,
            runtime = WindowsRuntime(coreExecutable = { error("No engine") }),
            checks = WindowsLinkChecks(physicalConnected = { false }),
        ).use { controller ->
            val visible = mutableStateOf(false)
            val foreground = mutableStateOf(true)
            val updates = monitor()
            val host = OfflineUpdates()
            controller.archives.open(archive, expert = true)
            runBlocking { withTimeout(8_000L) { controller.state.first { it.archive != null } } }
            Window {
                InstrumentAppearance(100, true) {
                    DesktopWindowPrompts(
                        controller, controller.state.collectAsState().value, visible.value, foreground.value, null, updates, host,
                    )
                }
            }.use { ui ->
                ui.draw()
                assertNull(ui.node("update_prompt_body"))
                assertNull(ui.node("archive-accept"))
                visible.value = true
                reviewArchiveBeforeUpdate(ui)
                ui.press("archive-back")
                foreground.value = false
                ui.press("archive-back")
                assertNull(ui.node("archive-accept"))
                assertNull(ui.node("update_prompt_body"))
                foreground.value = true
                ui.require("update_prompt_body")
                ui.press("update_download")
                ui.require("update_launch")
                foreground.value = false
                ui.draw()
                assertNotNull(ui.node("update_launch"))
                ui.press("update_later")
                assertTrue(host.files.none { Files.exists(it) })
            }
            assertEquals(0, host.launchRequests)
            assertNull(controller.state.value.archive)
            assertEquals(library.groups, controller.state.value.saved.groups)
        }
    }

    private fun reviewArchiveBeforeUpdate(ui: Window) {
        ui.require("archive-accept")
        val viewport = ui.require("archive_scroll")
        assertNotNull(viewport.config.getOrNull(SemanticsActions.ScrollBy))
        assertNull(ui.node("update_prompt_body"))
        ui.draw("archive-before-release")
        assertTrue(viewport.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 1_000f))
        ui.draw()
        val key = ui.require("archive-replace")
        val bounds = key.boundsInRoot
        val body = ui.require("archive_scroll").boundsInRoot
        assertTrue(
            "The whole key must be visible after scrolling",
            bounds.height == key.size.height.toFloat() &&
                bounds.width == key.size.width.toFloat() &&
                !bounds.isEmpty &&
                body.contains(bounds.center)
        )
        ui.draw("archive-before-replacement")
        ui.press("archive-replace")
        ui.require("archive-replace-confirm")
        assertNull(ui.node("update_prompt_body"))
    }

    @Test fun smallPortablePromptOffersOnlyTheReleaseAndCanRetryWithoutOpeningABrowser() {
        val host = OfflineUpdates(installed = false)
        val check = monitor()
        Window { DesktopUpdatePrompt(check, host) }.use { ui ->
            val controls = ui.require("update_prompt_body")
            assertNotNull(controls.config.getOrNull(SemanticsActions.ScrollBy))
            ui.draw("update-portable")
            assertNull(ui.node("update_download"))
            ui.press("update_release")
            ui.require("update_feedback")
            assertEquals("", host.opened)
            host.canOpen = true
            ui.press("update_release")
            assertEquals(release.pageUrl, host.opened)
            assertNull(ui.node("update_feedback"))
            ui.press("update_later")
            assertNull(ui.node("update_release"))
        }
        assertEquals(0, host.launchRequests)
    }

    @Test fun onlyASeparateConfirmationCanHandOffTheVerifiedFileAndDismissalReclaimsIt() {
        val host = OfflineUpdates()
        val check = monitor()
        Window { DesktopUpdatePrompt(check, host) }.use { ui ->
            host.downloading = true
            ui.press("update_download")
            ui.require("update_cancel")
            ui.draw("update-cancel")
            ui.press("update_cancel")
            ui.require("update_feedback")
            assertTrue(host.files.isEmpty())
            host.downloading = false
            val start = ui.require("update_download").config[SemanticsActions.OnClick].action!!
            start()
            start()
            ui.require("update_launch")
            assertEquals(2, host.attempts)
            assertEquals(0, host.launchRequests)
            assertTrue(Files.exists(host.files.single()))
            ui.draw("update-verified")
            ui.press("update_discard")
            assertFalse(Files.exists(host.files.single()))
            ui.press("update_download")
            ui.press("update_launch")
            ui.require("update_feedback")
            assertEquals(1, host.launchRequests)
            assertFalse(Files.exists(host.files.last()))
            ui.press("update_download")
            ui.require("update_launch")
            ui.press("update_later")
            assertEquals(3, host.accepted)
            assertTrue(host.files.none { Files.exists(it) })
            assertEquals(1, host.launchRequests)
        }
    }

    @Test fun cancellingAtTheLastByteCannotKeepAFileOrUpdateTheReplacementDownload() = runBlocking {
        val offline = OfflineUpdates()
        lateinit var session: InstallerSession
        val host = object : DesktopUpdateHost by offline {
            override suspend fun download(release: ClientRelease, progress: (Int) -> Unit): VerifiedInstaller {
                val file = offline.download(release, progress)
                if (offline.attempts == 1) {
                    // Simulate cancellation after the final blocking read, before the file changes hands.
                    session.cancel(checkNotNull(session.request))
                    session.download()
                    progress(87)
                    assertEquals(0, session.percent)
                }
                return file
            }
        }
        session = InstallerSession(this, host, release)
        session.use {
            session.download()
            checkNotNull(session.request).join()
            session.request?.join()
            assertEquals(2, offline.files.size)
            assertFalse(Files.exists(offline.files.first()))
            assertEquals(offline.files.last(), session.ready?.file)
            assertEquals(1, offline.accepted)
        }
        assertFalse(Files.exists(offline.files.last()))
        session.download()
        assertNull(session.request)
        assertEquals(0, offline.launchRequests)
    }

    @Test fun sameVersionWithADifferentDigestDiscardsTheOldConfirmation() {
        val host = OfflineUpdates()
        val published = mutableStateOf(release)
        Window { DesktopUpdateActions(published.value, host = host) }.use { ui ->
            ui.press("update_download")
            ui.require("update_launch")
            published.value = release.copy(assets = listOf(asset.copy(sha256 = "0".repeat(64))))
            ui.require("update_download")
            assertNull(ui.node("update_launch"))
            assertFalse(Files.exists(host.files.single()))
            assertEquals(0, host.launchRequests)
        }
    }

    @Test fun rejectsOffsiteCredentialsCleartextAndPortBeforeTheSecondRequest() {
        listOf(
            "https://example.test/a", "http://objects.githubusercontent.com/a",
            "https://release-assets.githubusercontent.com.example.test/a",
            "https://objects.githubusercontent.com:8443/a", "https://user@objects.githubusercontent.com/a",
            "https://objects.githubusercontent.com/a#other"
        ).forEach { location ->
            val calls = mutableListOf<String>()
            assertThrows(IllegalStateException::class.java) { receive(location, calls = calls) }
            assertEquals(listOf("github.com"), calls)
        }
    }

    @Test fun noActionBeforeExplicitHandOffAndChangedFileIsRejectedAndRemoved() {
        val calls = mutableListOf<String>()
        val pending = receive(redirect, calls = calls)
        assertEquals(listOf("github.com", "release-assets.githubusercontent.com"), calls)
        assertArrayEquals(bytes, Files.readAllBytes(pending.file))
        assertEquals(name, pending.file.fileName.toString())
        Files.write(pending.file, bytes.copyOf().apply { this[lastIndex] = 77 })
        var launches = 0
        assertThrows(IllegalStateException::class.java) { pending.handOff { launches++ } }
        assertEquals(0, launches)
        assertFalse(Files.exists(pending.file))
        val cancelled = receive(redirect)
        cancelled.close()
        assertFalse(Files.exists(cancelled.file))
        assertThrows(IllegalStateException::class.java) { cancelled.handOff { launches++ } }
        val good = receive(redirect)
        try {
            good.handOff { checked ->
                assertEquals(good.file, checked)
                launches++
            }
            assertThrows(IllegalStateException::class.java) { good.handOff { launches++ } }
            assertEquals(1, launches)
        } finally {
            Files.deleteIfExists(good.file)
            Files.deleteIfExists(good.file.parent)
        }
    }

    @Test fun routeChangeDuringDownloadInvalidatesEvenAnIdenticalRestoredPath() {
        val before = AppTraffic.route
        try {
            AppTraffic.set(AppTraffic.Route.Direct)
            val progress = mutableListOf<Int>()
            assertThrows(AppTraffic.PathChangedException::class.java) {
                receive(redirect, duringRead = { part ->
                    progress.add(part)
                    AppTraffic.set(AppTraffic.Route.Closed)
                    AppTraffic.set(AppTraffic.Route.Direct)
                })
            }
            assertFalse(100 in progress)
        } finally {
            AppTraffic.set(before)
        }
    }

    @Test fun verifiesEntireDownloadBeforeItCanBeLaunched() {
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        DesktopUpdates.copyVerified(bytes.inputStream(), output, bytes.size.toLong(), digest) { progress += it }
        assertArrayEquals(bytes, output.toByteArray())
        assertEquals(100, progress.last())
    }

    @Test fun rejectsCorruptionTruncationAndOversizedDownload() {
        assertThrows(IllegalStateException::class.java) {
            DesktopUpdates.copyVerified(
                bytes.copyOf().apply { this[0] = 42 }.inputStream(),
                ByteArrayOutputStream(),
                bytes.size.toLong(),
                digest
            )
        }
        assertThrows(IllegalStateException::class.java) {
            DesktopUpdates.copyVerified(bytes.inputStream(), ByteArrayOutputStream(), bytes.size.toLong() + 1, digest)
        }
        assertThrows(IllegalStateException::class.java) {
            DesktopUpdates.copyVerified(bytes.inputStream(), ByteArrayOutputStream(), bytes.size.toLong() - 1, digest)
        }
    }
}
