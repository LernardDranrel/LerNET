package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.PatchBayDialog
import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertBranchRenderTest : ExpertRenderFixture() {
    private inner class BoardOwner {
        val folders = listOf(ExpertFolder("news", "Редакция", members = listOf("link")))
        val profiles = listOf(ExpertProfile("link", "Амстердам", "news", "SOCKS")) +
            (1..8).map { ExpertProfile("extra$it", "Резерв $it", null, "SOCKS") }
        val folder = PolicyScope.Folder("news")
        val profile = PolicyScope.Profile("link")
        val policy = NetworkPolicy(
            device = PolicyTree(PolicyScope.Device, listOf(branchForWindow("office", "Служебное", 1))),
            trees = listOf(
                PolicyTree(
                    folder, listOf(branchForWindow("chat", "Чаты", 1)),
                    defaultTarget = PolicyTarget.CurrentExit
                )
            ),
        )
        var state by mutableStateOf(ExpertUiState(policy, profiles = profiles, folders = folders))
        val writes = mutableListOf<ExpertIntent.EditPolicy>()
        val scene = expertScene(1000, 780, 1.15f) {
            ExpertRoutes(state, { intent ->
                when (intent) {
                    is ExpertIntent.SelectScope -> state = state.copy(selectedScope = intent.scope)
                    is ExpertIntent.EditPolicy -> writes += intent
                    else -> error("Unexpected $intent")
                }
            }, Modifier.fillMaxSize())
        }

        fun menu(text: String) {
            pressTag(scene, "branch-workspace-menu")
            click(scene, text)
        }
        fun accept(): NetworkPolicy {
            val write = writes.single()
            assertThat(write.base).isEqualTo(state.draft)
            state = state.copy(draft = write.policy, editReceipt = ExpertEditReceipt(requireNotNull(write.requestId), null))
            render(scene)
            writes.clear()
            return state.draft
        }

        private fun editFolder() {
            render(scene)
            menu("Перенос схемы…")
            pressTag(scene, "scheme-copy")
            enterText(scene, "scheme_search", "Редакция")
            screenshot(scene, "windows-expert-scheme-source")
            click(scene, "Папка · Редакция")
            val deadline = System.nanoTime() + 5_000_000_000L
            while (nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "scheme_cancel" } &&
                System.nanoTime() < deadline
            ) {
                render(scene)
            }
            byTag(scene, "scheme_comparison")
            screenshot(scene, "windows-expert-scheme-changes")
            pressTag(scene, "scheme_cancel")
            pressTag(scene, "scheme_back")
            pressTag(scene, "scheme_back")
            assertThat(writes).isEmpty()
            pressTag(scene, "expert_schema_scope")
            enterText(scene, "expert_scope_search", "Редакция")
            screenshot(scene, "windows-expert-scope-search")
            pressTag(scene, "expert_scope_folder_news")
            assertThat(state.selectedScope).isEqualTo(folder)
            menu("Политика папки")
            pressTag(scene, "expert_folder_strategy")
            pressTag(scene, "expert_folder_strategy:1")
            pressTag(scene, "expert_folder_preferred_pick")
            pressTag(scene, "expert_folder_preferred_pick:1")
            screenshot(scene, "windows-expert-board-folder")
            pressTag(scene, "route-modal-save")
            val settings = accept().folderPolicies.single()
            assertThat(settings.folderId).isEqualTo("news")
            assertThat(settings.preferredProfileId).isEqualTo("link")
            assertThat(settings.selection).isEqualTo(FolderSelection.STABLE)
        }

        private fun editProfile() {
            pressTag(scene, "expert_schema_scope")
            pressTag(scene, "expert_scope_profile_link")
            assertThat(state.selectedScope).isEqualTo(profile)
            val owner = byTag(scene, "expert_schema_scope")
            assertThat(texts(owner)).contains("Конфиг · Амстердам  /  Редакция")
            val layout = mutableListOf<TextLayoutResult>()
            assertThat(checkNotNull(owner.config[SemanticsActions.GetTextLayoutResult].action).invoke(layout)).isTrue()
            assertThat(layout.single().hasVisualOverflow).isFalse()
            assertThat(owner.boundsInRoot.width).isAtMost(224f)
            screenshot(scene, "windows-expert-owner-title")
            menu("Холодный старт")
            pressTag(scene, "exit_cold")
            pressTag(scene, "exit_idle_7200")
            pressTag(scene, "exit_limits")
            screenshot(scene, "windows-expert-board-limits")
            pressTag(scene, "route-modal-save")
            val start = accept().profilePolicies.single()
            assertThat(start.profileId).isEqualTo("link")
            assertThat(start.lifecycle.coldStart).isTrue()
            assertThat(start.lifecycle.idleTimeoutMs).isEqualTo(7_200_000L)
            menu("Новый канал")
            enterText(scene, "expert_channel_name", "Репортаж")
            pressTag(scene, "route-modal-save")
            val channel = accept().channels.single()
            assertThat(channel.owner).isEqualTo(profile)
            assertThat(channel.target).isEqualTo(PolicyTarget.CurrentExit)
            assertThat(state.draft.device).isEqualTo(policy.device)
            assertThat(state.saved).isEqualTo(policy)
        }

        fun verify() {
            try {
                editFolder()
                editProfile()
            } finally {
                scene.close()
            }
        }
    }

    @Test fun targetEditorChangesAChildTreeAndBlocksDirectFallbackInProtectedBranches() {
        val scope = PolicyScope.Profile("berlin")
        val folder = PolicyScope.Folder("media")
        val state = ExpertUiState(
            NetworkPolicy(), profiles = listOf(ExpertProfile("berlin", "Студия", "media")),
            folders = listOf(ExpertFolder("media", "Редакция"))
        )
        var target by mutableStateOf<PolicyTarget>(PolicyTarget.Profile("berlin", routeScope = scope))
        var guarded by mutableStateOf(false)
        val scene = expertScene(552, 728, 1.25f) {
            Column(
                Modifier.padding(12.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                ExpertTargetEditor(target, PolicyScope.Device, state, guarded) { target = it }
            }
        }
        try {
            render(scene)
            pressTag(scene, "expert_subtree")
            screenshot(scene, "windows-expert-target-trees")
            pressTag(scene, "expert_subtree:2")
            assertThat((target as PolicyTarget.Profile).routeScope).isEqualTo(folder)
            pressTag(scene, "expert_fallback")
            pressTag(scene, "expert_fallback:1")
            val direct = UnavailableFallback.DIRECT
            assertThat((target as PolicyTarget.Profile).fallback).isEqualTo(direct)
            pressTag(scene, "expert_subtree_clear")
            assertThat((target as PolicyTarget.Profile).routeScope).isNull()
            assertThat((target as PolicyTarget.Profile).fallback).isEqualTo(direct)
            guarded = true
            render(scene)
            screenshot(scene, "windows-expert-target-guard")
            pressTag(scene, "expert_fallback_fix")
            assertThat((target as PolicyTarget.Profile).fallback).isEqualTo(UnavailableFallback.BLOCK)
            pressTag(scene, "expert_target")
            assertThat(byTag(scene, "patch_port:0").config.contains(SemanticsProperties.Disabled)).isTrue()
            screenshot(scene, "windows-expert-target-patch")
            pressTag(scene, "patch_port:2")
            assertThat((target as PolicyTarget.Folder).id).isEqualTo("media")
            val old = (target as PolicyTarget.Folder).routeScope
            pressTag(scene, "expert_subtree_folder")
            assertThat((target as PolicyTarget.Folder).routeScope == null).isEqualTo(old != null)
        } finally {
            scene.close()
        }
    }

    @Test fun aShortPatchPanelShowsItsLastConnectionAndRespondsToRealMouseDrag() {
        val choices = (1..180).map { it to "Резерв $it" }
        val picks = mutableListOf<Int>()
        val scene = expertScene(720, 320, 1.5f) {
            PatchBayDialog("Куда направить", choices, 180, { it != 7 }, {}) { picks += it }
        }
        try {
            render(scene)
            screenshot(scene, "windows-patch-short-last")
            assertThat(byTag(scene, "patch_port:179").boundsInRoot.height).isGreaterThan(32f)
            assertThat(byTag(scene, "patch_selected").boundsInRoot.height).isAtLeast(44f)
            enterText(scene, "patch_query", "Резерв 7")
            assertThat(byTag(scene, "patch_port:6").config.contains(SemanticsProperties.Disabled)).isTrue()
            screenshot(scene, "windows-patch-short-filtered")
            pressTag(scene, "patch_selected")
            assertThat(byTag(scene, "patch_port:179").boundsInRoot.height).isGreaterThan(32f)
            enterText(scene, "patch_query", "Резерв 143")
            var time = 0L
            fun point(at: Offset, event: PointerEventType) {
                val down = event != PointerEventType.Release
                scene.sendPointerEvent(
                    event, at, timeMillis = time, type = PointerType.Mouse,
                    buttons = PointerButtons(isPrimaryPressed = down)
                )
                repeat(3) {
                    time += 17
                    scene.render(time * 1_000_000L).close()
                }
            }
            val cable = byTag(scene, "patch_cable").boundsInWindow
            val socket = byTag(scene, "patch_port:142").boundsInWindow
            val start = Offset(cable.left + 4f, cable.bottom - 4f)
            val end = Offset(socket.left + 4f, socket.top + 6f)
            point(start, PointerEventType.Press)
            point((start + end) / 2f, PointerEventType.Move)
            point(end, PointerEventType.Move)
            assertThat(picks).isEmpty()
            screenshot(scene, "windows-patch-short-held")
            point(end, PointerEventType.Release)
            assertThat(picks).containsExactly(143)
        } finally {
            scene.close()
        }
    }

    @Test fun boardMenuEditsTheDisplayedOwnerAndCancelsASchemeCopyAfterComparison() {
        BoardOwner().verify()
    }

    @Test fun enteringAChildTreeOrBypassingItPreservesTheRuleFallback() {
        val profiles = listOf(ExpertProfile("local", "Прага", "f"))
        val folder = PolicyScope.Folder("f")
        val state = ExpertUiState(NetworkPolicy(), profiles = profiles, folders = listOf(ExpertFolder("f", "Офис")))
        var target by mutableStateOf<PolicyTarget>(PolicyTarget.Profile("local"))
        val scene = expertScene(580, 650, 1.25f) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                ExpertTargetEditor(target, PolicyScope.Device, state, false) { target = it }
            }
        }
        try {
            render(scene)
            pressTag(scene, "expert_subtree")
            screenshot(scene, "windows-expert-child-scopes")
            pressTag(scene, "expert_subtree:2")
            assertThat(target).isEqualTo(PolicyTarget.Profile("local", folder))
            pressTag(scene, "expert_fallback")
            pressTag(scene, "expert_fallback:1")
            pressTag(scene, "expert_subtree")
            pressTag(scene, "expert_subtree:0")
            val direct = UnavailableFallback.DIRECT
            assertThat(target).isEqualTo(PolicyTarget.Profile("local", null, direct))
            target = PolicyTarget.Folder("f")
            render(scene)
            pressTag(scene, "expert_subtree_folder")
            pressTag(scene, "expert_fallback")
            pressTag(scene, "expert_fallback:1")
            screenshot(scene, "windows-expert-child-fallback")
            assertThat(target).isEqualTo(PolicyTarget.Folder("f", null, direct))
            pressTag(scene, "expert_subtree_folder")
            assertThat(target).isEqualTo(PolicyTarget.Folder("f", folder, direct))
        } finally {
            scene.close()
        }
    }

    @Test fun childSchemeNavigationReturnsToTheRuleAndNeverSelectsAMissingOwner() {
        val scope = PolicyScope.Profile("line")
        val first = branchForWindow("first", "Личные", 0)
        val source = branchForWindow("office", "Служебное", 1).copy(
            target = PolicyTarget.Profile("line", routeScope = scope)
        )
        val policy = NetworkPolicy(
            device = PolicyTree(PolicyScope.Device, listOf(first, source)),
            trees = listOf(PolicyTree(scope, listOf(branchForWindow("chat", "Чаты", 0)), defaultTarget = PolicyTarget.CurrentExit))
        )
        val profiles = listOf(ExpertProfile("line", "Офис", null, "SOCKS"))
        var state by mutableStateOf(ExpertUiState(policy, profiles = profiles, reducedMotion = true))
        val commands = mutableListOf<PolicyScope>()
        val scene = expertScene(1180, 900) {
            ExpertRoutes(state, { intent ->
                check(intent is ExpertIntent.SelectScope)
                commands += intent.scope
                state = state.copy(selectedScope = intent.scope)
            }, Modifier.fillMaxSize())
        }
        fun has(tag: String) = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        try {
            render(scene)
            assertThat(has("branch-scheme-open")).isFalse()
            pressTag(scene, "branch-list-open")
            click(scene, source.title)
            pressTag(scene, "branch-scheme-open")
            assertThat(state.selectedScope).isEqualTo(scope)
            assertThat(texts(byTag(scene, "expert_schema_scope")).joinToString()).contains("Офис")
            assertThat(has("branch-list-node:chat")).isTrue()
            screenshot(scene, "windows-expert-scheme-child")
            pressTag(scene, "branch-scheme-back")
            assertThat(state.selectedScope).isEqualTo(PolicyScope.Device)
            assertThat(has("branch-scheme-back")).isFalse()
            assertThat(has("branch-scheme-open")).isTrue()
            assertThat(byTag(scene, "branch-list-node:office").config[SemanticsProperties.Selected]).isTrue()
            screenshot(scene, "windows-expert-scheme-parent")
            state = state.copy(profiles = emptyList())
            render(scene)
            assertThat(has("branch-scheme-open")).isFalse()
            assertThat(state.draft).isEqualTo(policy)
            assertThat(commands).containsExactly(scope, PolicyScope.Device).inOrder()
        } finally {
            scene.close()
        }
    }

    @Test fun narrowBoardPreservesManualPlacementWhileChangingScaleOrSwitchingToTheList() {
        val work = branchForWindow("work", "Работа", 1)
        val tree = PolicyTree(
            PolicyScope.Device, listOf(work),
            positions = mapOf(
                PolicyCanvasKeys.node(work.id) to PolicyCanvasPoint(100f, 160f)
            )
        )
        val state = ExpertUiState(NetworkPolicy(device = tree))
        val commands = mutableListOf<ExpertIntent>()
        val scene = expertScene(710, 670, 1.15f) {
            ExpertRoutes(state, { commands += it }, Modifier.fillMaxSize())
        }
        try {
            fun menu(text: String) {
                pressTag(scene, "branch-workspace-menu")
                click(scene, text)
            }
            fun camera(tag: String) {
                menu("Масштаб и положение")
                pressTag(scene, tag)
            }
            fun zoom() = texts(byTag(scene, "branch-map-fit")).single { it.endsWith("%") }.dropLast(1).toInt()
            render(scene)
            pressTag(scene, "branch-map-fit")
            val initial = zoom()
            camera("branch-map-zoom-in")
            assertThat(zoom()).isGreaterThan(initial)
            camera("branch-map-zoom-out")
            assertThat(abs(zoom() - initial)).isAtMost(1)
            camera("branch-map-arrange")
            assertThat(texts(byTag(scene, "board_align_count"))).contains("Закреплено вручную · 1")
            screenshot(scene, "windows-expert-align")
            pressTag(scene, "board_align_cancel")
            menu("Свойства")
            screenshot(scene, "windows-expert-narrow-inspector")
            assertThat(byTag(scene, "panel_close").boundsInRoot.right).isAtMost(710f)
            pressTag(scene, "panel_close")
            pressTag(scene, "branch-list-open")
            menu("Выровнять схему")
            assertThat(commands).isEmpty()
            pressTag(scene, "board_align_confirm")
            assertThat(commands).containsExactly(ExpertIntent.UpdateLayout(PolicyScope.Device, clear = true))
        } finally {
            scene.close()
        }
    }

    @Test fun searchForConditionsThenCombineNetworkWithExcludedPortAndAnotherTransport() {
        val rule = branchForWindow("work", "Работа", 1)
        val tree = PolicyTree(PolicyScope.Device, listOf(rule))
        val state = ExpertUiState(NetworkPolicy(device = tree))
        var saved: PolicyNode? = null
        val scene = expertScene(800, 700, 1.15f) {
            ExpertRuleEditor(rule, tree, state, {}, onSave = { saved = it })
        }
        try {
            fun add(part: String, kind: String) {
                pressTag(scene, "route_add_kind")
                enterText(scene, "choice_search", part)
                click(scene, kind)
            }
            render(scene)
            add("tcp", "TCP, UDP или ICMP")
            pressTag(scene, "route_network_tcp")
            pressTag(scene, "route_network_udp")
            add("порт", "Порт назначения")
            pressTag(scene, "route_value_add")
            pressTag(scene, "route_port_443")
            pressTag(scene, "route_exclude_true")
            screenshot(scene, "windows-rule-exclude-port")
            pressTag(scene, "route_value_accept")
            add("подключ", "Сеть подключения")
            pressTag(scene, "network_transport")
            click(scene, "Ethernet")
            pressTag(scene, "route-modal-save")
            val blocks = requireNotNull(saved).conditions.blocks
            assertThat(blocks.map { it.kind }).containsExactly(
                ConditionKind.DOMAIN, ConditionKind.NETWORK,
                ConditionKind.PORT, ConditionKind.CONNECTION_NETWORK
            ).inOrder()
            assertThat(blocks[1].values).containsExactly("tcp", "udp")
            assertThat(blocks[2].values).containsExactly("!443")
            assertThat(blocks.last().connection).isEqualTo(ConnectionNetworkSelector("ethernet"))
        } finally {
            scene.close()
        }
    }

    @Test fun listSelectionOnAnotherLaneBecomesVisibleWhenReturningToTheBoard() {
        val rules = (1..16).map { branchForWindow("r$it", "Видео $it", it) }
        val state = ExpertUiState(NetworkPolicy(device = PolicyTree(PolicyScope.Device, rules)))
        val scene = expertScene(1000, 960) { ExpertRoutes(state, { error("View must not edit policy") }, Modifier.fillMaxSize()) }
        try {
            render(scene)
            pressTag(scene, "branch-list-open")
            click(scene, "Видео 8")
            screenshot(scene, "windows-expert-list-selection")
            pressTag(scene, "branch-map-open")
            screenshot(scene, "windows-expert-map-selection")
            val viewport = byTag(scene, "expert-branch-map").boundsInRoot
            val selected = byTag(scene, "branch-map-node:r8").boundsInRoot
            assertThat(selected.width).isGreaterThan(100f)
            assertThat(selected.height).isGreaterThan(30f)
            assertThat(viewport.contains(selected.center)).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun deletingABranchRechecksTheDescendantsAndWaitsForAWrittenDraft() {
        val rules = listOf(
            branchForWindow("work", "Работа", 1), branchForWindow("mail", "Почта", 1, "work"),
            branchForWindow("music", "Аудио", 2)
        )
        val tree = PolicyTree(PolicyScope.Device, rules)
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(device = tree)))
        val events = mutableListOf<ExpertIntent>()
        val scene = expertScene(1060, 810) { ExpertRoutes(state, events::add, Modifier.fillMaxSize()) }
        try {
            render(scene)
            click(scene, "Действия ▾")
            screenshot(scene, "windows-expert-branch-actions")
            click(scene, "Удалить")
            screenshot(scene, "windows-expert-branch-removal")
            assertThat(byTag(scene, "expert_confirm").config.contains(SemanticsProperties.Disabled)).isFalse()
            val more = tree.copy(nodes = rules + branchForWindow("meeting", "Встречи", 2, "work"))
            state = state.copy(draft = state.draft.copy(device = more))
            render(scene)
            screenshot(scene, "windows-expert-branch-changed")
            assertThat(byTag(scene, "expert_confirm").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(byTag(scene, "expert_cancel").config.contains(SemanticsProperties.Disabled)).isFalse()
            pressTag(scene, "expert_cancel")
            assertThat(events).isEmpty()
            click(scene, "Действия ▾")
            click(scene, "Удалить")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("(2)") }).isTrue()
            pressTag(scene, "expert_confirm")
            val request = events.single() as ExpertIntent.EditPolicy
            assertThat(request.base).isEqualTo(state.draft)
            assertThat(request.policy.device.nodes.map { it.id }).contains("music")
            assertThat(request.policy.device.nodes.map { it.id }).containsNoneOf("work", "mail", "meeting")
            assertThat(byTag(scene, "expert_confirm").config.contains(SemanticsProperties.Disabled)).isTrue()
            state = state.copy(draft = request.policy, editReceipt = ExpertEditReceipt(requireNotNull(request.requestId), null))
            render(scene)
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_confirm" }).isTrue()
            assertThat(state.saved.device).isEqualTo(tree)
        } finally {
            scene.close()
        }
    }
}
