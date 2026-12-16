package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.engine.RunMode
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.VpnAction
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopModeInteractionTest : BasicRenderFixture() {
    @Test fun trayActionKeepsTheOwnerUntilShutdownCompletes() {
        for (normal in VpnAction.entries) {
            assertThat(trayAction(null, normal)).isEqualTo(normal)
            for (phase in ExpertPhase.entries) {
                val expected = when (phase) {
                    ExpertPhase.STOPPING -> VpnAction.WAIT
                    ExpertPhase.STOPPED -> normal
                    else -> VpnAction.DISCONNECT
                }
                assertThat(trayAction(phase, normal)).isEqualTo(expected)
            }
        }
    }

    @Test fun quickPanelPicksFromTheActualShelfAndChangesToolsWithTheOwner() {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-quick-shelf"))
        val group = StoredGroup("media", "Медиа")
        fun profile(id: String, name: String, port: Int): StoredProfile {
            val outbound = StoredOutbound(
                "exit-$id", "proxy", "socks",
                """{"type":"socks","server":"127.0.0.1","server_port":$port}"""
            )
            return StoredProfile(id, name, "JSON_PASTE", listOf(outbound), outbound.id, groupId = group.id)
        }
        store.save(
            StoredState(
                groups = listOf(group, StoredGroup("nil", "Пустая")), mode = "PROXY", autostart = false,
                profiles = listOf(profile("de", "Франкфурт", 10001), profile("nl", "Амстердам", 10002)),
                selectedProfileId = "de", selectedFolderId = group.id, reduceMotion = true, interfaceScale = 125
            )
        )
        val controller = DesktopController(store)
        var expert by mutableStateOf(false)
        var exits = 0
        var closed = 0
        val scene = ImageComposeScene(364, 465, Density(1f)) {
            val ui by controller.state.collectAsState()
            val scope = rememberCoroutineScope()
            val switch = remember(expert) { QuickSwitch(scope) }
            DesktopQuickPanel(
                ui,
                controller,
                DesktopQuickReading(
                    if (expert) "Своя схема работает" else "LerNET · Отключено",
                    expert = expert,
                    link = if (expert) EdgeLink.HEALTHY else EdgeLink.INACTIVE,
                ),
                switch,
                { closed++ },
                { exits++ },
            )
        }
        try {
            fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            fun command(key: String) = check(tag(key).config[SemanticsActions.OnClick].action!!.invoke())
            assertThat(tag("quick_folder_media").config[SemanticsProperties.Selected]).isTrue()
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Пустая")
            screenshot(scene, "windows-quick-switch")
            command("quick_search_open")
            val setText = tag("quick_search").config[SemanticsActions.SetText].action!!
            assertThat(setText(AnnotatedString("амст мед"))).isTrue()
            command("quick_profile_nl")
            awaitNode(scene, "Saved source") { "Выбрано для подключения · Амстердам" in texts(it) }
            assertThat(store.load().selectedProfileId).isEqualTo("nl")
            assertThat(store.load().selectedFolderId).isNull()
            screenshot(scene, "windows-quick-selected")
            expert = true
            tag("quick_expert_exits")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Амстердам")
            screenshot(scene, "windows-quick-expert")
            command("quick_expert_exits")
            command("quick_close")
            assertThat(exits).isEqualTo(1)
            assertThat(closed).isEqualTo(1)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun pendingModeConfirmationDismissesWhenTheOriginalSessionDisappears() {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-mode-note"))
        val ctrl = DesktopController(store)
        val mode = RunMode.FULL_VPN
        val saved = StoredState(selectedProfileId = "one", mode = "PROXY", autostart = false)
        val old = WindowsSimpleConnection(
            WindowsLaunchSnapshot(Path.of("unstarted.exe"), "offline"),
            "one", mode, saved.copy(mode = mode.name), 11L, 7L
        )
        var request by mutableStateOf<WindowsModeApply?>(
            WindowsModeApply(old, saved, RunMode.PROXY)
        )
        val scene = ImageComposeScene(492, 327, Density(1f, 1.4f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    PendingModeChange(ctrl, mode, request)
                }
            }
        }
        try {
            click(scene, "Применить сейчас")
            awaitNode(scene, "Mode") { "Включить прокси?" in texts(it) }
            screenshot(scene, "windows-apply-mode")
            request = null
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(nextFrame()).close()
            }
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Включить прокси?")
        } finally {
            scene.close()
            ctrl.close()
        }
    }

    @Test fun savedRulesNeverOfferARestartAfterTheOriginalConnectionIsGone() {
        val outbound = StoredOutbound("out", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":1080}""")
        val profile = StoredProfile("home", "Нидерланды", "test", listOf(outbound), "out")
        val mode = RunMode.FULL_VPN
        val root = StoredRule("r", "home", sortIndex = 0, domains = listOf("private.example"), action = "BLOCK")
        val otherwise = StoredRule("rest", "home", sortIndex = 1)
        val before = StoredState(
            profiles = listOf(profile), selectedProfileId = "home", mode = mode.name,
            rules = listOf(root, otherwise)
        )
        val active = WindowsSimpleConnection(
            WindowsLaunchSnapshot(Path.of("unstarted.exe"), "offline"),
            profile.id, mode, before, 9L, 7L
        )
        val changed = before.copy(rules = listOf(root.copy(enabled = false), otherwise))
        fun offer(state: StoredState) = requireNotNull(WindowsRouteApply.offer(active, state, profile.id))
        var request by mutableStateOf(offer(changed))
        var saved by mutableStateOf(changed)
        var session by mutableStateOf(TunnelSnapshot(TunnelStatus.RUNNING, attemptId = 7L))
        var accepted = 0
        var dismissed = 0
        fun review(width: Int) = ImageComposeScene(width, 380, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    SavedRoutesDialog(request, saved, session, { accepted++ }, { dismissed++ })
                }
            }
        }
        val narrow = review(372)
        try {
            screenshot(narrow, "windows-routes-restart-150")
            for (caption in listOf("Позже", "Переподключиться")) {
                val label = awaitNode(narrow, caption) {
                    caption in texts(it) && it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
                }
                val lines = mutableListOf<TextLayoutResult>()
                label.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(lines)
                assertThat(lines.single().lineCount).isEqualTo(1)
            }
        } finally {
            narrow.close()
        }
        val scene = review(530)
        try {
            fun press(id: String) {
                val n = awaitNode(scene, id) { it.config.getOrNull(SemanticsProperties.TestTag) == id }
                assertThat(n.config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            }
            screenshot(scene, "windows-routes-restart")
            press("routes_apply_later")
            assertThat(accepted).isEqualTo(0)
            press("routes_apply_now")
            assertThat(accepted).isEqualTo(1)
            session = session.copy(attemptId = 8)
            screenshot(scene, "windows-routes-replaced")
            press("routes_apply_close")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Переподключиться")
            session = session.copy(attemptId = 7, status = TunnelStatus.STOPPED)
            press("routes_apply_close")
            session = session.copy(status = TunnelStatus.RUNNING)
            saved = changed.copy(healthUrl = "https://check.example/path")
            press("routes_apply_close")
            request = offer(saved)
            screenshot(scene, "windows-routes-pending")
            press("routes_apply_close")
            assertThat(dismissed).isEqualTo(5)
            assertThat(accepted).isEqualTo(1)
        } finally {
            scene.close()
        }
    }
}
