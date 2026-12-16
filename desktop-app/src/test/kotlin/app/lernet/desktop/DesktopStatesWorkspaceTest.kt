package app.lernet.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.engine.text.SettingsWords
import app.lernet.review.recordFrame
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.SettingPanel
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopStatesWorkspaceTest : DesktopStatesFixture() {
    @Test
    fun editorAndSettingsOpenInsideTheWorkspaceAndNarrowPanelsKeepTheirOwnEdges() {
        val dir = Files.createTempDirectory("lernet-workspace-frame")
        val store = DesktopStore(dir)
        val state = sample()
        val dns = """{"servers":[{"type":"tls","tag":"main","server":"192.0.2.53","server_port":853},""" +
            """{"type":"udp","tag":"backup","server":"192.0.2.54"}],"final":"main"}"""
        store.save(
            state.copy(
                mode = "PROXY",
                profiles = state.profiles.map { if (it.id == "nl") it.copy(dnsJson = dns, dnsPolicy = "PROFILE") else it }
            )
        )
        val controller = DesktopController(store)
        try {
            for (width in listOf(1280, 690)) {
                Workspace(controller, store, state, width).verify()
            }
        } finally {
            controller.close()
            dir.toFile().deleteRecursively()
        }
    }

    private inner class Workspace(
        val controller: DesktopController,
        val store: DesktopStore,
        val state: StoredState,
        val width: Int,
    ) {
        val scene = ImageComposeScene(
            width, 800, Density(1f),
            content = theme {
                CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                    DesktopScreen(
                        controller,
                        DesktopNavigation({}, onOpenNetwork = {}),
                        preview = DesktopScreenPreview(),
                        appearance = DesktopAppearance(
                            showSidebarBrand = false,
                            topChrome = { DesktopModeTabs(false, {}, reducedMotion = true, showBrand = true) },
                        ),
                    )
                }
            }
        )
        fun frame() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render().close()
            }
        }
        fun click(id: String) {
            val node = nodes(scene).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
                ?: nodes(scene).firstOrNull { n ->
                    n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == id } &&
                        n.config.getOrNull(SemanticsActions.OnClick) != null
                }
            checkNotNull(node) { "Не найдено: $id" }.config[SemanticsActions.OnClick].action!!
                .invoke()
            frame()
        }
        fun type(field: String, value: String) {
            val node = nodes(scene).first {
                (
                    it.config.getOrNull(SemanticsProperties.TestTag) == field ||
                        field in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    ) &&
                    it.config.getOrNull(SemanticsActions.SetText) != null
            }
            check(node.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
            frame()
        }
        fun capture(name: String) {
            scene.render().use { image ->
                image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                    File("build/ux-states").apply { mkdirs() }.resolve("workspace-$width-$name.png").writeBytes(data.bytes)
                    recordFrame("workspace-$width-$name.png", scene)
                }
            }
        }

        fun verify() {
            try {
                verifyEditor()
                verifySettings()
                assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            } finally {
                scene.close()
            }
        }

        private fun verifyEditor() {
            frame()
            if (width < 780) {
                click("library_open")
                assertThat(texts(scene)).contains("Работа")
                capture("library")
            }
            click("library_manage_nl")
            capture("service")
            click("Изменить конфиг")
            assertThat(texts(scene)).contains("Свойства профиля")
            capture("editor")
            for (page in ProfileProperty.entries.drop(1)) {
                click("profile_open_" + page.screenId)
                assertThat(texts(scene)).contains(page.title)
                capture(page.screenId)
                click("‹")
            }
            assertThat(texts(scene)).contains("Закрыть")
            type("profile_name", "Не сохранено")
            click("top_settings")
            assertThat(texts(scene)).contains("Выйти из редактора?")
            capture("editor-keep")
            click("Продолжить правку")
            assertThat(
                nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "profile_name" }
                    .config[SemanticsProperties.EditableText].text
            ).isEqualTo("Не сохранено")
            click("top_settings")
            click("Выйти")
            assertThat(controller.state.value.saved.profiles.first().name).isEqualTo("Нидерланды")
            capture("settings")
        }

        private fun verifySettings() {
            for (page in SettingPanel.entries) {
                click("settings_open_" + page.screenId)
                capture("settings-" + page.screenId)
                if (page == SettingPanel.LOGGING) {
                    type(SettingsWords.JOURNAL_LIMIT, "7")
                    click(SettingsWords.APPLY)
                    assertThat(texts(scene)).contains(SettingsWords.JOURNAL_CONFIRM_TITLE)
                    capture("settings-journal-confirm")
                    click("Отмена")
                    assertThat(controller.state.value.saved.journalMaxMb).isEqualTo(state.journalMaxMb)
                    if (width == 690) verifyWriteFailure()
                }
                if (page == SettingPanel.APPEARANCE) {
                    click("Механика органов управления")
                    click("home_profile_change")
                    assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "dns_ipv4_3" }).isTrue()
                    capture("settings-practice")
                    click("Готово")
                }
                click("settings_back")
            }
        }

        private fun verifyWriteFailure() {
            val blocked = Files.createDirectory(store.workDirectory().resolve("session.log"))
            try {
                controller.tunnel.logDiagnostic("проверка записи")
                frame()
                assertThat(texts(scene).any { it.startsWith("Часть журнала не удалось записать") }).isTrue()
                capture("settings-journal-incomplete")
            } finally {
                Files.delete(blocked)
            }
        }
    }
}
