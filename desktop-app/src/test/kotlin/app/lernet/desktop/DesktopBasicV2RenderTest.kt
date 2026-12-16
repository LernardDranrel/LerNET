package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.ArchiveReview
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.protection.ProtectionReport
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.engine.text.ShelfCheck
import app.lernet.review.recordFrame
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.SubscriptionDetails
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule

/** Mockup 03: rules, journal and settings open from the top; «Дополнительно» in settings is folded. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopBasicV2RenderTest {
    @get:Rule val sceneThread: TestRule = SceneThreadRule()

    private var frameTime = 0L
    private fun nextFrame() = frameTime.also { frameTime += 100_000_000 }

    @Test fun aSelectedCableSurvivesFoldingTheInspectorAndItsDrawerClosesBeforeReview() {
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
        store.save(
            StoredState(
                profiles = listOf(StoredProfile("nl", "Кассета", "JSON_PASTE", listOf(socket), "exit", groupId = "work")),
                selectedProfileId = "nl", groups = listOf(StoredGroup("work", "Работа")), mode = "PROXY", rules = rules
            )
        )
        val ctrl = DesktopController(store, coreExecutable = { error("Offline wiring") })
        fun surface(width: Int, height: Int, scale: Float = 1.05f) = ImageComposeScene(width, height, Density(1f, scale)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(ctrl, {}, {}, preview = DesktopScreenPreview(page = "ROUTES"), reducedMotion = true)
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
        try {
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
            assertThat(ctrl.routeDraft(owner).dirty).isFalse()
            scene.close()
            scene = surface(646, 790)
            selectCable()
            tap("inspector_toggle")
            tag("wire_inspector_break")
            screenshot(scene, "windows-wire-drawer")
            tap("panel_close")
            assertThat(visible("wire_selected_path")).isFalse()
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
            assertThat(ctrl.routeDraft(owner).dirty).isFalse()
            assertThat(store.load().rules).isEqualTo(rules)
        } finally {
            scene.close()
            ctrl.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun drawingAPatchOnWindowsAndChoosingByKeyboardReviewTheSameDestinationBeforeSaving() {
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
        store.save(StoredState(groups = listOf(StoredGroup("work", "Работа")), mode = "VPN", rules = initial))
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
        try {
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
            fun draft() = ctrl.routeDraft(owner)
            fun available(name: String) = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == name }
            fun keypress(key: Key) {
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
                draw()
            }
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
        } finally {
            scene.close()
            ctrl.close()
            dir.toFile().deleteRecursively()
        }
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
        val controller = DesktopController(store, coreExecutable = { error("Offline library") })
        val scene = ImageComposeScene(466, 590, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    ConfigList(
                        ui.saved, TunnelSnapshot(TunnelStatus.STOPPED), emptyMap(), controller,
                        compact = true, onImport = {}, onGroupRoutes = {}, onExportGroup = {},
                        onSelect = { check(controller.select(it)) }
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
        val controller = DesktopController(store, coreExecutable = { error("Offline library") })
        val scene = ImageComposeScene(520, 670, Density(1f, 1.4f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    ConfigList(
                        ui.saved, TunnelSnapshot(TunnelStatus.STOPPED), emptyMap(), controller,
                        compact = true, onImport = {}, onGroupRoutes = {}, onExportGroup = {}, onSelect = { error("Select") }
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
            controller.rename("p", "Другая кассета")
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
            controller.undo(requireNotNull(controller.libraryUndo.value))
            assertThat(store.load().profiles.single().name).isEqualTo("Другая кассета")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun anEntireBranchCanBeCopiedParkedAndRestoredInTheWindowsWorkspace() {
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
        store.save(
            StoredState(
                groups = listOf(StoredGroup("work", "Работа")), mode = "VPN", rules = initial,
                rulePositions = mapOf(child.id to RulePosition(44f, 60f))
            )
        )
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
        try {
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
            fun rules() = ctrl.routeDraft(owner).rules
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
            val copy = rules().single { it.title == "Видео · копия" }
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
            tap("branch-map-open")
            screenshot(scene, "windows-branch-compound")
            val full = ctrl.routeDraft(owner)
            assertThat(ctrl.routeSteps(owner, full).undo).isEqualTo(4)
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
            assertThat(ctrl.routeDraft(owner)).isEqualTo(full)
            shortcut(Key.Z)
            assertThat(rules().single { it.id == copy.id }.parentId).isEqualTo(RouteTree.ORPHAN)
            shortcut(Key.Z, shift = true)
            assertThat(ctrl.routeDraft(owner)).isEqualTo(full)
            repeat(4) { shortcut(Key.Z) }
            assertThat(rules()).isEqualTo(initial)
            screenshot(scene, "windows-branch-clean-redo")
            shortcut(Key.Y)
            assertThat(ctrl.routeSteps(owner, ctrl.routeDraft(owner)).undo).isEqualTo(1)
            repeat(3) { tap("routes_redo") }
            assertThat(ctrl.routeDraft(owner)).isEqualTo(full)
            assertThat(store.load().rules).isEqualTo(initial)
            tap("routes_save")
            val after = store.load()
            assertThat(after.rules).hasSize(9)
            assertThat(after.rules.single { it.id == copy.id }.title).isEqualTo("Рабочее видео")
            assertThat(after.rulePositions[child.id]).isEqualTo(RulePosition(44f, 60f))
            assertThat(ctrl.routeDraft(owner).dirty).isFalse()
            assertThat(ctrl.routeSteps(owner, ctrl.routeDraft(owner)).available).isFalse()
            assertThat(ctrl.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            ctrl.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `folder menu exposes automatic Boost and saves without a service`() {
        val store = DesktopStore(Files.createTempDirectory("lernet-boost-menu"))
        val group = StoredGroup("media", "Медиа")
        val policy = FolderConnection(countries = mapOf("de" to "DE", "nl" to "NL"))
        fun profile(id: String, name: String, port: Int): StoredProfile {
            val outbound = StoredOutbound(
                "exit-$id", "proxy", "socks",
                """{"type":"socks","server":"127.0.0.1","server_port":$port}"""
            )
            return StoredProfile(id, name, "JSON_PASTE", listOf(outbound), outbound.id, groupId = group.id)
        }
        store.save(
            StoredState(
                groups = listOf(group.copy(connection = policy)), mode = "PROXY", autostart = false,
                profiles = listOf(profile("de", "Франкфурт", 10001), profile("nl", "Амстердам", 10002)),
                selectedProfileId = "de", selectedFolderId = group.id
            )
        )
        val controller = DesktopController(store)
        val scene = ImageComposeScene(1180, 760, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(
                            controller, {}, {}, preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                            reducedMotion = true
                        )
                    }
                }
            }
        }
        try {
            click(scene, "Действия с папкой")
            screenshot(scene, "windows-boost-folder-menu")
            click(scene, "Boost")
            screenshot(scene, "windows-boost-off")
            click(scene, "Смена выхода по сервисам")
            screenshot(scene, "windows-boost-consent")
            assertThat(store.load().groups.single().connection.boost.enabled).isFalse()
            click(scene, "Включить Boost")
            awaitNode(scene, "Домены определяются автоматически") { "Домены определяются автоматически" in texts(it) }
            screenshot(scene, "windows-boost-enabled")
            click(scene, "Статистика Boost")
            screenshot(scene, "windows-boost-statistics")
            awaitNode(scene, "Проверок пока нет") { "Проверок пока нет" in texts(it) }
            awaitNode(scene, "Вернуться к настройкам") { "Вернитесь в настройки Boost и нажмите «Сохранить»." in texts(it) }
            click(scene, "Назад")
            click(scene, "Сохранить")
            assertThat(store.load().groups.single().connection.boost).isEqualTo(policy.boost.copy(enabled = true))
            controller.select("de")
            assertThat(store.load().selectedFolderId).isNull()
            click(scene, "Действия с папкой")
            click(scene, "Boost")
            awaitNode(scene, "Домены определяются автоматически") { "Домены определяются автоматически" in texts(it) }
            screenshot(scene, "windows-boost-choose-folder")
            click(scene, "Выбрать папку на пульте")
            assertThat(store.load().selectedFolderId).isEqualTo("media")
            assertThat(store.load().selectedProfileId).isEqualTo("de")
            awaitNode(scene, "Boost на пульте") { it.config.getOrNull(SemanticsProperties.TestTag) == "home_boost" }
            screenshot(scene, "windows-boost-folder-mounted")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun lookupByExitAndPreviousProbeWorksFromTheDesktopFolder() {
        val members = (1..150).map { "p$it" to "Выход $it" }
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.test", "https://mail.test/health"))
        val policy = FolderConnection(
            boost = FolderBoost(enabled = true, services = listOf(service))
        )
        val runtime = BoostRuntime(
            CoroutineScope(EmptyCoroutineContext),
            now = { 100_000L }
        )
        val network = BoostNetwork.identify("alpha", "Кабель")
        val alternate = BoostNetwork.identify("beta", "Мобильная сеть")
        fun add(
            id: String,
            ok: Boolean,
            url: String = service.probeUrl,
            source: BoostNetwork = network
        ) {
            runtime.journal.record(
                BoostObservation(
                    "test", service.id, url, id, source, 96_000,
                    if (ok) BoostOutcome.REPLY else BoostOutcome.TIMEOUT, if (ok) 27 else null
                )
            )
        }
        members.forEach { (id, _) -> add(id, true) }
        repeat(5) { tick ->
            add("p1", tick > 1)
            add("p2", true)
        }
        add("p2", false, source = alternate)
        runtime.journal.record(
            BoostObservation(
                "test", service.id, "https://mail.test/private-test-only", "p2", network, 96_000,
                BoostOutcome.ERROR, issue = BoostIssue.CERTIFICATE
            )
        )
        val scene = ImageComposeScene(960, 735, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(125, true) {
                        FolderConnectionDialog(
                            "База", members, policy, true, folderId = "test",
                            initialPage = FolderPage.BOOST, boostRuntime = runtime, close = {}
                        ) { _, _ -> error("Read only") }
                    }
                }
            }
        }
        try {
            click(scene, "Статистика Boost")
            click(scene, "Все сети")
            click(scene, "Кабель")
            awaitNode(scene, "best") { texts(it).any { value -> "Выше доля ответов у «Выход 2»" in value } }
            click(scene, "Все выходы с замерами · 150")
            val field = awaitNode(scene, "filter") { it.config.getOrNull(SemanticsProperties.TestTag) == "boost_report_search" }
            assertThat(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Выход 150"))).isTrue()
            awaitNode(scene, "last") { "Выход 150" in texts(it) }
            screenshot(scene, "windows-boost-last-exit-125")
            click(scene, "Назад")
            click(scene, "Почта")
            click(scene, "Только со сбоями · 2")
            awaitNode(scene, "two causes") { texts(it).contains("Ошибки · 1") }
            awaitNode(scene, "two timeouts") { texts(it).contains("Таймауты · 2") }
            awaitNode(scene, "service comparison") { texts(it).contains("Выше доля ответов у «Выход 2» · 6 из 6") }
            assertThat(nodes(scene).flatMap(::texts).none { "private-test-only" in it }).isTrue()
            screenshot(scene, "windows-boost-services-125")
            click(scene, "Прежний · mail.test · проверок 1")
            awaitNode(scene, "previous") { texts(it).any { value -> "История прежнего адреса" in value } }
            awaitNode(scene, "certificate") { texts(it).any { value -> "Сертификат не прошёл проверку" in value } }
            assertThat(nodes(scene).flatMap(::texts).any { "private-test-only" in it }).isFalse()
            screenshot(scene, "windows-boost-previous-endpoint-125")
            assertThat(runtime.journal.observations.value.size).isEqualTo(162)
        } finally {
            scene.close()
        }
    }

    @Test fun aBoostServiceCannotOverwriteAReplacementOrRecreateARemovedTarget() {
        fun policy(name: String, host: String) = FolderConnection(
            boost = FolderBoost(enabled = true, services = listOf(requireNotNull(BoostService.draft("m", name, host, ""))))
        )
        var source by mutableStateOf(policy("Почта", "mail.test"))
        var saved: FolderConnection? = null
        val scene = ImageComposeScene(420, 688, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(150, true) {
                        FolderConnectionDialog(
                            "База", listOf("a" to "Первый", "b" to "Второй"), source, true,
                            folderId = "test", initialPage = FolderPage.BOOST, close = { error("Lost folder edits") }
                        ) { _, draft -> saved = draft }
                    }
                }
            }
        }
        fun tagged(id: String) = awaitNode(scene, id) { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun action(id: String) = tagged(id).config[SemanticsActions.OnClick].action!!
        fun tap(id: String) {
            assertThat(action(id).invoke()).isTrue()
        }
        try {
            tap("boost_service_0")
            tap("boost_service_remove")
            val remove = action("boost_service_remove_confirm")
            source = policy("Видео", "video.test")
            repeat(8) {
                Snapshot.sendApplyNotifications()
                scene.render(nextFrame()).close()
            }
            remove.invoke()
            tagged("boost_service_changed")
            assertThat(tagged("boost-service-domains").config[SemanticsProperties.EditableText].text).isEqualTo("mail.test")
            screenshot(scene, "windows-boost-service-replaced-150")
            tap("boost_service_cancel")
            tap("boost_service_0")
            assertThat(tagged("boost-service-domains").config[SemanticsProperties.EditableText].text).isEqualTo("video.test")
            val title = tagged("boost-service-name")
            check(title.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Работа")))
            val apply = action("boost_service_done")
            source = FolderConnection()
            tagged("boost_service_changed")
            apply.invoke()
            assertThat(tagged("boost-service-name").config[SemanticsProperties.EditableText].text).isEqualTo("Работа")
            tap("boost_service_cancel")
            tap("folder_stay")
            tagged("boost_service_changed")
            tap("boost_service_cancel")
            tap("folder_discard")
            assertThat(saved).isNull()
            tap("folder-boost-save")
            assertThat(saved).isEqualTo(source)
        } finally {
            scene.close()
        }
    }

    @Test fun serviceSetupAndDiscardAreReversibleAndTheLastRemovalDoesNotStartDiscovery() {
        val existing = requireNotNull(BoostService.draft("m", "Почта", "mail.test", ""))
        val policy = FolderConnection(
            boost = FolderBoost(enabled = true, services = listOf(existing))
        )
        var saved: FolderConnection? = null
        val scene = ImageComposeScene(420, 688, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(150, true) {
                        FolderConnectionDialog(
                            "База",
                            listOf("a" to "Первый", "b" to "Второй"), policy, true, folderId = "test", initialPage = FolderPage.BOOST,
                            close = { error("Lost folder edits") }
                        ) { _, draft -> saved = draft }
                    }
                }
            }
        }
        fun tagged(id: String) = awaitNode(scene, id) { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun tap(id: String) {
            assertThat(tagged(id).config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            scene.render(nextFrame()).close()
        }
        fun change(id: String, value: String) {
            assertThat(tagged(id).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value))).isTrue()
            scene.render(nextFrame()).close()
        }
        try {
            tap("folder-boost-add")
            change("boost-service-domains", "https://пример.рф/watch?not-saved=private")
            tap("boost_extract_host")
            screenshot(scene, "windows-boost-idn-150")
            assertThat(nodes(scene).flatMap(::texts).any { "not-saved" in it }).isFalse()
            change("boost-service-name", "Кино")
            change("boost-service-url", "https://mail.test/")
            assertThat(tagged("boost_service_done").config.contains(SemanticsProperties.Disabled)).isTrue()
            tap("boost_default_url")
            assertThat(tagged("boost_service_done").config.contains(SemanticsProperties.Disabled)).isFalse()
            tap("boost_service_done")
            tap("boost_service_1")
            assertThat(tagged("boost-service-name").config[SemanticsProperties.EditableText].text).isEqualTo("Кино")
            tap("boost_service_remove")
            tap("boost_service_remove_confirm")
            tap("boost_service_0")
            tap("boost_service_remove")
            screenshot(scene, "windows-boost-last-target-150")
            tap("boost_service_remove_confirm")
            click(scene, "Назад")
            screenshot(scene, "windows-boost-exit-draft-150")
            tap("folder_stay")
            assertThat(saved).isNull()
            tap("folder-boost-save")
            assertThat(checkNotNull(saved).boost.enabled).isFalse()
            assertThat(checkNotNull(saved).boost.services).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `top buttons open settings and advanced knobs stay folded until asked`() {
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-basic-v2")))
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopScreen(controller, {}, {}, preview = DesktopScreenPreview(), topChrome = {
                        DesktopModeTabs(false, {}, reducedMotion = true)
                    })
                }
            }
        }
        try {
            screenshot(scene, "windows-basic-v2-home")
            listOf("Пульт", "Схема", "Диагностика").forEach { word ->
                assertThat(nodes(scene).any { texts(it).any { t -> t == word } }).isTrue()
            }
            assertThat(nodes(scene).any { "Анализ сети ↗" in texts(it) }).isFalse()
            click(scene, "Настройки")
            screenshot(scene, "windows-basic-v2-settings")
            assertThat(nodes(scene).any { "MTU туннеля" in texts(it) }).isFalse()
            click(scene, "Параметры ядра по умолчанию")
            screenshot(scene, "windows-basic-v2-settings-advanced")
            assertThat(nodes(scene).any { "MTU туннеля" in texts(it) }).isTrue()
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun `VPN rules open the branch map and edit only the selected owners legacy rule`() {
        val folder = "grp_work"
        val source = StoredRule(
            "sso", folder, "work", 0, title = "Единый вход", action = "PROXY",
            domains = listOf("login.office.example"), pipeName = "Офис"
        )
        val other = source.copy(id = "other", profileId = "home", parentId = null)
        val rules = listOf(
            StoredRule("work", folder, sortIndex = 0, title = "Рабочие сервисы", domainSuffixes = listOf("office.example")),
            source, StoredRule("work-else", folder, "work", 1, title = "Иначе", action = "DIRECT"),
            StoredRule("local", folder, sortIndex = 1, title = "Локальная сеть", cidrs = listOf("10.0.0.0/8"), action = "DIRECT"),
            StoredRule("else", folder, sortIndex = 2, title = "Иначе"), other,
        )
        val dir = Files.createTempDirectory("lernet-vpn-branches")
        val store = DesktopStore(dir)
        val outbound = StoredOutbound("socks", "proxy", "socks", """{"type":"socks","server":"office.example","server_port":1080}""")
        store.save(
            StoredState(
                groups = listOf(StoredGroup("work", "Работа")),
                profiles = listOf(
                    StoredProfile("office", "Офис", "JSON_PASTE", listOf(outbound), outbound.id, groupId = "work"),
                    StoredProfile("home", "Дом", "JSON_PASTE", listOf(outbound.copy(id = "home-exit")), "home-exit")
                ),
                rules = rules, selectedProfileId = "office",
                bypassApps = listOf("Mail.exe", "Editor.exe"),
            )
        )
        val controller = DesktopController(store)
        val scene = ImageComposeScene(1360, 860, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(
                            controller,
                            {},
                            {},
                            preview = DesktopScreenPreview(),
                            topChrome = { DesktopModeTabs(false, {}, reducedMotion = true) }
                        )
                    }
                }
            }
        }
        try {
            screenshot(scene, "vpn-branch-home")
            click(scene, "Правила")
            awaitNode(scene, "Схема по умолчанию") { it.config.getOrNull(SemanticsProperties.TestTag) == "expert-branch-map" }
            click(scene, "Список")
            screenshot(scene, "vpn-branch-list")
            awaitNode(scene, "Клавиша схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-open" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "vpn-branch-map")
            fun locateNode(tag: String) = awaitNode(scene, tag) { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            fun hitKey(tag: String) {
                assertThat(locateNode(tag).config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
                scene.render(nextFrame()).close()
            }
            hitKey("branch-workspace-menu")
            hitKey("pcb-probe-open")
            locateNode("pcb-probe-destination").config[SemanticsActions.SetText].action!!.invoke(
                AnnotatedString("login.office.example:443")
            )
            hitKey("pcb-probe-run")
            val result = locateNode("pcb-probe-readout")
            assertThat(texts(result).joinToString()).contains("Канал «Офис»")
            screenshot(scene, "windows-vpn-board-packet")
            hitKey("pcb-probe-readout")
            assertThat(texts(locateNode("route_decision_summary")).single()).contains("login.office.example:443")
            screenshot(scene, "windows-vpn-board-explained")
            hitKey("route_decision_close")
            hitKey("pcb-clear-result")
            hitKey("branch-workspace-menu")
            hitKey("pcb-probe-open")
            hitKey("pcb-probe-exceptions")
            click(scene, "Mail.exe")
            hitKey("pcb-probe-options")
            val setProgram = locateNode("pcb-probe-owner").config[SemanticsActions.SetText].action!!
            assertThat(setProgram(AnnotatedString("*.exe"))).isTrue()
            awaitNode(scene, "Недопустимый шаблон") { texts(it).any { value -> "без кавычек" in value } }
            assertThat(locateNode("pcb-probe-run").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(setProgram(AnnotatedString("C:\\Work\\Mail.exe"))).isTrue()
            awaitNode(scene, "Проверка разрешена") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "pcb-probe-run" &&
                    !it.config.contains(SemanticsProperties.Disabled)
            }
            hitKey("pcb-probe-run")
            val bypass = texts(locateNode("pcb-probe-readout")).joinToString()
            assertThat(bypass).contains("VPN · программа напрямую")
            assertThat(bypass).contains("По схеме · Канал «Офис»")
            screenshot(scene, "windows-vpn-before-board")
            hitKey("pcb-probe-readout")
            assertThat(texts(locateNode("route_decision_priority")).joinToString()).contains("Программы через VPN")
            screenshot(scene, "windows-vpn-exception-details")
            hitKey("route_decision_close")
            hitKey("pcb-clear-result")
            hitKey("branch-map-fit")
            hitKey("pcb-locate")
            locateNode("pcb-find").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("login.office.example"))
            locateNode("pcb-locate:rule:sso")
            screenshot(scene, "windows-vpn-find-module")
            hitKey("pcb-locate:rule:sso")
            locateNode("branch-map-edit")
            assertThat(locateNode("branch-map-node:sso").boundsInRoot.width).isGreaterThan(300f)
            screenshot(scene, "windows-vpn-focused-module")
            hitKey("pcb-locate")
            locateNode("pcb-find").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Рабочие сервисы"))
            hitKey("pcb-locate-fit:work")
            assertThat(store.load().rules).isEqualTo(rules)
            val work = awaitNode(
                scene,
                "Рабочие сервисы на плате"
            ) { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-node:work" }
            val point = work.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Move, point)
            scene.sendPointerEvent(
                PointerEventType.Press, point, buttons = PointerButtons(isSecondaryPressed = true),
                button = PointerButton.Secondary
            )
            scene.sendPointerEvent(PointerEventType.Release, point, button = PointerButton.Secondary)
            click(scene, "Свойства")
            assertThat(store.load().rules).isEqualTo(rules)
            work.config[SemanticsActions.OnClick].action!!.invoke()
            val collapse = awaitNode(
                scene,
                "Свернуть · Рабочие сервисы"
            ) { "Свернуть · Рабочие сервисы" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            collapse.config[SemanticsActions.OnClick].action!!.invoke()
            val fold = awaitNode(
                scene,
                "Раскрыть · Рабочие сервисы"
            ) { "Раскрыть · Рабочие сервисы" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            fold.config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "vpn-branch-expanded")
            awaitNode(scene, "Команды схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-workspace-menu" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            click(scene, "Найти правило")
            val search = awaitNode(scene, "Фокус клавиатуры в поле поиска схемы") {
                "Найти правило" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                    it.config.getOrNull(SemanticsActions.SetText) != null &&
                    it.config.getOrNull(SemanticsProperties.Focused) == true
            }
            search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Единый вход"))
            val hit = awaitNode(
                scene,
                "Результат поиска по ветке"
            ) { "Вся схема › Рабочие сервисы" in texts(it) && "Единый вход" in texts(it) }
            hit.config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(store.load().rules).isEqualTo(rules)
            click(scene, "Редактировать")
            val title = awaitNode(
                scene,
                "Заголовок правила"
            ) { it.config.getOrNull(SemanticsProperties.EditableText)?.text == source.title }
            title.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Вход в портал"))
            click(scene, "В черновик · Ctrl+Enter")
            assertThat(store.load().rules).isEqualTo(rules)
            click(scene, "Сохранить")
            val reopened = DesktopStore(dir).load()
            assertThat(reopened.rules.first { it.id == source.id }).isEqualTo(source.copy(title = "Вход в портал"))
            assertThat(reopened.rules.filter { it.profileId == "home" }).containsExactly(other)
            awaitNode(scene, "Команды схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-workspace-menu" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            click(scene, "Перенос схемы…")
            screenshot(scene, "vpn-scheme-transfer")
            click(scene, "Скопировать с…")
            click(scene, "Конфиг · Дом")
            awaitNode(scene, "Подтвердить схему") { it.config.getOrNull(SemanticsProperties.TestTag) == "scheme_apply" }
            screenshot(scene, "vpn-scheme-copy")
            click(scene, "В черновик")
            assertThat(store.load().rules).isEqualTo(reopened.rules)
            click(scene, "Сохранить")
            val copied = store.load().rules.single { it.profileId == folder }
            assertThat(copied.id).isNotEqualTo(other.id)
            assertThat(copied.copy(id = other.id, profileId = other.profileId)).isEqualTo(other)
            assertThat(store.load().rules.filter { it.profileId == "home" }).containsExactly(other)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun explicitSocketMountsSurviveBothFormatsAndNeverOverwriteSameNamedRules() {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-socket"))
        val scope = "grp_base"
        val channel = "Офис"
        val socket = PolicyCanvasKeys.channel(channel)
        val node = PolicyCanvasKeys.node(socket)
        val branch = StoredRule(socket, scope, sortIndex = 0, domains = listOf("room.example"), pipeName = channel)
        val root = StoredRule("fallback", scope, sortIndex = 1)
        val position = PolicyCanvasPoint.mounted(80f, 90f, -8f, 4f, swapped = true)
        val target = PolicyCanvasPoint.mounted(5f, 20f, 16f, 8f, swapped = true)
        val raw = """{"axis":{"x":1,"y":0},"pipe:Офис":{"x":480,"y":120},"pipe:Свободен":{"x":460,"y":40}}"""
        store.save(StoredState(groups = listOf(StoredGroup("base", "База", canvasLayout = raw)), rules = listOf(branch, root)))
        val ctrl = DesktopController(store)
        try {
            val original = ctrl.routeDraft(scope)
            assertThat(original.layout).isEmpty()
            assertThat(VpnRuleLayout.channels(original)).containsExactly("Офис", "Свободен")
            val mounted = original.copy(layout = mapOf(node to position, socket to target))
            assertThat(ctrl.commitRuleDraft(scope, mounted)).isTrue()
            assertThat(store.load().rulePositions).containsExactly(socket, RulePosition(position.x, position.y, position.shift))
            val fresh = ctrl.routeDraft(scope)
            assertThat(fresh.layout).isEqualTo(mounted.layout)
            assertThat(VpnRuleLayout.withoutSocket(fresh, channel)).isEqualTo(fresh)
            val archived = VpnRuleLayout.archive(fresh)
            assertThat(archived["pin:pipe:Офис"]).isEqualTo(target)
            assertThat(archived["pin:rule:channel:Офис"]).isEqualTo(position)
            val read = VpnRuleLayout.import(original, fresh.rules, archived)
            assertThat(read.layout).isEqualTo(mounted.layout)
            assertThat(read.layout.getValue(socket).displacement(220f, 125f)).isEqualTo(BoardShift(16f, 8f))
            val aligned = VpnRuleLayout.withoutSocket(fresh, "Свободен").copy(layout = emptyMap())
            assertThat(ctrl.commitRuleDraft(scope, aligned)).isTrue()
            val reset = ctrl.routeDraft(scope)
            assertThat(reset.layout).isEmpty()
            assertThat(VpnRuleLayout.channels(reset)).containsExactly("Офис")
            assertThat(reset.extras).containsKey("axis")
            assertThat(store.load().rulePositions).isEmpty()
        } finally {
            ctrl.close()
        }
    }

    @Test
    fun `VPN pins round trip without touching a channel another owner or routing order`() {
        val rule = StoredRule("root", "grp_work", sortIndex = 0, domains = listOf("old.example"))
        val other = StoredRule("b", "home", sortIndex = 0)
        val dir = Files.createTempDirectory("vpn-rule-pins")
        val store = DesktopStore(dir)
        store.save(
            StoredState(
                rules = listOf(rule, other),
                groups = listOf(StoredGroup("work", "Работа", canvasLayout = """{"pipe:Офис":{"x":15,"y":20}}""")),
                rulePositions = mapOf(rule.id to RulePosition(120f, 25f), other.id to RulePosition(5f, 6f))
            )
        )
        val ctrl = DesktopController(store)
        try {
            val initial = ctrl.routeDraft(rule.profileId)
            val cycle = initial.copy(rules = listOf(rule.copy(parentId = rule.id)))
            assertThat(ctrl.commitRuleDraft(rule.profileId, cycle)).isFalse()
            val collision = initial.copy(rules = listOf(rule.copy(id = other.id)))
            assertThat(ctrl.commitRuleDraft(rule.profileId, collision)).isFalse()
            assertThat(store.load().rules).containsExactly(rule, other)
            val nodeKey = PolicyCanvasKeys.node(rule.id)
            val position = PolicyCanvasPoint(160f, 50f)
            val next = initial.copy(layout = initial.layout + (nodeKey to position) + ("root" to position.copy(x = 10f)))
            assertThat(ctrl.commitRuleDraft(rule.profileId, next)).isTrue()
            assertThat(ctrl.routeDraft(rule.profileId).layout).isEqualTo(next.layout)
            assertThat(ctrl.commitRuleDraft(rule.profileId, next.copy(layout = emptyMap()))).isFalse()
            val saved = ctrl.routeDraft(rule.profileId)
            assertThat(ctrl.commitRuleDraft(rule.profileId, saved.copy(layout = emptyMap()))).isTrue()
            val reopened = store.load()
            assertThat(reopened.groups.single().canvasLayout).isEqualTo("""{"pipe:Офис":{"x":15,"y":20}}""")
            assertThat(reopened.rulePositions).containsExactly(other.id, RulePosition(5f, 6f))
            assertThat(reopened.rules).containsExactly(rule, other)
        } finally {
            ctrl.close()
        }
    }

    @Test fun skippedProbesAndReasonTextCannotCreateFailuresOrHideAPathFailure() {
        val skipped = ProbeResult(
            message = "Подключение изменилось · повторите проверку",
            tunnelMessage = "Ранее сервер не отвечал"
        )
        assertThat(skipped.shelfCheck()).isEqualTo(ShelfCheck.UNMEASURED)
        assertThat(configCheckLine(skipped)?.tone).isEqualTo(ConfigCheckWords.Tone.NEUTRAL)
        assertThat(skipped.tunnelFailed).isFalse()
        val conflict = ProbeResult(
            message = "Подключён сейчас", latencyIsEndToEnd = true,
            tunnelMessage = "Пересечение маршрутов"
        )
        assertThat(conflict.shelfCheck()).isEqualTo(ShelfCheck.UNMEASURED)
        assertThat(configCheckLine(conflict)?.text).isEqualTo("Пересечение маршрутов")
        val tcpThenFail = ProbeResult(latencyMs = 20, pathMeasured = true)
        assertThat(tcpThenFail.shelfCheck()).isEqualTo(ShelfCheck.PATH_DOWN)
        assertThat(tcpThenFail.tunnelFailed).isTrue()
        val path = ProbeResult(noResponse = true, tunnelLatencyMs = 56, pathMeasured = true)
        assertThat(path.shelfCheck()).isEqualTo(ShelfCheck.PATH_UP)
        assertThat(ProbeResult(checking = true, noResponse = true).shelfCheck()).isEqualTo(ShelfCheck.PENDING)
        assertThat(ProbeResult(noResponse = true, latencyIsEndToEnd = true).shelfCheck()).isEqualTo(ShelfCheck.PATH_DOWN)
    }

    @Test fun theShelfSummaryOpensBoostReadingsWithNoSettingsStepOrNewProbe() {
        val store = DesktopStore(Files.createTempDirectory("lernet-library-check-report"))
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val group = StoredGroup("base", "База", connection = policy)
        fun profile(id: String) = StoredProfile(
            id, id, "JSON_PASTE",
            listOf(
                StoredOutbound(id, "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":1}""")
            ),
            id, groupId = "base"
        )
        store.save(
            StoredState(
                groups = listOf(group), mode = "PROXY", autostart = false, crashGuard = false,
                profiles = listOf(profile("de"), profile("nl")), selectedProfileId = "de"
            )
        )
        val controller = DesktopController(store, coreExecutable = { error("Offline library") })
        val readings = mapOf("de" to ProbeResult(latencyMs = 17))
        val scene = ImageComposeScene(460, 750, Density(1f, 1.25f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    ConfigList(
                        ui.saved, TunnelSnapshot(TunnelStatus.STOPPED), readings, controller,
                        compact = true, onImport = {}, onGroupRoutes = {}, onExportGroup = {},
                        onSelect = { error("Unexpected connection") }
                    ) {}
                }
            }
        }
        try {
            fun activate(key: String) {
                val button = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
                check(button.config[SemanticsActions.OnClick].action!!.invoke())
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render(nextFrame()).close()
                }
            }
            activate("library_check_summary")
            screenshot(scene, "windows-library-boost-link")
            activate("library_overview_boost")
            assertThat(nodes(scene).flatMap(::texts)).containsAtLeast("Статистика Boost", "Папка · База")
            screenshot(scene, "windows-library-boost-direct")
            activate("boost_report_settings")
            assertThat(nodes(scene).flatMap(::texts)).contains("Boost · База")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(controller.boostRuntime.journal.observations.value).isEmpty()
            assertThat(store.load().selectedProfileId).isEqualTo("de")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun aNumberedEmptyFolderRemainsARealMatchAfterAQuery() {
        val store = DesktopStore(Files.createTempDirectory("lernet-library-empty-search"))
        val groups = listOf(StoredGroup("base", "Папка"), StoredGroup("second", "Папка"))
        store.save(StoredState(groups = groups, mode = "PROXY", autostart = false, crashGuard = false))
        val controller = DesktopController(store, coreExecutable = { error("Offline library") })
        val shelf = DesktopShelfView().apply { search = "Папка · №2" }
        val imports = mutableListOf<String?>()
        val scene = ImageComposeScene(460, 750, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    ConfigList(
                        ui.saved, TunnelSnapshot(TunnelStatus.STOPPED), emptyMap(), controller,
                        compact = true, onImport = { imports += it }, onGroupRoutes = {}, onExportGroup = {}, shelfView = shelf,
                        onSelect = { error("A search cannot change the active cassette") }
                    ) {}
                }
            }
        }
        try {
            awaitNode(scene, "Поиск готов") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "library_found" && "Сверяем выходы…" !in texts(it)
            }
            screenshot(scene, "windows-library-empty-match-150")
            val tags = nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            assertThat(tags).doesNotContain("library_empty_filter")
            assertThat(tags).doesNotContain("library_folder_actions_base")
            assertThat(tags).contains("library_folder_actions_second")
            assertThat(nodes(scene).flatMap(::texts)).contains("Папок · 1")
            assertThat(tags).contains("library_empty_place_second")
            click(scene, "Добавить кассету")
            assertThat(imports).containsExactly("second")
            shelf.search = ""
            awaitNode(scene, "Обе папки") { it.config.getOrNull(SemanticsProperties.TestTag) == "library_folder_base" }
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Папка пуста")
            val key = awaitNode(scene, "Раскрыть") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "library_expand_second"
            }
            checkNotNull(key.config[SemanticsActions.OnClick].action).invoke()
            awaitNode(scene, "Пустая папка") { it.config.getOrNull(SemanticsProperties.TestTag) == "library_empty_place_second" }
            assertThat(nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) })
                .doesNotContain("library_empty_place_base")
        } finally {
            scene.close()
            controller.close()
        }
    }

    private fun reviewShelf(checkShelf: (ImageComposeScene, DesktopController) -> Unit) {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-expert-library"))
        val socket = StoredOutbound("de", "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":1}""")
        store.save(
            StoredState(
                groups = listOf(StoredGroup("base", "База")), mode = "PROXY", autostart = false, crashGuard = false,
                profiles = listOf(StoredProfile("de", "Основной", "JSON_PASTE", listOf(socket), "de", groupId = "base")),
                selectedProfileId = "de",
            )
        )
        val controller = DesktopController(store, coreExecutable = { error("Offline library") })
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

    @Test fun expertShowsAFileFailureAndUndoWithoutLeavingTheWorkspace() {
        val dir = Files.createTempDirectory("lernet-expert-feedback")
        val store = DesktopStore(dir)
        store.save(StoredState(groups = listOf(StoredGroup("base", "База")), autostart = false, crashGuard = false))
        val bad = Files.writeString(dir.resolve("incomplete.json"), """{"schema":""")
        val controller = DesktopController(store, coreExecutable = { error("Offline library") })
        val state = ExpertUiState(NetworkPolicy(), reducedMotion = true)
        val scene = ImageComposeScene(698, 485, Density(1f, 1.5f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopExpert(
                            state, {
                                check(it == ExpertIntent.Import)
                                controller.openArchive(bad, expert = true)
                            },
                            notices = { ExpertFeedback(controller, it) }
                        )
                    }
                }
            }
        }
        try {
            val close = "expert_action_close"
            fun visible(test: (String) -> Boolean) = awaitNode(scene, "Результат действия") {
                val ui = controller.state.value
                !ui.archiveBusy && ui.message in texts(it) && test(ui.message)
            }
            check(command(scene, "expert_tools_open")())
            check(command(scene, "expert_workspace_import")())
            visible { "архив" in it && "Не удалось" in it }
            assertThat(controller.state.value.archive).isNull()
            screenshot(scene, "windows-expert-archive-failure-150")
            fun findTemplate(node: SemanticsNode): SemanticsNode? =
                if ("Общий" in texts(node) && node.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null) {
                    node
                } else {
                    node.children.firstNotNullOfOrNull(::findTemplate)
                }
            val template = scene.semanticsOwners.firstNotNullOf { findTemplate(it.unmergedRootSemanticsNode) }
            val layout = mutableListOf<TextLayoutResult>()
            check(template.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout))
            val title = layout.single()
            assertThat(title.layoutInput.text.text).isEqualTo("Общий")
            assertThat(title.getLineEnd(0, visibleEnd = true)).isEqualTo("Общий".length)
            assertThat(title.isLineEllipsized(0)).isFalse()
            assertThat(title.hasVisualOverflow).isFalse()
            check(command(scene, close)())
            assertThat(controller.state.value.message).isEmpty()
            val path = dir.resolve("journal.txt")
            controller.saveJournal(path)
            visible { "Журнал сохранён" in it }
            assertThat(Files.readString(path)).contains("для Windows")
            check(command(scene, close)())
            val repeated = "Версия скопирована"
            controller.showMessage(repeated)
            visible { it == repeated }
            val first = command(scene, close)
            controller.showMessage(repeated)
            check(first())
            assertThat(controller.state.value.message).isEqualTo(repeated)
            visible { it == repeated }
            check(command(scene, close)())
            assertThat(controller.state.value.message).isEmpty()
            controller.deleteGroup("base")
            assertThat(controller.state.value.saved.groups).isEmpty()
            val undo = command(scene, "undo_delete")
            screenshot(scene, "windows-expert-undo-library-150")
            check(undo())
            assertThat(controller.state.value.saved.groups.single().id).isEqualTo("base")
            assertThat(controller.libraryUndo.value).isNull()
        } finally {
            scene.close()
            controller.close()
        }
    }

    private fun command(scene: ImageComposeScene, key: String): () -> Boolean =
        awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            .config[SemanticsActions.OnClick].action!!

    @Test fun leadingZerosRequireAnExplicitChoiceAndTheReplacementIsBoundToOneHost() {
        var address by mutableStateOf("010.000.1.8")
        val changes = mutableListOf<String>()
        val scene = ImageComposeScene(460, 750, Density(1f, 1.25f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    NetworkHostField("IP назначения", address, {
                        changes.add(it)
                        address = it
                    }, numericOnly = true)
                }
            }
        }
        try {
            fun prepare() {
                command(scene, "host_dial")()
                awaitNode(scene, "decimal proposal") {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "host_dial_set" &&
                        !it.config.contains(SemanticsProperties.Disabled)
                }
            }
            prepare()
            screenshot(scene, "windows-address-leading-zero-review-125")
            val stale = command(scene, "host_dial_set")
            command(scene, "host_dial_cancel")()
            stale()
            assertThat(changes).isEmpty()
            assertThat(address).isEqualTo("010.000.1.8")
            prepare()
            val old = command(scene, "host_dial_set")
            address = "192.000.2.1"
            awaitNode(scene, "new address") { texts(it).any { value -> "192.0.2.1" in value } }
            old()
            assertThat(changes).isEmpty()
            prepare()
            val save = command(scene, "host_dial_set")
            save()
            save()
            assertThat(changes).containsExactly("192.0.2.1")
        } finally {
            scene.close()
        }
    }

    @Test
    fun theExpertShelfKeepsTheFolderAndLibraryExportsSeparate() = reviewShelf { scene, controller ->
        val before = controller.state.value.saved
        fun scope() = texts(
            awaitNode(scene, "Область архива") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "archive_export_scope"
            }
        )
        check(command(scene, "library_folder_actions_base")())
        click(scene, "Экспортировать папку")
        assertThat(scope()).contains("Только папка «База»")
        screenshot(scene, "windows-expert-export-folder-150")
        check(command(scene, "archive_export_cancel")())
        click(scene, "Добавить конфиг или папку")
        click(scene, "Экспортировать всё")
        assertThat(scope()).contains("Архив · Вся библиотека")
        fun unavailable() = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "archive_export_unavailable" }
        assertThat(unavailable()).isTrue()
        check(command(scene, "archive_export_templates")())
        awaitNode(scene, "Доступно") {
            it.config.getOrNull(SemanticsProperties.TestTag) == "archive_export_choose" && !it.config.contains(SemanticsProperties.Disabled)
        }
        assertThat(unavailable()).isFalse()
        screenshot(scene, "windows-expert-export-library-150")
        check(command(scene, "archive_export_cancel")())
        command(scene, "library_folder_actions_base")
        assertThat(controller.state.value.saved).isEqualTo(before)
    }

    @Test
    fun theExpertShelfShowsWhenTheReviewedCopyIsAlreadyOutOfDate() = reviewShelf { scene, controller ->
        check(command(scene, "library_manage_de")())
        val copy = command(scene, "library_profile_copy")
        controller.rename("de", "Обновлённый")
        check(copy())
        val dismiss = command(scene, "library_copy_issue")
        screenshot(scene, "windows-expert-copy-replaced-150")
        check(dismiss())
        command(scene, "library_manage_de")
        assertThat(controller.state.value.saved.profiles.single().name).isEqualTo("Обновлённый")
        assertThat(controller.state.value.saved.selectedProfileId).isEqualTo("de")
    }

    @Test
    fun anAddButtonCannotApproveReplacementEvenIfBothClicksPrecedeTheNextFrame() {
        val raw = TransferCodec.encode(
            TransferBundle(
                scope = "all", groups = listOf(TransferGroup("studio", "Студия", emptyList())),
                profiles = emptyList(), rules = emptyList()
            )
        )
        val review = ArchiveReview.read(raw, emptyList(), emptySet())
        val choices = mutableListOf<Pair<Boolean, Boolean>>()
        var cancelled = 0
        val scene = ImageComposeScene(480, 740, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ArchiveReviewDialog(review, true, { cancelled++ }) { links, replace -> choices.add(links to replace) }
            }
        }
        try {
            val add = command(scene, "archive-accept")
            check(command(scene, "archive-replace")())
            check(add())
            assertThat(choices).isEmpty()
            val replace = command(scene, "archive-replace-confirm")
            val back = command(scene, "archive-back")
            check(back())
            check(replace())
            check(add())
            assertThat(choices).isEmpty()
            assertThat(cancelled).isEqualTo(0)
            check(command(scene, "archive-replace")())
            val confirmed = command(scene, "archive-replace-confirm")
            check(confirmed())
            check(confirmed())
            check(back())
            assertThat(choices).containsExactly(false to true)
            assertThat(cancelled).isEqualTo(0)
        } finally {
            scene.close()
        }
    }

    @Test
    fun aQueuedExportCannotRestoreSubscriptionLinksAfterOptOutOrCancel() {
        val approved = mutableListOf<ArchiveOptions>()
        fun offer() = ArchiveContents(null, folders = 1, profiles = 2, subscriptions = 1, templates = 1, rules = 2)
        var contents by mutableStateOf(offer())
        var cancelled = 0
        val scene = ImageComposeScene(510, 750, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ArchiveExportDialog(contents, { cancelled++ }) { approved += it }
            }
        }
        try {
            val exportWithLinks = command(scene, "archive_export_choose")
            check(command(scene, "archive_export_subscriptions")())
            check(exportWithLinks())
            assertThat(approved).isEmpty()
            val detached = command(scene, "archive_export_choose")
            check(command(scene, "archive_export_cancel")())
            check(detached())
            assertThat(approved).isEmpty()
            assertThat(cancelled).isEqualTo(1)
            contents = offer()
            val previousOffer = command(scene, "archive_export_choose")
            contents = offer()
            val optOut = command(scene, "archive_export_subscriptions")
            check(previousOffer())
            check(optOut())
            assertThat(approved).isEmpty()
            val confirm = command(scene, "archive_export_choose")
            check(confirm())
            check(confirm())
            assertThat(approved).containsExactly(ArchiveOptions(templates = true, subscriptions = false))
            contents = ArchiveContents(null, folders = 1, profiles = 0, subscriptions = 1, templates = 1, rules = 0)
            check(command(scene, "archive_export_subscriptions")())
            awaitNode(scene, "Пустая папка без подписки") { "Папки сохранятся без ссылок на обновление." in texts(it) }
            assertThat(nodes(scene).flatMap(::texts).none { it.contains("локальные копии") }).isTrue()
        } finally {
            scene.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun folderCommandsKeepTheirTargetAndEnterOnCancelDoesNotDeleteAnything() {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-library-actions"))
        val group = StoredGroup("base", "База")
        val second = StoredGroup("test", "Лаборатория")
        fun profile(id: String, name: String) = StoredProfile(
            id, name, "JSON_PASTE",
            listOf(
                StoredOutbound(id, "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":1}""")
            ),
            id, groupId = "base"
        )
        store.save(
            StoredState(
                groups = listOf(group, second), mode = "PROXY", autostart = false, crashGuard = false,
                profiles = listOf(profile("de", "Основной"), profile("nl", "Другой")), selectedProfileId = "de"
            )
        )
        val events = mutableListOf<String>()
        val controller = DesktopController(store)
        val readings = mapOf(
            "de" to ProbeResult(latencyMs = 17, pathMeasured = true),
            "nl" to ProbeResult(directCheckUnavailable = true)
        )
        val scene = ImageComposeScene(460, 750, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        val ui by controller.state.collectAsState()
                        ConfigList(
                            ui.saved, TunnelSnapshot(TunnelStatus.STOPPED), readings, controller,
                            compact = true, onImport = { events += "add/$it" }, onGroupRoutes = { events += "rules/$it" },
                            onExportGroup = { events += "export/${it.id}" }, onSelect = { error("Unexpected connection") }
                        ) {}
                    }
                }
            }
        }
        try {
            fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            fun draw() {
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render(nextFrame()).close()
                }
            }
            fun activate(key: String) {
                check(tag(key).config[SemanticsActions.OnClick].action!!.invoke())
                draw()
            }
            fun folder() = activate("library_folder_actions_base")
            activate("library_check_summary")
            screenshot(scene, "windows-library-checks-150")
            activate("library_overview_failed")
            assertThat(nodes(scene).flatMap(::texts)).contains("Без ответа · 1")
            assertThat(store.load().selectedProfileId).isEqualTo("de")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            activate("library_filter_reset")
            folder()
            screenshot(scene, "windows-folder-actions-150")
            awaitNode(scene, "failed path") { texts(it).any { value -> "Полный путь · 0/1" in value && "Без замера · 1" in value } }
            val swap = tag("library_folder_swap")
            assertThat(swap.config[SemanticsProperties.Role]).isEqualTo(Role.Switch)
            assertThat(swap.config[SemanticsProperties.ToggleableState]).isEqualTo(ToggleableState.Off)
            check(swap.config[SemanticsActions.RequestFocus].action!!.invoke())
            draw()
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            draw()
            assertThat(store.load().groups.first().autoSwap).isFalse()
            screenshot(scene, "windows-folder-switch-pressed")
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            draw()
            assertThat(tag("library_folder_swap").config[SemanticsProperties.ToggleableState])
                .isEqualTo(ToggleableState.On)
            screenshot(scene, "windows-folder-switch-enabled")
            assertThat(store.load().groups.first().autoSwap).isTrue()
            assertThat(store.load().groups.last().autoSwap).isFalse()
            click(scene, "Правила папки")
            folder()
            click(scene, "Экспортировать папку")
            folder()
            click(scene, "Добавить конфиг сюда")
            assertThat(events).containsExactly("rules/base", "export/base", "add/base").inOrder()
            folder()
            click(scene, "↓ Ниже")
            assertThat(store.load().groups.first().id).isEqualTo("test")
            folder()
            click(scene, "↑ Выше")
            assertThat(store.load().groups.first().id).isEqualTo("base")
            folder()
            click(scene, "Переименовать")
            fun rename(name: String) {
                check(tag("library_rename_input").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(name)))
                draw()
            }
            rename("Тест\u0007")
            screenshot(scene, "windows-folder-name-invalid-150")
            assertThat(awaitNode(scene, "Сохранить") { "Сохранить" in texts(it) }.config.contains(SemanticsProperties.Disabled)).isTrue()
            rename("  Дом  ")
            click(scene, "Сохранить")
            assertThat(store.load().groups.first().name).isEqualTo("Дом")
            folder()
            activate("library_folder_delete")
            screenshot(scene, "windows-folder-delete-150")
            val cancel = awaitNode(scene, "Отмена") { "Отмена" in texts(it) && it.config.contains(SemanticsActions.RequestFocus) }
            check(cancel.config[SemanticsActions.RequestFocus].action!!.invoke())
            draw()
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            draw()
            assertThat(store.load().groups.first().name).isEqualTo("Дом")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "library_confirm_delete" }).isFalse()
            activate("library_manage_de")
            click(scene, "Переместить")
            activate("destination_folder_test")
            screenshot(scene, "windows-move-selected-150")
            click(scene, "Переместить")
            assertThat(store.load().profiles.first { it.id == "de" }.groupId).isEqualTo("test")
            // The next physical click cannot land on a folder until the modal has gone
            // and the UI has consumed the change from the controller.
            awaitNode(scene, "moved cassette") { configCount(1) in texts(it) }
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "library_destinations" }).isFalse()
            folder()
            activate("library_folder_delete")
            activate("library_confirm_delete")
            assertThat(store.load().groups.map { it.id }).containsExactly("test")
            screenshot(scene, "windows-folder-undo-150")
            activate("undo_delete")
            assertThat(store.load().groups.map { it.id }).containsExactly("base", "test").inOrder()
            assertThat(store.load().profiles.first { it.id == "nl" }.groupId).isEqualTo("base")
            assertThat(store.load().profiles.first { it.id == "de" }.groupId).isEqualTo("test")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun damagedLibraryCanInspectProtectionWithoutActivatingTheApplication() {
        var admin by mutableStateOf(false)
        var calls = 0
        var restored = false
        val initial = GuardReading(
            true,
            ProtectionReport(
                ProtectionState.ACTIVE, 4, null
            )
        )
        val off = GuardReading(
            false,
            ProtectionReport(
                ProtectionState.OFF, 0, null
            )
        )
        val scene = ImageComposeScene(552, 554, Density(1f, 1.3f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopLibraryRecovery(
                    LibraryAccess.Damaged, { error("No automatic restore") }, {},
                    { error("No automatic restore") }, protection = { close ->
                        LibraryProtectionDialog(admin, { if (restored) off else initial }, { approved ->
                            check(approved == initial)
                            calls++
                            if (calls == 1) error("Отказ службы")
                            restored = true
                        }, close)
                    }
                )
            }
        }
        fun tag(name: String) = awaitNode(scene, name) { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        try {
            tag("library_guard")
            screenshot(scene, "windows-library-damaged-protection")
            click(scene, "Проверить защиту Windows")
            tag("recovery_guard_status")
            tag("recovery_guard_permissions")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Снять защиту…")
            screenshot(scene, "windows-library-guard-inspect")
            click(scene, "Закрыть")
            admin = true
            click(scene, "Проверить защиту Windows")
            tag("recovery_guard_restore")
            click(scene, "Проверить")
            tag("recovery_guard_restore")
            click(scene, "Снять защиту…")
            screenshot(scene, "windows-library-guard-confirm")
            click(scene, "Отмена")
            assertThat(calls).isEqualTo(0)
            click(scene, "Снять защиту…")
            click(scene, "Снять защиту")
            tag("recovery_guard_problem")
            tag("recovery_guard_restore")
            screenshot(scene, "windows-library-guard-error")
            click(scene, "Снять защиту…")
            click(scene, "Снять защиту")
            awaitNode(scene, "off") { texts(it).any { value -> "Защита Windows выключена" in value } }
            screenshot(scene, "windows-library-guard-recovered")
            assertThat(calls).isEqualTo(2)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Снять защиту…")
            click(scene, "Закрыть")
            tag("library_guard")
        } finally {
            scene.close()
        }
    }

    @Test fun recoveryNeedsAnExplicitFreshChoiceAndNeverShowsSecrets() {
        val dir = Files.createTempDirectory("lernet-store-confirm")
        val store = DesktopStore(dir)
        val file = Files.writeString(dir.resolve("state.json"), "{not-readable")
        val copy = dir.resolve("state.json.bak")
        val stage = mutableStateOf(store.inspect())
        var folderAttempts = 0
        val scene = ImageComposeScene(544, 588, Density(1f)) {
            InstrumentAppearance(125, true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    if (stage.value is LibraryAccess.Open) {
                        Text("Готово")
                    } else {
                        DesktopLibraryRecovery(stage.value, store::inspect, {
                            folderAttempts++
                            error("no file manager")
                        }, { stage.value = it })
                    }
                }
            }
        }
        try {
            click(scene, "Открыть папку LerNET")
            awaitNode(scene, "denied") { texts(it).any { value -> "Проверьте права доступа" in value } }
            screenshot(scene, "windows-library-damaged-125")
            assertThat(folderAttempts).isEqualTo(1)
            Files.writeString(copy, """{"proxyPassword":"SECRET","mode":"PROXY","autostart":false}""")
            click(scene, "Повторить")
            awaitNode(scene, "offer") { "Есть резервная копия" in texts(it) }
            screenshot(scene, "windows-library-previous-125")
            assertThat(nodes(scene).flatMap(::texts).none { it.contains("SECRET") }).isTrue()
            Files.writeString(copy, """{"mode":"PROXY","autostart":false,"tunMtu":1420}""")
            click(scene, "Восстановить копию")
            awaitNode(scene, "changed") { "Копия изменилась" in texts(it) }
            assertThat(Files.readString(file)).isEqualTo("{not-readable")
            click(scene, "Перечитать исходный файл")
            awaitNode(scene, "new offer") { "Есть резервная копия" in texts(it) }
            click(scene, "Восстановить копию")
            awaitNode(scene, "ready") { "Готово" in texts(it) }
            assertThat((stage.value as LibraryAccess.Open).saved.tunMtu).isEqualTo(1420)
        } finally {
            scene.close()
        }
    }

    @Test
    fun routePickerFindsTheOwningFolderKeepsAnEditingDraftAndSeparatesPersonalRules() {
        val store = DesktopStore(Files.createTempDirectory("lernet-route-directory"))
        val profiles = (1..150).map { number ->
            val exit = StoredOutbound(
                "exit-$number", "proxy", "socks",
                """{"type":"socks","server":"127.0.0.1","server_port":10028}"""
            )
            StoredProfile(
                "item$number", "Кассета $number", "JSON_PASTE", listOf(exit), exit.id, groupId = "work",
                subscriptionUrl = if (number == 1) "https://provider.invalid/only-for-test" else null
            )
        }
        val source = "grp_source"
        val target = "grp_work"
        val original = StoredRule("original", source, sortIndex = 0, title = "Иначе")
        val edited = original.copy(title = "После правки")
        store.save(
            StoredState(
                groups = listOf(
                    StoredGroup("work", "Архив"),
                    StoredGroup("source", "Лаборатория"), StoredGroup("other", "Архив")
                ),
                profiles = profiles, selectedProfileId = profiles.first().id, rules = listOf(original)
            )
        )
        val ctrl = DesktopController(store)
        ctrl.keepRuleDraft(source, ctrl.routeDraft(source).copy(rules = listOf(edited)))
        var shown: Triple<String?, Int, Boolean>? = null
        val scene = ImageComposeScene(808, 560, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                val state by ctrl.state.collectAsState()
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(125, true) {
                        Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                            DesktopRoutes(state.saved, ctrl, source) { label, count, draft -> shown = Triple(label, count, draft) }
                        }
                    }
                }
            }
        }
        fun node(tag: String) = awaitNode(scene, tag) { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun tap(tag: String) {
            assertThat(node(tag).config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            scene.render(nextFrame()).close()
        }
        fun query(value: String) {
            assertThat(node("routes_owner_search").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value))).isTrue()
        }
        try {
            node("routes_save")
            assertThat(shown).isEqualTo(Triple("Папка · Лаборатория", 1, true))
            tap("routes_owner")
            query("кассета 150")
            awaitNode(scene, "last") { "В папке · Кассета 150" in texts(it) }
            screenshot(scene, "windows-routes-owner-150")
            tap("routes_owner:$target")
            tap("routes_stay")
            assertThat(ctrl.routeDraft(source).dirty).isTrue()
            tap("routes_owner")
            tap("routes_owner:$target")
            screenshot(scene, "windows-routes-save-owner")
            tap("routes_save_and_leave")
            assertThat(store.load().rules.single { it.profileId == source }).isEqualTo(edited)
            assertThat(ctrl.routeDraft(source).dirty).isFalse()
            node("routes_owner")
            assertThat(shown?.first).isEqualTo("Папка · Архив · №1")
            tap("routes_owner")
            tap("routes_personal:$target")
            node("routes_owner:item2")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "routes_owner:item1" }).isFalse()
            query("Кассета 150")
            screenshot(scene, "windows-routes-personal")
            tap("routes_owner:item150")
            awaitNode(scene, "dormant") { texts(it).any { s -> "Личные правила заработают" in s } }
            screenshot(scene, "windows-routes-dormant")
            assertThat(shown?.first).isEqualTo("Конфиг · Кассета 150")
            assertThat(ctrl.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(store.load().selectedProfileId).isEqualTo(profiles.first().id)
            val personal = ctrl.routeDraft("item150")
            val pending = personal.copy(rules = listOf(StoredRule("draft", "item150", sortIndex = 0)))
            ctrl.setGroup("item150", null)
            assertThat(ctrl.commitRuleDraft("item150", pending)).isFalse()
            assertThat(store.load().rules.none { it.id == "draft" }).isTrue()
        } finally {
            scene.close()
            ctrl.close()
        }
    }

    @Test
    fun routePreviewUsesTheSelectedMemberAndTheStandaloneContextForPersonalRules() {
        val exit = StoredOutbound(
            "first", "proxy", "socks",
            """{"type":"socks","server":"127.0.0.1","server_port":10028}"""
        )
        val first = StoredProfile("first", "Работа", "JSON_PASTE", listOf(exit), exit.id, groupId = "base")
        val second = first.copy(id = "second", name = "Пустая кассета", outbounds = emptyList())
        val saved = StoredState(
            profiles = listOf(first, second), selectedProfileId = second.id,
            groups = listOf(StoredGroup("base", "Папка"))
        )
        val ctrl = DesktopController(DesktopStore(Files.createTempDirectory("lernet-route-validation")))
        try {
            val rules = listOf(StoredRule("fallthrough", "grp_base", sortIndex = 0))
            assertThat(ctrl.routePreview(saved, "grp_base", rules)).contains("Пустая кассета")
            assertThat(ctrl.routePreview(saved.copy(selectedProfileId = first.id), "grp_base", rules)).isNull()
            val invalid = listOf(
                StoredRule("site", first.id, sortIndex = 0, cidrs = listOf("127.0.0.1/99")),
                StoredRule("else", first.id, sortIndex = 1)
            )
            assertThat(ctrl.routePreview(saved.copy(rules = rules), first.id, invalid)).isNotNull()
        } finally {
            ctrl.close()
        }
    }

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
                ui, controller, if (expert) "Своя схема работает" else "LerNET · Отключено",
                expert, if (expert) EdgeLink.HEALTHY else EdgeLink.INACTIVE, switch, { closed++ }, { exits++ }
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

    @Test fun aLongFolderHeadingNeverHidesTheSaveButtonInAShortWindow() {
        val folder = "Семейная папка. Связь между городами и разными площадками. ".repeat(5).trim()
        val members = listOf("a" to "Первый", "b" to "Второй")
        val preset = FolderConnection(boost = FolderBoost(enabled = true))
        var changes = 0
        val scene = ImageComposeScene(480, 268, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        folder, members, preset, true, "family", initialPage = FolderPage.BOOST, close = {},
                    ) { _, _ -> changes++ }
                }
            }
        }
        try {
            screenshot(scene, "windows-boost-long-heading-150")
            val heading = awaitNode(scene, "Название папки") {
                "Boost · $folder" in texts(it) && it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
            }
            val layouts = mutableListOf<TextLayoutResult>()
            heading.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            assertThat(heading.boundsInRoot.height).isWithin(1f).of(layouts.single().getLineBottom(1))
            fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            val save = tag("folder-boost-save")
            assertThat(save.boundsInRoot.height).isAtLeast(32f)
            assertThat(tag("folder-boost-toggle").boundsInRoot.height).isAtLeast(30f)
            assertThat(save.config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            assertThat(changes).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    private inner class PlateMouse(val scene: ImageComposeScene, val x: Float) {
        fun pointer(event: PointerEventType, y: Float, primary: Boolean) {
            scene.sendPointerEvent(
                event, Offset(x, y), timeMillis = frameTime / 1_000_000L,
                buttons = PointerButtons(isPrimaryPressed = primary),
            )
            Snapshot.sendApplyNotifications()
            scene.render(nextFrame()).close()
        }
        fun drag(from: Float, to: Float) {
            pointer(PointerEventType.Move, from, false)
            pointer(PointerEventType.Press, from, true)
            repeat(10) { pointer(PointerEventType.Move, from + (to - from) * (it + 1) / 10f, true) }
            pointer(PointerEventType.Release, to, false)
        }
    }

    @Test fun lazyPickerGripReachesEveryEndWithVariableRowsWithoutChangingTheChoice() {
        val choices = (1..175).map { i ->
            "id$i" to when {
                i == 175 -> "Последняя площадка"
                i % 7 == 0 -> "$i · Городская линия с дополнительным выходом в соседнем районе"
                else -> "Площадка $i"
            }
        }
        var chosen: String? = null
        var dismissed = 0
        var revision by mutableStateOf(0)
        var picked = 0
        val scene = ImageComposeScene(438, 498, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    key(revision) {
                        ChoiceSheet("Площадка", choices, { dismissed++ }, chosen = "id1") {
                            chosen = it
                            picked++
                        }
                    }
                }
            }
        }
        try {
            fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            val list = tag("choice_list")
            val bounds = list.boundsInRoot
            val top = bounds.top + 11f
            val bottom = bounds.bottom - 11f
            val mouse = PlateMouse(scene, bounds.right + 7f)
            screenshot(scene, "windows-choice-first-150")
            mouse.pointer(PointerEventType.Press, top, true)
            mouse.pointer(PointerEventType.Move, bounds.center.y, true)
            fun visible() = nodes(scene).mapNotNull { item ->
                item.config.getOrNull(SemanticsProperties.TestTag)?.takeIf {
                    it.startsWith("choice:id") && item.boundsInRoot.height >= 8f
                }?.removePrefix("choice:id")?.toInt()
            }
            assertThat(visible().first()).isIn(60..112)
            mouse.pointer(PointerEventType.Move, bottom, true)
            mouse.pointer(PointerEventType.Release, bottom, false)
            assertThat(visible().last()).isEqualTo(175)
            screenshot(scene, "windows-choice-last-150")
            mouse.drag(bottom, top)
            assertThat(visible().first()).isEqualTo(1)
            mouse.pointer(PointerEventType.Press, bottom, true)
            mouse.pointer(PointerEventType.Release, bottom, false)
            assertThat(visible().first()).isIn(2..7)
            assertThat(chosen).isNull()
            val search = tag("choice_search")
            val original = search.boundsInWindow.top
            search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("последняя"))
            assertThat(tag("choice:id175").boundsInRoot.height).isAtLeast(32f)
            screenshot(scene, "windows-choice-one-150")
            assertThat(tag("choice_search").boundsInWindow.top).isWithin(1f).of(original)
            mouse.drag(top, bottom)
            assertThat(chosen).isNull()
            click(scene, "Последняя площадка")
            assertThat(chosen).isEqualTo("id175")
            assertThat(dismissed).isEqualTo(0)
            fun pressOutside() {
                val outside = PlateMouse(scene, bounds.center.x)
                outside.pointer(PointerEventType.Press, bottom, true)
                outside.pointer(PointerEventType.Release, bottom, false)
            }
            // The chosen sheet can still be on screen for a frame. It has already returned its one decision.
            pressOutside()
            assertThat(dismissed).isEqualTo(0)
            revision++
            val fresh = tag("choice_search")
            fresh.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("последняя"))
            assertThat(tag("choice:id175").boundsInRoot.height).isAtLeast(32f)
            pressOutside()
            assertThat(dismissed).isEqualTo(1)
            pressOutside()
            assertThat(dismissed).isEqualTo(1)
            assertThat(picked).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    private fun exerciseScheduleScroll(scene: ImageComposeScene, toggle: SemanticsNode) {
        val scroll = nodes(scene).last { SemanticsProperties.VerticalScrollAxisRange in it.config }
        val range = scroll.config[SemanticsProperties.VerticalScrollAxisRange]
        val bounds = scroll.boundsInRoot
        val x = toggle.boundsInRoot.right + 7f
        val mouse = PlateMouse(scene, x)
        val top = bounds.top + 13f
        val bottom = bounds.bottom - 13f
        assertThat(range.maxValue()).isGreaterThan(30f)
        assertThat(range.value()).isEqualTo(0f)
        mouse.drag(top, bottom)
        assertThat(range.value()).isWithin(1f).of(range.maxValue())
        val last = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "subscription_hours_168" }
        assertThat(last.boundsInRoot.height).isAtLeast(32f)
        screenshot(scene, "windows-subscription-week-150")
        mouse.drag(bottom, top)
        assertThat(range.value()).isWithin(1f).of(0f)
        mouse.pointer(PointerEventType.Press, bottom, true)
        mouse.pointer(PointerEventType.Release, bottom, false)
        assertThat(range.value()).isGreaterThan(0f)
        assertThat(range.value()).isAtMost(bounds.height + 1f)
        mouse.pointer(PointerEventType.Press, top, true)
        mouse.pointer(PointerEventType.Release, top, false)
        assertThat(range.value()).isWithin(1f).of(0f)
    }

    @Test fun subscriptionConnectionRequirementAndScheduleAreSavedIndependently() {
        val url = "https://sub.example/PRIVATE"
        var record = SubscriptionEntry(url, lastSuccessMs = 1, intervalHours = 6)
        var requests = 0
        val scene = ImageComposeScene(442, 530, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    SubscriptionDetails(
                        "Среда", url, 2, { record }, { requests++ },
                        schedule = { _, hours -> record.copy(localHours = hours).also { record = it } },
                        waitForConnection = { _, value -> record.copy(waitForLerNet = value).also { record = it } },
                        close = {},
                    )
                }
            }
        }
        try {
            fun tag(key: String) = awaitNode(scene, key) {
                it.config.getOrNull(SemanticsProperties.TestTag) == key && !it.config.contains(SemanticsProperties.Disabled)
            }
            fun press(id: String) = check(tag(id).config[SemanticsActions.OnClick].action!!.invoke())
            press("subscription_schedule")
            tag("subscription_wait_connection")
            screenshot(scene, "windows-subscription-path-choice-150")
            exerciseScheduleScroll(scene, tag("subscription_wait_connection"))
            assertThat(record.waitForLerNet).isFalse()
            assertThat(record.localHours).isNull()
            assertThat(requests).isEqualTo(0)
            press("subscription_wait_connection")
            tag("subscription_path_status")
            assertThat(record.waitForLerNet).isTrue()
            assertThat(nodes(scene).flatMap(::texts).joinToString()).doesNotContain("PRIVATE")
            press("subscription_schedule")
            tag("subscription_wait_connection")
            screenshot(scene, "windows-subscription-path-on-150")
            press("subscription_hours_0")
            awaitNode(scene, "manual") { texts(it).any { value -> "Папка останется" in value } }
            assertThat(record.localHours).isEqualTo(0)
            assertThat(record.waitForLerNet).isTrue()
            assertThat(requests).isEqualTo(0)
            press("subscription_refresh")
            assertThat(requests).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    private fun click(scene: ImageComposeScene, title: String) {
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

    private fun awaitNode(scene: ImageComposeScene, description: String, matches: (SemanticsNode) -> Boolean): SemanticsNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            Snapshot.sendApplyNotifications()
            scene.render(nextFrame()).close()
            nodes(scene).firstOrNull(matches)?.let { return it }
            Thread.sleep(10)
        } while (System.nanoTime() < deadline)
        throw AssertionError("Missing $description. Visible: ${nodes(scene).flatMap(::texts)}")
    }

    private fun screenshot(scene: ImageComposeScene, name: String) {
        repeat(4) { scene.render(nextFrame()).close() }
        scene.render(nextFrame()).use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }

    private fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
    }

    private fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
}
