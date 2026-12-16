package app.lernet.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.parse.ImportCoordinator
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.text.ImportWords
import app.lernet.review.recordFrame
import app.lernet.ui.controls.ProfileProperty
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopStatesLibraryTest : DesktopStatesFixture() {
    @Test
    @OptIn(InternalComposeUiApi::class)
    fun droppingProfileThenFolderInDockUpdatesStoredSourceAndCassette() {
        val store = DesktopStore(Files.createTempDirectory("lernet-cassette-drag"))
        store.save(sample().copy(mode = "PROXY", autostart = false))
        val controller = DesktopController(store)
        val scene = ImageComposeScene(
            1240, 800, Density(1f),
            content = theme {
                DesktopScreen(
                    controller,
                    DesktopNavigation(
                        {
                        },
                        onOpenNetwork = {},
                    ),
                    preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                    appearance = DesktopAppearance(reducedMotion = true),
                )
            }
        )
        try {
            var time = 0L
            fun paint() {
                time += 17
                scene.render(time * 1_000_000L).close()
            }
            fun tag(key: String) = nodes(scene).first { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            fun drag(tagName: String) {
                repeat(6) { paint() }
                val start = tag(tagName).boundsInRoot.center
                val end = tag("home_profile_line").boundsInRoot.center
                fun pointer(
                    type: PointerEventType,
                    point: Offset,
                    pressed: Boolean
                ) {
                    scene.sendPointerEvent(
                        type, point, timeMillis = time,
                        buttons = PointerButtons(isPrimaryPressed = pressed)
                    )
                    paint()
                }
                pointer(PointerEventType.Move, start, false)
                pointer(PointerEventType.Press, start, true)
                for (step in 1..28) {
                    pointer(
                        PointerEventType.Move,
                        start + (end - start) * (step / 28f),
                        true
                    )
                }
                pointer(PointerEventType.Release, end, false)
                repeat(28) { paint() }
            }
            fun labelText() = tag("home_profile_details").config[SemanticsProperties.Text].map { it.text }
            drag("library_profile_de")
            assertThat(store.load().selectedProfileId).isEqualTo("de")
            assertThat(labelText()).contains("Германия")
            drag("library_folder_home")
            assertThat(store.load().selectedFolderId).isEqualTo("home")
            assertThat(labelText()).contains("Дом")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    /** The TLS fingerprint field from the resilience branch, on the «Удалённый сервер» page of the config editor. */
    @Test
    fun editorFingerprint() {
        val tlsJson = """{"type":"vless","tag":"proxy","server":"nl.example.net","server_port":443,""" +
            """"uuid":"00000000-0000-4000-8000-000000000000","tls":{"enabled":true,"server_name":"www.example.com",""" +
            """"utls":{"enabled":true,"fingerprint":"chrome"}}}"""
        val profile = StoredProfile("nl", "Нидерланды", "VLESS", listOf(StoredOutbound("o-nl", "proxy", "vless", tlsJson)), "o-nl")
        val state = StoredState(profiles = listOf(profile), selectedProfileId = "nl")
        val dir = Files.createTempDirectory("lernet-editor")
        DesktopStore(dir).save(state)
        val controller = DesktopController(DesktopStore(dir))
        val scene = ImageComposeScene(
            860, 760, Density(1f),
            content = theme {
                DesktopProfileEditor(
                    profile,
                    controller.state.value.saved,
                    controller,
                    DesktopProfileActions(onClose = {}),
                    embedded = true,
                    startPage = ProfileProperty.SERVER,
                )
            }
        )
        try {
            var t = 0L
            repeat(3) {
                scene.render(t).close()
                t += 500_000_000L
            }
            scene.render(t).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-editor-fingerprint.png").writeBytes(bytes)
                recordFrame("win-editor-fingerprint.png", scene)
            }
            assertThat(texts(scene).joinToString("\n")).contains("Отпечаток TLS")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun fullChecksRequireFreshConsentAfterAConnectionAndRepeatedNoticesCanBeReadAgain() {
        val dir = Files.createTempDirectory("lernet-probe-confirm")
        val store = DesktopStore(dir)
        store.save(sample().copy(mode = "PROXY"))
        val controller = DesktopController(store)
        val tunnel = mutableStateOf(TunnelSnapshot(TunnelStatus.STOPPED))
        val scene = ImageComposeScene(
            670, 590, Density(1f, 1.35f),
            content = theme {
                DesktopScreen(
                    controller,
                    DesktopNavigation({}, onOpenNetwork = {}),
                    preview = DesktopScreenPreview(
                        tunnel = tunnel.value, runningProfileId = "nl".takeIf { tunnel.value.status == TunnelStatus.RUNNING }
                    ),
                    appearance = DesktopAppearance(reducedMotion = true),
                )
            }
        )
        fun render() = repeat(8) {
            Snapshot.sendApplyNotifications()
            scene.render().close()
        }
        fun tap(name: String) {
            val control = nodes(scene).firstOrNull {
                it.config.getOrNull(SemanticsActions.OnClick)?.action != null &&
                    (
                        it.config.getOrNull(SemanticsProperties.TestTag) == name ||
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { word -> word.text == name }
                        )
            }
            checkNotNull(control) { "Не найдено: $name" }.config[SemanticsActions.OnClick].action!!.invoke()
            render()
        }
        fun capture(name: String) {
            scene.render().use { image ->
                image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                    File("build/ux-states").apply { mkdirs() }.resolve("windows-$name.png").writeBytes(data.bytes)
                    recordFrame("windows-$name.png", scene)
                }
            }
        }
        try {
            render()
            tap("home_link_check_full")
            assertThat(texts(scene)).contains(LinkCheck.FULL_CONFIRM_TITLE)
            capture("full-probe-consent-135")
            tunnel.value = TunnelSnapshot(TunnelStatus.RUNNING)
            render()
            assertThat(texts(scene)).doesNotContain(LinkCheck.FULL_CONFIRM_TITLE)
            tunnel.value = TunnelSnapshot(TunnelStatus.STOPPED)
            render()
            assertThat(texts(scene)).doesNotContain(LinkCheck.FULL_CONFIRM_TITLE)
            tap("home_link_check_full")
            tap("Отмена")
            assertThat(controller.state.value.probes).isEmpty()
            val message = "Кассета изменилась. Откройте её заново перед удалением."
            repeat(2) { n ->
                controller.showMessage(message)
                render()
                assertThat(texts(scene)).contains(message)
                if (n == 0) capture("notice-135")
                tap("Закрыть")
                assertThat(texts(scene)).doesNotContain(message)
            }
        } finally {
            scene.close()
            controller.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun subscriptionIsInspectableWithoutMountingItAndOpensItsOwnIndependentCopy() {
        val store = DesktopStore(Files.createTempDirectory("lernet-inspect-subscription"))
        val source = "https://provider.example/private-token"
        val initial = sample()
        val controller = subscriptionController(store, initial, source)
        val scene = subscriptionScene(controller)
        try {
            val ui = SubscriptionScene(scene)
            ui.render()
            ui.click("library_manage_de")
            assertThat(ui.node("library_profile_edit")).isNull()
            assertThat(texts(scene)).doesNotContain("Удалить конфиг")
            ui.click("library_subscription_profile")
            assertThat(ui.node("profile_name")).isNull()
            ui.click("cfg-subscription-copy")
            ui.click("message_action")
            val field = ui.waitFor("profile_name")
            assertThat(field.config[SemanticsProperties.EditableText].text).contains("Германия")
            assertThat(texts(scene).joinToString()).doesNotContain("private-token")
            val after = store.load()
            assertThat(after.selectedProfileId).isEqualTo("nl")
            assertThat(after.profiles.size).isEqualTo(initial.profiles.size + 1)
            assertThat(after.profiles.last().subscriptionUrl).isNull()
            assertThat(after.profiles.last().groupId).isNull()
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            ui.click("profile_cancel")
            ui.click("library_manage_de")
            ui.click("library_profile_copy")
            ui.waitFor("library_open_copy")
            val recent = store.load()
            assertThat(recent.profiles.size).isEqualTo(after.profiles.size + 1)
            assertThat(recent.selectedProfileId).isEqualTo("nl")
            ui.click("library_open_copy")
            val newest = ui.waitFor("profile_name")
            check(newest.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Своя копия")))
            ui.render()
            ui.waitFor("profile_save")
            val deadline = System.nanoTime() + 10_000_000_000L
            while (ui.node("profile_save")?.config?.contains(SemanticsProperties.Disabled) == true &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(8)
                ui.render()
            }
            ui.click("profile_save")
            val saved = store.load()
            assertThat(saved.profiles.last().id).isEqualTo(recent.profiles.last().id)
            assertThat(saved.profiles.last().name).isEqualTo("Своя копия")
            assertThat(saved.profiles.dropLast(1)).isEqualTo(after.profiles)
            assertThat(saved.selectedProfileId).isEqualTo("nl")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun importDialog() {
        val scene = ImageComposeScene(
            720, 640, Density(1f),
            content = theme {
                ImportDialog(
                    StoredState(),
                    {},
                    actions = DesktopImportActions(
                        download = { error("Offline review") },
                        save = { _, _, _ -> error("Read only") },
                        restore = { _, _ -> error("Read only") },
                    ),
                )
            }
        )
        try {
            var clock = 0L
            repeat(2) {
                scene.render(clock).close()
                clock += 500_000_000L
            }
            scene.render(clock).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-import.png").writeBytes(bytes)
                recordFrame("win-import.png", scene)
            }
            val shown = texts(scene)
            assertThat(shown).contains(ImportWords.NAME)
            assertThat(shown).contains(ImportWords.FROM_QR)
            assertThat(shown).contains(ImportWords.CHIP_VLESS)
        } finally {
            scene.close()
        }
    }

    private fun subscriptionController(store: DesktopStore, initial: StoredState, source: String): DesktopController {
        store.save(
            initial.copy(
                mode = "PROXY", autostart = false, crashGuard = false,
                groups = initial.groups.map { if (it.id == "work") it.copy(subscriptionUrl = source) else it },
                profiles = initial.profiles.map { if (it.groupId == "work") it.copy(subscriptionUrl = source) else it }
            )
        )
        return DesktopController(
            store,
            runtime = WindowsRuntime(
                readDiagnostics = { CoreDiagnostics() },
                coreExecutable = { error("Offline review") },
            ),
            checks = WindowsLinkChecks(networkSignature = { "fixture" }, physicalConnected = { true }),
            importer = ImportCoordinator { _, _ -> error("No external HTTP") },
        )
    }

    private fun subscriptionScene(controller: DesktopController): ImageComposeScene = ImageComposeScene(
        1240, 800, Density(1f),
        content = theme {
            DesktopScreen(
                controller,
                DesktopNavigation({}, onOpenNetwork = {}),
                preview = DesktopScreenPreview(),
                appearance = DesktopAppearance(reducedMotion = true),
            )
        }
    )

    private inner class SubscriptionScene(val scene: ImageComposeScene) {
        fun render() = repeat(6) {
            Snapshot.sendApplyNotifications()
            scene.render().close()
        }
        fun node(tag: String) = nodes(scene).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun waitFor(tag: String): SemanticsNode {
            val deadline = System.nanoTime() + 10_000_000_000L
            while (node(tag) == null && System.nanoTime() < deadline) {
                Thread.sleep(8)
                render()
            }
            return requireNotNull(node(tag)) { tag }
        }
        fun click(tag: String) {
            check(waitFor(tag).config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }
    }
}
