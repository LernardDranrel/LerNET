package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.routing.RouteTree
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopBranchTransferTest : BasicRenderFixture() {
    @OptIn(InternalComposeUiApi::class)
    private inner class BranchTransfer {
        val dir = Files.createTempDirectory("lernet-desktop-branch-actions")
        val store = DesktopStore(dir)
        val owner = "grp_work"
        val first = StoredRule("video", owner, sortIndex = 0, title = "Видео", domainSuffixes = listOf("video.example"))
        val child = StoredRule("child", owner, first.id, 0, title = "Звонки", domains = listOf("call.video.example"), pipeName = "Офис")
        val nested = StoredRule("otherwise", owner, first.id, 1, title = "Иначе", action = "DIRECT")
        val other = StoredRule(
            "other", owner, sortIndex = 1, title = "Другие приложения",
            processes = listOf("chat.exe"), action = "DIRECT"
        )
        val last = StoredRule("rest", owner, sortIndex = 2, title = "Иначе")
        val initial = listOf(first, child, nested, other, last)

        init {
            store.save(
                StoredState(
                    groups = listOf(StoredGroup("work", "Работа")), mode = "VPN", rules = initial,
                    rulePositions = mapOf(child.id to RulePosition(44f, 60f))
                )
            )
        }

        val ctrl = DesktopController(store)
        val scene = ImageComposeScene(1174, 850, Density(1f, 1.15f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                val state by ctrl.state.collectAsState()
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopRoutes(state.saved, ctrl, owner)
                    }
                }
            }
        }

        fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
        fun draw() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(nextFrame()).close()
            }
        }
        fun tap(key: String) {
            check(tag(key).config[SemanticsActions.OnClick].action!!.invoke())
            draw()
        }
        fun act(text: String) {
            click(scene, text)
            draw()
        }
        fun rules() = ctrl.routes.get(owner).rules

        private lateinit var copy: StoredRule

        private fun copyBranch() {
            tap("branch-list-open")
            tap("branch-list-channel:Офис")
            tag("channel_source:child")
            screenshot(scene, "windows-channel-list")
            tap("channel_source:child")
            act("Редактировать")
            assertThat(tag("route_title").config[SemanticsProperties.EditableText].text).isEqualTo(child.title)
            tap("route-modal-cancel")
            act("Видео")
            act("Действия ▾")
            screenshot(scene, "windows-branch-actions")
            act("Дублировать ветку")
            assertThat(tag("route_title").config[SemanticsProperties.EditableText].text).isEqualTo("Видео · копия")
            tap("route-modal-save")
            copy = rules().single { it.title == "Видео · копия" }
            assertThat(rules().filter { it.parentId == copy.id }.map { it.title }).containsExactly(child.title, nested.title)
            act("Действия ▾")
            act("Удалить")
            screenshot(scene, "windows-branch-delete")
            check(tag("routes_delete_cancel").config[SemanticsActions.RequestFocus].action!!.invoke())
            draw()
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            draw()
            assertThat(rules().size).isEqualTo(8)
        }

        private fun moveBranch() {
            act("Действия ▾")
            tap("route_detach")
            assertThat(rules().single { it.id == copy.id }.parentId).isEqualTo(RouteTree.ORPHAN)
            assertThat(namedChannelSources(rules(), owner).getValue("Офис")).containsExactly(child)
            tap("routes_reset")
            tap("route-modal-stay")
            tap("detached_open")
            screenshot(scene, "windows-detached-branch")
            tap("detached:" + copy.id)
            tap("detached_edit")
            check(tag("route_title").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Рабочее видео")))
            draw()
            tap("route-modal-save")
            tap("detached_open")
            tap("detached:" + copy.id)
            tap("route_parent")
            tap("route_parent:other")
            screenshot(scene, "windows-detached-placement")
            tap("detached_place")
            assertThat(rules().single { it.id == copy.id }.parentId).isEqualTo(other.id)
            assertThat(rules().single { it.parentId == other.id && DesktopRouteTree.isElse(it) }.action).isEqualTo("DIRECT")
            assertThat(namedChannelSources(rules(), owner).getValue("Офис")).hasSize(2)
            assertThat(store.load().rules).isEqualTo(initial)
        }

        private fun verifyHistory() {
            tap("branch-map-open")
            screenshot(scene, "windows-branch-compound")
            val full = ctrl.routes.get(owner)
            assertThat(ctrl.routes.steps(owner, full).undo).isEqualTo(4)
            tap("routes_undo")
            assertThat(rules().single { it.id == copy.id }.parentId).isEqualTo(RouteTree.ORPHAN)
            tag("branch-map-node:other")
            screenshot(scene, "windows-branch-step-back")
            check(tag("routes_redo").config[SemanticsActions.RequestFocus].action!!.invoke())
            draw()
            fun shortcut(key: Key, shift: Boolean = false) {
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown, isCtrlPressed = true, isShiftPressed = shift))
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp, isCtrlPressed = true, isShiftPressed = shift))
                draw()
            }
            shortcut(Key.Y)
            assertThat(ctrl.routes.get(owner)).isEqualTo(full)
            shortcut(Key.Z)
            assertThat(rules().single { it.id == copy.id }.parentId).isEqualTo(RouteTree.ORPHAN)
            shortcut(Key.Z, shift = true)
            assertThat(ctrl.routes.get(owner)).isEqualTo(full)
            repeat(4) { shortcut(Key.Z) }
            assertThat(rules()).isEqualTo(initial)
            screenshot(scene, "windows-branch-clean-redo")
            shortcut(Key.Y)
            assertThat(ctrl.routes.steps(owner, ctrl.routes.get(owner)).undo).isEqualTo(1)
            repeat(3) { tap("routes_redo") }
            assertThat(ctrl.routes.get(owner)).isEqualTo(full)
            assertThat(store.load().rules).isEqualTo(initial)
        }

        private fun verifySavedBranch() {
            tap("routes_save")
            val after = store.load()
            assertThat(after.rules).hasSize(9)
            assertThat(after.rules.single { it.id == copy.id }.title).isEqualTo("Рабочее видео")
            assertThat(after.rulePositions[child.id]).isEqualTo(RulePosition(44f, 60f))
            assertThat(ctrl.routes.get(owner).dirty).isFalse()
            assertThat(ctrl.routes.steps(owner, ctrl.routes.get(owner)).available).isFalse()
            assertThat(ctrl.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        }

        fun verify() {
            try {
                copyBranch()
                moveBranch()
                verifyHistory()
                verifySavedBranch()
            } finally {
                scene.close()
                ctrl.close()
                dir.toFile().deleteRecursively()
            }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun anEntireBranchCanBeCopiedParkedAndRestoredInTheWindowsWorkspace() {
        BranchTransfer().verify()
    }
}
