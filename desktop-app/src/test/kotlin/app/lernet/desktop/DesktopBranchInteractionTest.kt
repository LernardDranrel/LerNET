package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopBranchInteractionTest : BasicRenderFixture() {
    @OptIn(InternalComposeUiApi::class)
    private inner class PatchReview {
        val dir = Files.createTempDirectory("lernet-desktop-board-wires")
        val store = DesktopStore(dir)
        val owner = "grp_work"
        val first = StoredRule(
            "video", owner, sortIndex = 0, title = "Видео", domainSuffixes = listOf("video.example"),
            action = "PROXY", pipeName = "Офис"
        )
        val other = StoredRule("other", owner, sortIndex = 1, title = "Встречи", domains = listOf("meet.example"), action = "DIRECT")
        val third = StoredRule("more", owner, sortIndex = 2, title = "Почта", domains = listOf("mail.example"), action = "BLOCK")
        val last = StoredRule("rest", owner, sortIndex = 3, title = "Иначе")
        val initial = listOf(first, other, third, last)

        init {
            store.save(StoredState(groups = listOf(StoredGroup("work", "Работа")), mode = "VPN", rules = initial))
        }

        val ctrl = DesktopController(store)
        val scene = ImageComposeScene(1312, 810, Density(1f, 1.05f)) {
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
            repeat(5) {
                Snapshot.sendApplyNotifications()
                scene.render(nextFrame()).close()
            }
        }
        fun tap(key: String) {
            check(tag(key).config[SemanticsActions.OnClick].action!!.invoke())
            draw()
        }
        fun pointer(event: PointerEventType, at: Offset) {
            scene.sendPointerEvent(
                event, at, timeMillis = frameTime / 1_000_000L,
                type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = event != PointerEventType.Release)
            )
            draw()
        }
        fun arm(id: String) {
            tap("branch-map-fit")
            tap("branch-map-node:$id")
            tap("branch-map-actions")
            tap("pcb-wire-mode")
        }
        fun draft() = ctrl.routes.get(owner)
        fun available(name: String) = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        fun keypress(key: Key) {
            scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
            draw()
        }

        private fun verifyRemovalAndUndo() {
            arm("other")
            tap("wire_inputs")
            tap("wire_existing")
            screenshot(scene, "windows-wire-existing")
            tap("channel_source:pipe:video")
            screenshot(scene, "windows-wire-selected")
            assertThat(texts(tag("wire_selected_path")).joinToString()).contains("video.example")
            tag("wire_inspector_break")
            assertThat(nodes(scene).flatMap(::texts)).contains("Выбранное соединение")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Выбранное правило")
            val midpoint = tag("pcb-edge-break").boundsInRoot.center
            val queued = requireNotNull(tag("wire_selected_break").config[SemanticsActions.OnClick].action)
            tap("wire_unselect")
            queued.invoke()
            draw()
            assertThat(available("wire_place")).isFalse()
            assertThat(available("wire_inspector_break")).isFalse()
            assertThat(nodes(scene).flatMap(::texts)).contains("Выбранное правило")
            pointer(PointerEventType.Press, midpoint)
            pointer(PointerEventType.Release, midpoint)
            if (available("channel_source:pipe:video")) tap("channel_source:pipe:video")
            assertThat(texts(tag("wire_selected_path")).joinToString()).contains("Офис")
            tap("pcb-edge-break")
            val oldBreak = requireNotNull(tag("wire_place").config[SemanticsActions.OnClick].action)
            screenshot(scene, "windows-wire-release")
            tap("wire_stay")
            assertThat(draft().dirty).isFalse()
            keypress(Key.Delete)
            tag("wire_place")
            oldBreak.invoke()
            draw()
            assertThat(draft().dirty).isFalse()
            tap("wire_place")
            assertThat(draft().rules.single { it.id == first.id }.pipeName).isEmpty()
            assertThat(VpnRuleLayout.channels(draft())).contains("Офис")
            tap("branch-map-node:channel:Офис")
            val oldRemoval = requireNotNull(tag("channel_unused_delete").config[SemanticsActions.OnClick].action)
            screenshot(scene, "windows-wire-unused")
            tap("channel_unused_delete")
            assertThat(VpnRuleLayout.channels(draft())).doesNotContain("Офис")
            assertThat(available("branch-map-node:channel:Офис")).isFalse()
            tap("routes_undo")
            assertThat(VpnRuleLayout.channels(draft())).contains("Офис")
            oldRemoval.invoke()
            draw()
            assertThat(VpnRuleLayout.channels(draft())).contains("Офис")
            tap("routes_undo")
            assertThat(draft().rules).isEqualTo(initial)
            assertThat(store.load().rules).isEqualTo(initial)
        }

        private fun verifyDrag() {
            arm("other")
            val source = "pcb-wire-source"
            val channel = "pcb-wire-target:channel:Офис"
            tap(source)
            val a = tag(source).boundsInRoot.center
            val b = tag(channel).boundsInRoot.center + Offset(24f, 0f)
            screenshot(scene, "windows-wire-pads")
            tap(channel)
            val stale = tag("wire_place").config[SemanticsActions.OnClick].action!!
            tap("wire_stay")
            assertThat(draft().dirty).isFalse()
            pointer(PointerEventType.Press, a)
            pointer(PointerEventType.Move, (a + b) / 2f)
            tag("pcb-wire-moving")
            screenshot(scene, "windows-wire-dragging")
            pointer(PointerEventType.Move, b)
            tag("pcb-wire-preview:channel:Офис")
            screenshot(scene, "windows-wire-over-channel")
            assertThat(draft().dirty).isFalse()
            pointer(PointerEventType.Release, b)
            tag("wire_place")
            screenshot(scene, "windows-wire-confirm")
            stale.invoke()
            draw()
            assertThat(draft().dirty).isFalse()
            tap("wire_place")
            assertThat(draft().rules.single { it.id == other.id }.pipeName).isEqualTo("Офис")
            assertThat(draft().rules.single { it.id == third.id }.action).isEqualTo("BLOCK")
            assertThat(store.load().rules).isEqualTo(initial)
            tap("routes_undo")
            assertThat(draft().rules).isEqualTo(initial)
            tap("routes_redo")
        }

        private fun verifyKeyboard() {
            arm("other")
            tap("wire_inputs")
            screenshot(scene, "windows-wire-keyboard")
            val entry = tag("channel_source:video")
            check(entry.config[SemanticsActions.RequestFocus].action!!.invoke())
            draw()
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            draw()
            tag("wire_place")
            screenshot(scene, "windows-wire-reparent")
            tap("wire_place")
            val wired = draft().rules
            assertThat(wired.single { it.id == first.id }.parentId).isEqualTo(other.id)
            assertThat(wired.single { it.parentId == other.id && DesktopRouteTree.isElse(it) }.pipeName).isEqualTo("Офис")
            tap("routes_save")
            assertThat(store.load().rules).isEqualTo(wired)
            assertThat(ctrl.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        }

        fun verify() {
            try {
                verifyRemovalAndUndo()
                verifyDrag()
                verifyKeyboard()
            } finally {
                scene.close()
                ctrl.close()
                dir.toFile().deleteRecursively()
            }
        }
    }

    private inner class CableInspector {
        val store = DesktopStore(Files.createTempDirectory("lernet-cable-inspector"))
        val owner = "grp_work"
        val first = StoredRule(
            "video", owner, sortIndex = 0, title = "Видео", domainSuffixes = listOf("video.example"),
            action = "PROXY", pipeName = "Офис"
        )
        val rules = listOf(
            first,
            StoredRule(
                "other", owner, sortIndex = 1, title = "Встречи",
                domains = listOf("meet.example"), action = "DIRECT"
            ),
            StoredRule("rest", owner, sortIndex = 2, title = "Иначе")
        )
        val socket = StoredOutbound(
            "exit", "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":1}"""
        )

        init {
            store.save(
                StoredState(
                    profiles = listOf(StoredProfile("nl", "Кассета", "JSON_PASTE", listOf(socket), "exit", groupId = "work")),
                    selectedProfileId = "nl", groups = listOf(StoredGroup("work", "Работа")), mode = "PROXY", rules = rules
                )
            )
        }

        val ctrl = DesktopController(store, runtime = WindowsRuntime(coreExecutable = { error("Offline wiring") }))
        fun surface(width: Int, height: Int, scale: Float = 1.05f) = ImageComposeScene(width, height, Density(1f, scale)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(
                            ctrl,
                            DesktopNavigation({}, onOpenNetwork = {}),
                            preview = DesktopScreenPreview(page = "ROUTES"),
                            appearance = DesktopAppearance(reducedMotion = true),
                        )
                    }
                }
            }
        }
        var scene = surface(1440, 900)
        fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
        fun draw() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(nextFrame()).close()
            }
        }
        fun tap(name: String) {
            check(tag(name).config[SemanticsActions.OnClick].action!!.invoke())
            draw()
        }
        fun visible(name: String) = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        fun selectCable() {
            tap("branch-map-fit")
            tap("branch-map-node:other")
            tap("branch-map-actions")
            tap("pcb-wire-mode")
            tap("wire_inputs")
            tap("wire_existing")
            tap("channel_source:pipe:video")
        }

        private fun verifyInspector() {
            selectCable()
            tag("wire_inspector_break")
            assertThat(nodes(scene).flatMap(::texts)).contains("Выбранное соединение")
            tap("inspector_toggle")
            assertThat(visible("workspace_inspector")).isFalse()
            assertThat(texts(tag("wire_selected_path")).joinToString()).contains("video.example")
            tap("inspector_toggle")
            tag("wire_inspector_break")
            screenshot(scene, "windows-wire-inspector")
            scene.constraints = Constraints.fixed(646, 790)
            draw()
            assertThat(visible("workspace_inspector")).isFalse()
            tag("wire_selected_path")
            tap("inspector_toggle")
            tag("wire_inspector_break")
            val closeLabels = nodes(scene).filter { it.config.getOrNull(SemanticsActions.OnClick) != null && "Закрыть" in texts(it) }
            assertThat(closeLabels).hasSize(1)
            assertThat(closeLabels.single().config.getOrNull(SemanticsProperties.TestTag)).isEqualTo("panel_close")
            // Resizing constraints keeps the backing image and popup viewport at the old width.
            // Verify handoff on the same scene, then capture the real window below.
            tap("wire_inspector_break")
            tag("wire_place")
            assertThat(visible("panel_close")).isFalse()
            tap("wire_stay")
            tag("wire_selected_path")
            tap("inspector_toggle")
            tap("panel_close")
            assertThat(visible("wire_selected_path")).isFalse()
            assertThat(ctrl.routes.get(owner).dirty).isFalse()
        }

        private fun verifyDrawer() {
            scene.close()
            scene = surface(646, 790)
            selectCable()
            tap("inspector_toggle")
            tag("wire_inspector_break")
            screenshot(scene, "windows-wire-drawer")
            tap("panel_close")
            assertThat(visible("wire_selected_path")).isFalse()
        }

        private fun verifyLargeText() {
            scene.close()
            scene = surface(510, 645, 1.5f)
            tap("branch-map-fit")
            tap("branch-map-node:other")
            tap("branch-map-actions")
            tap("pcb-wire-mode")
            val choose = tag("wire_inputs").boundsInRoot
            val finish = tag("pcb-end-wire").boundsInRoot
            val fit = tag("branch-map-fit").boundsInRoot
            screenshot(scene, "windows-wire-compact-150")
            assertThat(finish.left).isAtLeast(choose.right)
            assertThat(finish.right).isAtMost(fit.left)
            assertThat(finish.height).isAtLeast(32f)
            assertThat(finish.width).isAtLeast(32f)
            assertThat(fit.right).isAtMost(510f)
            val exit = finish.center
            scene.sendPointerEvent(
                PointerEventType.Press, exit, timeMillis = frameTime / 1_000_000L,
                type = PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = true)
            )
            draw()
            scene.sendPointerEvent(PointerEventType.Release, exit, timeMillis = frameTime / 1_000_000L, type = PointerType.Mouse)
            draw()
            assertThat(visible("wire_inputs")).isFalse()
            assertThat(visible("pcb-end-wire")).isFalse()
            assertThat(ctrl.routes.get(owner).dirty).isFalse()
            assertThat(store.load().rules).isEqualTo(rules)
        }

        fun verify() {
            try {
                verifyInspector()
                verifyDrawer()
                verifyLargeText()
            } finally {
                scene.close()
                ctrl.close()
            }
        }
    }

    @Test fun aSelectedCableSurvivesFoldingTheInspectorAndItsDrawerClosesBeforeReview() {
        CableInspector().verify()
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun drawingAPatchOnWindowsAndChoosingByKeyboardReviewTheSameDestinationBeforeSaving() {
        PatchReview().verify()
    }

    @Test fun duplicateNamesIdentifyOnlyTheChosenCassetteAndNeverChangeTheFileNames() {
        val store = DesktopStore(Files.createTempDirectory("lernet-equal-names"))
        val names = listOf("Офис", "офис", "Офис · №1")
        val profiles = names.mapIndexed { index, name ->
            val exit = StoredOutbound(
                "e$index", "proxy", "socks",
                """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":${39100 + index}}"""
            )
            StoredProfile("p$index", name, "JSON_PASTE", listOf(exit), exit.id)
        }
        store.save(StoredState(profiles = profiles, selectedProfileId = "p0", mode = "PROXY", autostart = false))
        val controller = DesktopController(store, runtime = WindowsRuntime(coreExecutable = { error("Offline library") }))
        val scene = ImageComposeScene(466, 590, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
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
                            onSelect = { check(controller.choices.select(it)) },
                        ),
                        interaction = ShelfInteraction(compact = true),
                    ) {}
                }
            }
        }
        try {
            screenshot(scene, "windows-library-equal-names-150")
            click(scene, "офис · №3")
            assertThat(store.load().selectedProfileId).isEqualTo("p1")
            assertThat(store.load().profiles.map { it.name }).containsExactlyElementsIn(names).inOrder()
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun anOldRemovalButtonCannotDeleteTheReplacementEvenIfTheClickWasAlreadyQueued() {
        val store = DesktopStore(Files.createTempDirectory("lernet-cassette-confirm"))
        val row = StoredProfile(
            "p", "Первая", "JSON_PASTE",
            listOf(
                StoredOutbound("out", "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":4444}""")
            ),
            "out"
        )
        store.save(StoredState(profiles = listOf(row), mode = "PROXY", autostart = false, crashGuard = false))
        val controller = DesktopController(store, runtime = WindowsRuntime(coreExecutable = { error("Offline library") }))
        val scene = ImageComposeScene(520, 670, Density(1f, 1.4f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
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
                            onSelect = { error("Select") },
                        ),
                        interaction = ShelfInteraction(compact = true),
                    ) {}
                }
            }
        }
        try {
            fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            fun showRemoval() {
                check(tag("library_manage_p").config[SemanticsActions.OnClick].action!!.invoke())
                click(scene, "Удалить конфиг")
            }
            showRemoval()
            val delayed = tag("library_confirm_delete").config[SemanticsActions.OnClick].action!!
            screenshot(scene, "windows-cassette-delete-140")
            controller.library.rename("p", "Другая кассета")
            delayed.invoke()
            assertThat(store.load().profiles.single().name).isEqualTo("Другая кассета")
            repeat(8) { scene.render(nextFrame()).close() }
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Удалить конфиг?")
            showRemoval()
            val old = command(scene, "library_confirm_delete")
            val cancel = awaitNode(scene, "Отмена") { "Отмена" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            check(cancel.config[SemanticsActions.OnClick].action!!.invoke())
            check(old())
            command(scene, "library_manage_p")
            assertThat(store.load().profiles.single().name).isEqualTo("Другая кассета")
            showRemoval()
            check(old())
            assertThat(store.load().profiles.single().name).isEqualTo("Другая кассета")
            check(tag("library_confirm_delete").config[SemanticsActions.OnClick].action!!.invoke())
            assertThat(store.load().profiles).isEmpty()
            controller.library.undo(requireNotNull(controller.library.undoOffer.value))
            assertThat(store.load().profiles.single().name).isEqualTo("Другая кассета")
        } finally {
            scene.close()
            controller.close()
        }
    }
}
