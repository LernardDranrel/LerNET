package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderRemoval
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.desktop.DesktopArchiveOffer
import app.lernet.desktop.DesktopModeTabs
import app.lernet.desktop.DesktopWorkspaceExport
import app.lernet.desktop.SceneThreadRule
import app.lernet.desktop.StoredGroup
import app.lernet.desktop.StoredOutbound
import app.lernet.desktop.StoredProfile
import app.lernet.desktop.StoredState
import app.lernet.desktop.WindowsGuardPreference
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.policy.ExpertFlowPath
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.FlowTransfer
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.engine.text.ExpertWords
import app.lernet.review.expertActionFixture
import app.lernet.review.recordFrame
import app.lernet.routing.BoardShift
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.ExpertTemplatePicker
import app.lernet.ui.controls.PatchBayDialog
import app.lernet.ui.controls.TemplateAction
import app.lernet.ui.controls.fitPcbCamera
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.Base64
import kotlin.math.abs
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule

/** Renders pure Compose content to an image; no Window, controller, VPN or adapter is instantiated. */
@OptIn(ExperimentalComposeUiApi::class)
class ExpertOffscreenTest {
    @get:Rule val sceneThread: TestRule = SceneThreadRule()

    @Test
    fun `deep path stays readable at entry and the explicit fit includes the last node`() {
        val rules = (1..60).map { level ->
            PolicyNode("r$level", parentId = if (level == 1) null else "r${level - 1}", title = "Уровень $level")
        }
        val branches = DesktopRuleBranches(PolicyTree(PolicyScope.Device, rules))
        assertThat(branches.path("r60").map { it.id }).containsExactlyElementsIn(rules.map { it.id }).inOrder()
        assertThat(branches.visible("r59", emptySet()).single().id).isEqualTo("r60")
        val size = Size(760f, 480f)
        val bounds = Rect(0f, 0f, 16800f, 62f)
        val first = Rect(0f, 0f, 216f, 62f)
        val last = first.translate(Offset(16584f, 0f))
        val entry = fitPcbCamera(bounds, last, size, 1f, fitHeight = false)
        assertThat(entry.scale).isAtLeast(.9f)
        val selected = entry.offset.x + last.center.x * entry.scale
        assertThat(selected).isAtLeast(0f)
        assertThat(selected).isAtMost(size.width)
        val whole = fitPcbCamera(bounds, null, size, 1f, fitHeight = true)
        assertThat(whole.offset.x + first.left * whole.scale).isAtLeast(0f)
        assertThat(whole.offset.x + last.right * whole.scale).isAtMost(size.width)
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun boardDragsNavigateOverPartsAndOnlyDeliberateMountingChangesTheDraft() {
        val domain = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("desk.example"))))
        val rules = (1..5).map { PolicyNode("n$it", sortIndex = it, title = "Ветка $it", conditions = domain) }
        var tree by mutableStateOf(PolicyTree(PolicyScope.Device, rules))
        var selected by mutableStateOf<String?>("n2")
        val changes = mutableListOf<BoardShift>()
        val scene = ImageComposeScene(780, 578, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RuleBranchMap(
                    tree, DesktopRuleBranches(tree), { "Напрямую" }, { null },
                    focusId = null, selectedId = selected, expanded = emptySet(), collapsedOrigin = false,
                    cameraRequest = 0, select = { selected = it?.id }, fold = {},
                    move = { key, point ->
                        check(key == "n2")
                        changes += requireNotNull(point.shift)
                        tree = tree.copy(positions = tree.positions + (key to point))
                    }, channels = emptyList(), selectedChannel = null, openChannel = {},
                    highlighted = emptySet(), packet = null, layoutEnabled = true, arrange = {},
                    selectionActions = { _, _ -> }, modifier = Modifier.fillMaxSize()
                )
            }
        }
        try {
            var time = 0L
            fun render() {
                repeat(3) {
                    time += 17
                    scene.render(time * 1_000_000L).close()
                }
            }
            fun control(tag: String) = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            fun press(tag: String) {
                control(tag).config[SemanticsActions.OnClick].action!!.invoke()
                render()
            }
            val key = "branch-map-node:n2"
            fun bounds() = control(key).boundsInRoot
            fun pointer(event: PointerEventType, at: Offset, type: PointerType) {
                val pressed = event == PointerEventType.Press || event == PointerEventType.Move
                scene.sendPointerEvent(
                    event, at, timeMillis = time, type = type,
                    buttons = PointerButtons(isPrimaryPressed = pressed)
                )
                render()
            }
            fun drag(type: PointerType, delta: Offset) {
                val start = bounds().center
                pointer(PointerEventType.Press, start, type)
                repeat(3) { pointer(PointerEventType.Move, start + delta * ((it + 1) / 3f), type) }
                val held = bounds()
                pointer(PointerEventType.Release, start + delta, type)
                assertThat(bounds().center.x).isWithin(1.1f).of(held.center.x)
            }
            render()
            val before = bounds()
            drag(PointerType.Mouse, Offset(-81f, 0f))
            assertThat(before.center.x - bounds().center.x).isGreaterThan(50f)
            press(key)
            val chosen = bounds()
            drag(PointerType.Touch, Offset(72f, 0f))
            assertThat(bounds().center.x - chosen.center.x).isGreaterThan(41f)
            assertThat(changes).isEmpty()
            val x = bounds().center.x
            scene.sendPointerEvent(PointerEventType.Scroll, bounds().center, scrollDelta = Offset(1f, 0f), timeMillis = time)
            render()
            assertThat(bounds().center.x).isWithin(1.1f).of(x - 52f)
            scene.sendPointerEvent(
                PointerEventType.Scroll, bounds().center, scrollDelta = Offset(0f, -1f), timeMillis = time,
                keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = true)
            )
            render()
            assertThat(bounds().center.x).isWithin(1.1f).of(x)
            assertThat(bounds().width).isWithin(.01f).of(before.width)
            scene.sendKeyEvent(KeyEvent(key = Key.DirectionRight, type = KeyEventType.KeyDown, isCtrlPressed = true))
            scene.sendKeyEvent(KeyEvent(key = Key.DirectionRight, type = KeyEventType.KeyUp, isCtrlPressed = true))
            render()
            assertThat(changes).containsExactly(BoardShift(8f, 0f))
            press("branch-map-actions")
            press("pcb-position-open")
            press("pcb-position-up")
            assertThat(changes.last()).isEqualTo(BoardShift(8f, -4f))
            screenshot(scene, "windows-board-mount")
            val armed = bounds()
            drag(PointerType.Touch, Offset(-78f, 0f))
            assertThat(armed.center.x - bounds().center.x).isGreaterThan(50f)
            assertThat(changes).hasSize(2)
            drag(PointerType.Mouse, Offset(42f, 0f))
            assertThat(changes).hasSize(3)
            assertThat(changes.last().x).isGreaterThan(40f)
            press("pcb-position-close")
            drag(PointerType.Mouse, Offset(-57f, 0f))
            assertThat(changes).hasSize(3)
        } finally {
            scene.close()
        }
    }

    @Test fun overviewAimsAndDragsAcrossTheWholeBoardWithoutChangingTheDraft() {
        val domain = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("office.example"))))
        val rules = (1..5).map { PolicyNode("n$it", sortIndex = it, title = "Ветка $it", conditions = domain) }
        val state = ExpertUiState(NetworkPolicy(device = PolicyTree(PolicyScope.Device, rules)), reducedMotion = true)
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1166, 724, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(state, intents::add, topChrome = { DesktopModeTabs(true, {}) })
            }
        }
        try {
            fun render() {
                repeat(3) { scene.render(0).close() }
            }
            fun control(tag: String) = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            fun positions() = nodes(scene).mapNotNull { item ->
                item.config.getOrNull(SemanticsProperties.TestTag)?.takeIf { it.startsWith("branch-map-node:") }
                    ?.let { it to item.boundsInRoot }
            }
            render()
            click(scene, "Схема")
            render()
            control("branch-map-fit").config[SemanticsActions.OnClick].action!!.invoke()
            render()
            val fit = positions()
            val overview = control("branch-map-overview")
            assertThat(overview.config.contains(SemanticsActions.RequestFocus)).isTrue()
            val box = overview.boundsInRoot
            fun point(at: Float) = Offset(box.left + box.width * at, box.center.y)
            val press = PointerButtons(isPrimaryPressed = true)
            scene.sendPointerEvent(PointerEventType.Move, point(.4f), timeMillis = 20)
            scene.sendPointerEvent(PointerEventType.Press, point(.4f), timeMillis = 30, buttons = press)
            scene.sendPointerEvent(PointerEventType.Move, point(.20f), timeMillis = 120, buttons = press)
            render()
            val held = positions()
            assertThat(held.maxOf { it.second.width }).isGreaterThan(fit.maxOf { it.second.width })
            screenshot(scene, "windows-overview-drag")
            scene.sendPointerEvent(PointerEventType.Move, point(.73f), timeMillis = 220, buttons = press)
            scene.sendPointerEvent(PointerEventType.Release, point(.73f), timeMillis = 270)
            render()
            assertThat(positions()).isNotEqualTo(held)
            screenshot(scene, "windows-overview-release")
            control("branch-map-overview").config[SemanticsActions.OnClick].action!!.invoke()
            render()
            assertThat(positions()).isEqualTo(fit)
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun `desktop PCB fits the branch tree and search opens the correct nested rule`() {
        val domains = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("office.example"))))
        val rules = listOf(
            PolicyNode("work", title = "Работа", conditions = domains),
            PolicyNode("in", parentId = "work", title = "Единый вход", conditions = domains),
            PolicyNode("foreign", sortIndex = 1, title = "Локальная сеть", conditions = domains),
            PolicyNode(
                "other", parentId = "foreign", title = "Единый вход",
                conditions = RuleConditions(
                    blocks = listOf(
                        ConditionBlock(ConditionKind.DOMAIN, listOf("portal.example", "sign-in.example"))
                    )
                )
            ),
        )
        val intents = mutableListOf<ExpertIntent>()
        val state = ExpertUiState(NetworkPolicy(device = PolicyTree(PolicyScope.Device, rules)), reducedMotion = true)
        val scene = ImageComposeScene(1166, 724, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(state, intents::add, topChrome = { DesktopModeTabs(true, {}) })
            }
        }
        try {
            repeat(3) { scene.render(0).close() }
            click(scene, "Схема")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert-branch-map" }).isTrue()
            repeat(3) { scene.render(0).close() }
            val fit = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-fit" }
            fit.config[SemanticsActions.OnClick].action!!.invoke()
            repeat(3) { scene.render(0).close() }
            val nodesBefore = nodes(scene)
            val root = nodesBefore.first { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-root" }
            val branch = nodesBefore.first {
                it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("branch-map-node:") &&
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { label -> label.startsWith("Работа.") }
            }
            branch.config[SemanticsActions.OnClick].action!!.invoke()
            repeat(3) { scene.render(0).close() }
            val fold = nodes(scene).first { "Свернуть · Работа" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            assertThat(branch.boundsInRoot.top).isGreaterThan(root.boundsInRoot.bottom)
            assertThat(fold.boundsInRoot.right).isAtMost(branch.boundsInRoot.right)
            assertThat(nodesBefore.any { "Единый вход" in texts(it) }).isTrue()
            fold.config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "map-collapsed")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-node:in" }).isTrue()
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-node:other" }).isTrue()
            nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-workspace-menu" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            repeat(3) { scene.render(0).close() }
            click(scene, "Найти правило")
            fun frames() = repeat(6) { scene.render(0).close() }
            fun send(key: Key, ctrl: Boolean = false) {
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown, isCtrlPressed = ctrl))
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp, isCtrlPressed = ctrl))
                frames()
            }
            fun search() = nodes(scene).single {
                "Найти правило" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                    it.config.getOrNull(SemanticsActions.SetText) != null
            }.also { assertThat(it.config.getOrNull(SemanticsProperties.Focused)).isTrue() }
            frames()
            fun closeButton() = nodes(scene).single {
                it.config.getOrNull(SemanticsProperties.TestTag) == "branch-search-close"
            }
            search()
            send(Key.Backspace)
            assertThat(intents).isEmpty()
            closeButton().config[SemanticsActions.OnClick].action!!.invoke()
            frames()
            send(Key.F, ctrl = true)
            search().config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("sign-in"))
            frames()
            val found = nodes(scene).single {
                it.config.getOrNull(SemanticsProperties.TestTag) == "branch-search-result:other"
            }
            assertThat(texts(found)).contains("sign-in.example")
            screenshot(scene, "map-search-condition")
            send(Key.Escape)
            assertThat(search().config[SemanticsProperties.EditableText].text).isEmpty()
            send(Key.Escape)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-search-close" }).isFalse()
            send(Key.Slash)
            search().config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Единый вход"))
            repeat(3) { scene.render(0).close() }
            val hit = nodes(scene).single { "Вся схема › Локальная сеть" in texts(it) && "Единый вход" in texts(it) }
            hit.config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "map-search-focus")
            assertThat(nodes(scene).any { "Редактировать" in texts(it) }).isTrue()
            assertThat(nodes(scene).none { "Работа" in texts(it) }).isTrue()
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `all desktop expert pages render without starting network`() {
        val intents = mutableListOf<ExpertIntent>()
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode(
                        "first", title = "Рабочие сайты",
                        conditions = RuleConditions(
                            blocks = listOf(
                                ConditionBlock(ConditionKind.DOMAIN, listOf("*.example.invalid")),
                            )
                        ),
                        target = PolicyTarget.Channel("channel")
                    ),
                    PolicyNode("second", title = "Вторая ветка", target = PolicyTarget.Channel("channel")),
                )
            ),
            channels = listOf(PolicyChannel("channel", "Общий выход", PolicyScope.Device, PolicyTarget.Profile("profile")))
        )
        val state = ExpertUiState(
            policy, profiles = listOf(ExpertProfile("profile", "Тестовый профиль")),
            administrator = true, reducedMotion = true, capabilities = PolicyControlCapabilities(true, true, true),
            exits = listOf(
                ExpertExit(
                    "exit", "Тестовый профиль", "Профиль: Тестовый профиль", ExitPhase.SLEEPING,
                    profileId = "profile", coldStart = true, reason = "Ожидает пользовательский запрос.", canWake = true
                )
            ),
            connections = listOf(
                ExpertConnection(
                    "flow", "Программа не определена", "example.invalid:443", "TCP",
                    "Напрямую", "Совпавших веток не было; выбран путь по умолчанию.", active = false, policyRevision = 1
                )
            ),
            events = expertActionFixture(),
        )
        val scene = ImageComposeScene(1240, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(state, intents::add, Modifier.fillMaxSize().padding(24.dp))
            }
        }
        try {
            screenshot(scene, "overview")
            assertThat(nodes(scene).any { texts(it).contains("Общий") }).isTrue()
            listOf("Схема", "Проверка пути", "Пульт", "Выходы", "Диагностика", "Защита и DNS").forEach { title ->
                if (title == "Защита и DNS") assertThat(openExpertNavigation(scene)).isTrue()
                val navigation = nodes(scene).first {
                    (
                        texts(it).contains(title) ||
                            title == "Выходы" &&
                            it.config.getOrNull(SemanticsProperties.TestTag) == "expert_exits_open" ||
                            title == "Защита и DNS" &&
                            it.config.getOrNull(SemanticsProperties.TestTag) == "expert_protection_open"
                        ) &&
                        it.config.getOrNull(SemanticsActions.OnClick) != null
                }
                navigation.config[SemanticsActions.OnClick].action!!.invoke()
                screenshot(
                    scene,
                    when (title) {
                        "Схема" -> "schema"
                        "Проверка пути" -> "preview"
                        "Выходы" -> "exits"
                        "Диагностика" -> "events"
                        "Пульт" -> "overview-return"
                        else -> "protection"
                    }
                )
                if (title == "Диагностика") {
                    pressTag(scene, "expert_event_source")
                    val latest = byTag(scene, "expert_action_19").boundsInRoot
                    val older = byTag(scene, "expert_action_18").boundsInRoot
                    assertThat(latest.top).isLessThan(older.top)
                    assertThat(nodes(scene).flatMap(::texts)).contains("14.12.2026 · 14:08:03")
                    screenshot(scene, "windows-expert-actions")
                    pressTag(scene, "expert_actions_important")
                    assertThat(nodes(scene).flatMap(::texts)).doesNotContain(state.events.last().message)
                    enterText(scene, "expert_actions_search", "ТАЙМ-АУТ")
                    assertThat(nodes(scene).flatMap(::texts).count { it == state.events[16].message }).isEqualTo(1)
                    screenshot(scene, "windows-expert-actions-filter")
                    enterText(scene, "expert_actions_search", "14:08:03")
                    pressTag(scene, "empty_action")
                    assertThat(nodes(scene).flatMap(::texts)).contains(state.events.last().message)
                    pressTag(scene, "expert_event_source")
                }
                if (title == "Схема") {
                    fun tab(tag: String) = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert-branch-map" }).isTrue()
                    tab("branch-list-open").config[SemanticsActions.OnClick].action!!.invoke()
                    repeat(4) { scene.render(0).close() }
                    assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "expert-branch-map" }).isTrue()
                    assertThat(nodes(scene).none { "Расположение" in texts(it) }).isTrue()
                    tab("branch-map-open").config[SemanticsActions.OnClick].action!!.invoke()
                    screenshot(scene, "routing-board")
                    assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert-branch-map" }).isTrue()
                    tab("branch-map-fit").config[SemanticsActions.OnClick].action!!.invoke()
                    repeat(4) { scene.render(0).close() }
                    assertThat(
                        nodes(scene).any {
                            "Общий выход" in texts(it) ||
                                "Общий выход" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                        }
                    ).isTrue()
                }
            }
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `template choice opens its rules and preserves the live policy until explicit apply`() {
        val base = NetworkPolicy()
        val work = base.copy(
            revision = base.revision + 1,
            device = PolicyTree(
                PolicyScope.Device,
                nodes = listOf(
                    PolicyNode(
                        "office", title = "Внутренние сайты",
                        conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("*.example.invalid")))),
                        target = PolicyTarget.Profile("office-exit")
                    ),
                )
            )
        )
        val intents = mutableListOf<ExpertIntent>()
        val chosen = mutableListOf<TemplateAction>()
        var state by mutableStateOf(
            ExpertUiState(
                base, phase = ExpertPhase.RUNNING, desiredEnabled = true,
                applied = base, appliedRevision = base.revision, appliedTemplateId = "general",
                tunnelHealth = ExpertTunnelHealth.HEALTHY,
                profiles = listOf(ExpertProfile("office-exit", "Офис")),
                capabilities = PolicyControlCapabilities(true, true, true), reducedMotion = true,
                templateChoices = listOf(
                    PolicyTemplateChoice("general", "Общий"),
                    PolicyTemplateChoice("work", "Рабочий")
                )
            )
        )
        val scene = ImageComposeScene(1040, 760, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    DesktopExpert(
                        state, intents::add, topChrome = { DesktopModeTabs(true, {}, reducedMotion = true) },
                        onTemplateChange = {
                            chosen += it
                            state = state.copy(selectedTemplateId = "work", saved = work, draft = work)
                            null
                        }
                    )
                }
            }
        }
        try {
            repeat(3) { scene.render(0).close() }
            click(scene, "Общий")
            click(scene, "Рабочий")
            assertThat(chosen).containsExactly(TemplateAction.Select("work"))
            assertThat(nodes(scene).any { "В сети — Общий" in texts(it) }).isTrue()
            assertThat(nodes(scene).any { "Применить сейчас" in texts(it) }).isTrue()
            screenshot(scene, "template-work-selected")
            click(scene, "ИНАЧЕ")
            assertThat(nodes(scene).any { "Ветка ИНАЧЕ" in texts(it) }).isTrue()
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `start unknown backend emits intent instead of claiming active`() {
        val intents = mutableListOf<ExpertIntent>()
        val state = ExpertUiState(NetworkPolicy(), administrator = true, reducedMotion = true)
        val scene = ImageComposeScene(900, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(
                    state, intents::add,
                    Modifier.fillMaxSize().padding(20.dp)
                )
            }
        }
        try {
            screenshot(scene, "overview-narrow")
            // The v2 pult starts with the lever (a switch), not a «Включить управление» button.
            val start = nodes(scene).first {
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> d.startsWith("Постоянный туннель") } &&
                    it.config.getOrNull(SemanticsActions.OnClick) != null
            }
            assertThat(start.config.getOrNull(SemanticsProperties.Disabled)).isNull()
            start.config[SemanticsActions.OnClick].action!!.invoke()
            scene.render(0).close()
            assertThat(intents).containsExactly(ExpertIntent.Start)
            assertThat(nodes(scene).none { texts(it).contains("TUN работает") }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `editor renders portable conditions and explicit child scheme controls without window`() {
        val node = PolicyNode(
            "rule", title = "Сайт через папку", target = PolicyTarget.Profile("profile"),
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("*.example.invalid"))))
        )
        val tree = PolicyTree(PolicyScope.Device, listOf(node))
        val profiles = listOf(ExpertProfile("profile", "Профиль", "folder"))
        val state = ExpertUiState(
            NetworkPolicy(device = tree), profiles = profiles,
            folders = listOf(ExpertFolder("folder", "Папка"))
        )
        val scene = ImageComposeScene(900, 850, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertRuleEditor(node, tree, state, {}, onSave = {})
                }
            }
        }
        try {
            screenshot(scene, "rule-editor")
            assertThat(nodes(scene).any { texts(it).contains("Родитель") }).isTrue()
            assertThat(nodes(scene).any { texts(it).contains("Дочерняя схема") }).isTrue()
            assertThat(nodes(scene).any { texts(it).any { value -> value.contains("Ctrl+Enter") } }).isTrue()
            val explainsDomainLimits = nodes(scene).any { node ->
                texts(node).any { value -> value.contains("DoH") && value.contains("ECH") }
            }
            assertThat(explainsDomainLimits).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `startup remains cancellable while backend confirmation is pending`() {
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(900, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(
                    ExpertUiState(
                        NetworkPolicy(), phase = ExpertPhase.STARTING, busy = true,
                        administrator = true, reducedMotion = true
                    ),
                    intents::add, Modifier.fillMaxSize().padding(20.dp)
                )
            }
        }
        try {
            screenshot(scene, "starting")
            val cancel = nodes(scene).first {
                texts(it).contains("Отменить запуск") &&
                    it.config.getOrNull(SemanticsActions.OnClick) != null
            }
            assertThat(cancel.config.getOrNull(SemanticsProperties.Disabled)).isNull()
            cancel.config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(intents).containsExactly(ExpertIntent.Stop)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `saved and applied revisions stay distinct and active scheme can be restored`() {
        val applied = NetworkPolicy(revision = 1)
        val saved = applied.copy(revision = 2)
        var appliedId by mutableStateOf<String?>("general")
        val scene = ImageComposeScene(900, 900, Density(1f, 1.2f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    DesktopExpert(
                        ExpertUiState(
                            saved, applied = applied, appliedRevision = 1, appliedTemplateId = appliedId,
                            phase = ExpertPhase.RUNNING, administrator = true, reducedMotion = true,
                            capabilities = PolicyControlCapabilities(true, true, true),
                        ),
                        {}, Modifier.fillMaxSize().padding(20.dp),
                    )
                }
            }
        }
        try {
            screenshot(scene, "saved-pending-apply-large-text")
            // Saved revision 2 is not the running revision 1: the pult says so in plain words and offers both ways.
            assertThat(nodes(scene).any { texts(it).contains("Есть изменения · применятся после «Применить»") }).isTrue()
            assertThat(nodes(scene).any { texts(it).contains("Применить сейчас") }).isTrue()
            // Replacing the archive invalidates the old template ID, even if the new archive reuses "general".
            appliedId = null
            repeat(3) { scene.render(0).close() }
            assertThat(nodes(scene).any { "В сети — предыдущая схема" in texts(it) }).isTrue()
            val tools = nodes(scene).single { node ->
                "Инструменты" in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                    node.config.getOrNull(SemanticsActions.OnClick) != null
            }
            tools.config[SemanticsActions.OnClick].action!!.invoke()
            repeat(3) { scene.render(0).close() }
            click(scene, "Скопировать действующую схему в черновик…")
            assertThat(nodes(scene).any { "Заменить черновик шаблона?" in texts(it) }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `external profile edit keeps stable id and failure retains form until matching retry ack`() {
        val profile = ExpertExternalProfile(
            "stable-profile",
            ExternalExitRequest(
                ExternalExitKind.SOCKS5,
                "Локальный выход", "127.0.0.1", 1080
            ),
            fingerprint = "expected-fingerprint"
        )
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), externalProfiles = listOf(profile)))
        val intents = mutableListOf<ExpertIntent>()
        var closed = false
        val scene = ImageComposeScene(900, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExternalExitEditor(profile, state, intents::add, { closed = true })
                }
            }
        }
        try {
            screenshot(scene, "external-editor")
            click(scene, "Сохранить конфиг · Ctrl+Enter")
            val first = intents.single() as ExpertIntent.SaveExternalExit
            assertThat(first.profileId).isEqualTo("stable-profile")
            assertThat(first.expectedFingerprint).isEqualTo("expected-fingerprint")
            assertThat(closed).isFalse()
            state = state.copy(
                externalSaveError = "Диск недоступен; поля сохранены в окне.",
                externalSaveErrorRequestId = first.requestId,
            )
            screenshot(scene, "external-editor-write-failed")
            assertThat(closed).isFalse()
            assertThat(nodes(scene).any { texts(it).contains("Запись не завершена") }).isTrue()
            click(scene, "Сохранить конфиг · Ctrl+Enter")
            val retry = intents.last() as ExpertIntent.SaveExternalExit
            assertThat(retry.requestId).isNotEqualTo(first.requestId)
            assertThat(retry.request.host).isEqualTo("127.0.0.1")
            assertThat(closed).isFalse()
            state = state.copy(
                externalSaveError = null,
                externalSaveErrorRequestId = null,
                externalSaveAck = retry.requestId,
            )
            repeat(3) { scene.render(0).close() }
            assertThat(closed).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `corporate form displays verified interface evidence and never invents a raw direct exit`() {
        val binding = VerifiedInterfaceBinding("12345678-1234-1234-1234-123456789abc", "Системный VPN", 17)
        val profile = ExpertExternalProfile(
            "corporate",
            ExternalExitRequest(
                ExternalExitKind.CORPORATE_INTERFACE,
                "Рабочая сеть", binding = binding, dnsServer = "192.0.2.53"
            ),
            fingerprint = "corporate-fingerprint"
        )
        val interfaces = listOf(ExpertInterface(binding, "Системный VPN", "Подключён", true))
        val state = ExpertUiState(NetworkPolicy(), interfaces = interfaces, externalProfiles = listOf(profile))
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(900, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExternalExitEditor(profile, state, intents::add, {})
                }
            }
        }
        try {
            screenshot(scene, "corporate-editor")
            assertThat(nodes(scene).any { texts(it).contains("Подтверждённый адаптер") }).isTrue()
            click(scene, "Сохранить конфиг · Ctrl+Enter")
            val save = intents.single() as ExpertIntent.SaveExternalExit
            assertThat(save.request.kind).isEqualTo(ExternalExitKind.CORPORATE_INTERFACE)
            assertThat(save.request.binding).isEqualTo(binding)
            assertThat(save.request.dnsServer).isEqualTo("192.0.2.53")
        } finally {
            scene.close()
        }
    }

    @Test
    fun `advanced corporate import remains visible and read only without replacing credentials or selected fields`() {
        val binding = VerifiedInterfaceBinding("12345678-1234-1234-1234-123456789abc", "Рабочий адаптер", 23)
        val profile = ExpertProfile(
            "advanced-corporate", "Импортированный корпоративный профиль", protocol = "direct",
            interfaceBinding = binding
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Profile(profile.id)))
        val state = ExpertUiState(policy, profiles = listOf(profile))
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1000, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExits(state, intents::add, Modifier.fillMaxSize().padding(20.dp))
                }
            }
        }
        try {
            screenshot(scene, "advanced-interface-list")
            assertThat(nodes(scene).any { texts(it).contains(profile.name) }).isTrue()
            click(scene, "Сохранённая привязка и пути")
            screenshot(scene, "advanced-interface-details")
            assertThat(nodes(scene).any { texts(it).contains("Номер: 23") }).isTrue()
            assertThat(nodes(scene).any { texts(it).contains("GUID: ${binding.guid}") }).isTrue()
            assertThat(nodes(scene).none { texts(it).contains("Сохранить конфиг · Ctrl+Enter") }).isTrue()
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `constructed corporate transport never claims verified resource reachability`() {
        val binding = VerifiedInterfaceBinding("12345678-1234-1234-1234-123456789abc", "Рабочий VPN", 23)
        val profile = ExpertProfile("corporate", "Рабочий выход", interfaceBinding = binding)
        val exit = ExpertExit(
            "exit", profile.name, "Привязка к рабочему адаптеру", ExitPhase.READY,
            profileId = profile.id, reason = "Транспорт создан; проверка ресурса не проводилась."
        )
        val state = ExpertUiState(NetworkPolicy(), profiles = listOf(profile), exits = listOf(exit))
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1100, 1000, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExits(state, intents::add, Modifier.fillMaxSize().padding(20.dp))
                }
            }
        }
        try {
            screenshot(scene, "corporate-transport-only")
            assertThat(nodes(scene).any { texts(it).contains("Интерфейсный выход подготовлен") }).isTrue()
            assertThat(nodes(scene).none { texts(it).contains("Работает") }).isTrue()
            assertThat(exitDisplayColor(exit, state)).isEqualTo(ExpertColors.blue)
            click(scene, "Подробнее")
            assertThat(nodes(scene).any { texts(it).contains("Готовность не равна доступности") }).isTrue()
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    private fun byTag(scene: ImageComposeScene, tag: String): SemanticsNode {
        val n = nodes(scene)
        return n.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            ?: error("No $tag in ${n.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.take(30)}")
    }

    private fun pressTag(scene: ImageComposeScene, tag: String) {
        check(byTag(scene, tag).config[SemanticsActions.OnClick].action!!.invoke())
        repeat(4) { scene.render(0).close() }
    }

    @Test fun windowsRouteDetailsDoNotPromotePartialOrMissingRoutesToInternetAccess() {
        val facts = ExpertDirectNetworkFacts(
            DirectFamilyAvailability.LIMITED,
            DirectFamilyAvailability.UNAVAILABLE,
            "windows_routes", "Ethernet", 3, 900
        )
        var ui by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), phase = ExpertPhase.RUNNING,
                desiredEnabled = true, directNetwork = facts, reducedMotion = true, tunnelIdentity = "active",
                tunnelHealth = ExpertTunnelHealth.HEALTHY
            )
        )
        val scene = expertScene(510, 1000, 1.25f) {
            ExpertLiveOverview(ui, {}, Modifier.fillMaxSize().padding(12.dp), {}, {}, {})
        }
        try {
            render(scene)
            pressTag(scene, "expert_tunnel_details")
            assertThat(nodes(scene).flatMap(::texts)).contains("есть отдельные маршруты")
            assertThat(nodes(scene).flatMap(::texts)).contains("маршрут не найден")
            screenshot(scene, "windows-expert-address-families")
            ui = ui.copy(
                directNetwork = facts.copy(
                    networkEpoch = 4, interfaceName = "Wi-Fi",
                    ipv6 = DirectFamilyAvailability.UNKNOWN
                )
            )
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("маршрут не найден")
            pressTag(scene, "expert_tunnel_details")
            assertThat(nodes(scene).flatMap(::texts)).contains("недостаточно данных")
            ui = ui.copy(directNetwork = null)
            render(scene)
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_tunnel_details" }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun inspectLiveStreamsInTextAndHexWithoutRetainingPayloadInTheSimulator() {
        val now = System.currentTimeMillis()
        fun encoded(value: String) = Base64.getEncoder().encodeToString(value.toByteArray())
        val inspection = FlowInspection(
            encoded("abc"), encoded("answer"),
            listOf(
                FlowTransfer(3, now, true, 100),
                FlowTransfer(2, now - 12, false, 800),
                FlowTransfer(1, now - 63, true, 7)
            ),
            3, true
        )
        val first = ExpertConnection(
            "42", "Браузер", "docs.example:80", "tcp", "По правилу",
            "Рабочие сервисы", active = true, inspection = inspection, network = "tcp", protected = true,
            uploadedBytes = 107L, downloadedBytes = 800L, startedAtMs = now - 42_000L, observedAtMs = now - 9_000L
        )
        val second = first.copy(
            id = "41", application = "Новости", active = false,
            destination = "news.example:80", protected = false, inspection = null
        )
        var ui by mutableStateOf(ExpertUiState(NetworkPolicy(), connections = listOf(first, second)))
        var selected: ExpertConnection? = null
        val scene = ImageComposeScene(960, 1020, Density(1f, 1.2f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    Surface {
                        ExpertLiveStreams(
                            ui, Modifier.fillMaxSize().padding(16.dp),
                            { error("Expected the historical path") }, { selected = it }
                        )
                    }
                }
            }
        }
        try {
            screenshot(scene, "windows-expert-flow-feed")
            assertThat(texts(byTag(scene, "flow_rate"))).contains(ExpertWords.RATE_STALE)
            pressTag(scene, "flow_filter_CLOSED")
            pressTag(scene, "flow_protected")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isFalse()
            click(scene, "Сбросить фильтры")
            assertThat(nodes(scene).count { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isEqualTo(2)
            pressTag(scene, "flow_filter_LONG")
            pressTag(scene, "flow_protected")
            assertThat(nodes(scene).count { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isEqualTo(1)
            pressTag(scene, "flow_quick_data")
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Последний снимок")
            ui = ui.copy(connections = listOf(first.copy(observedAtMs = System.currentTimeMillis()), second))
            render(scene)
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Сейчас")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("answer")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "flow_record")
            screenshot(scene, "windows-expert-flow-details")
            pressTag(scene, "flow_data")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("answer")
            pressTag(scene, "flow_transfer_3")
            ui = ui.copy(
                connections = listOf(
                    first.copy(inspection = inspection.copy(transferCount = 9), observedAtMs = System.currentTimeMillis()),
                    second
                )
            )
            screenshot(scene, "windows-expert-flow-paused")
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Снимок · ещё 6")
            assertThat(nodes(scene).flatMap(::texts)).contains("После предыдущей передачи прошло 12 мс")
            pressTag(scene, "flow_prefix_toggle")
            pressTag(scene, "flow_prefix_down")
            assertThat(texts(byTag(scene, "flow_prefix_value"))).contains("answer")
            pressTag(scene, "flow_prefix_hex")
            assertThat(texts(byTag(scene, "flow_prefix_value"))).contains("61 6e 73 77 65 72")
            pressTag(scene, "flow_prefix_up")
            pressTag(scene, "flow_prefix_text")
            assertThat(texts(byTag(scene, "flow_prefix_value"))).contains("abc")
            pressTag(scene, "flow_freeze")
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Сейчас")
            screenshot(scene, "windows-expert-flow-text")
            pressTag(scene, "flow_facts")
            click(scene, "Показать путь")
            assertThat(selected?.id).isEqualTo(first.id)
            assertThat(selected?.inspection).isNull()
        } finally {
            scene.close()
        }
    }

    @Test fun aRouteFailureIsDistinctFromPolicyRejectionAndAnEmptySample() {
        val ended = 1_781_100_000_000L
        val error = ExpertConnection(
            "3", "Редакция", "paper.example", "tcp", "По правилу", "",
            destinationPort = 443, startedAtMs = ended - 3500L, lastUpdateAtMs = ended, closedAtMs = ended,
            observedAtMs = ended + 240L, errorReason = "system_route_changed", errorStage = "route",
            state = "closed", active = false, detailsLimited = true
        )
        val rows = listOf(
            error,
            error.copy(
                id = "2", destination = "policy.example", state = "blocked",
                errorReason = null, errorStage = null, path = ExpertFlowPath.BLOCK
            )
        )
        val scene = expertScene(790, 820) {
            ExpertLiveStreams(ExpertUiState(NetworkPolicy(), connections = rows), Modifier.fillMaxSize(), {}, {})
        }
        try {
            render(scene)
            pressTag(scene, "flow_filter_FAILED")
            assertThat(texts(byTag(scene, "flow_rate"))).contains(ExpertWords.RATE_INACTIVE)
            assertThat(nodes(scene).count { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isEqualTo(1)
            assertThat(nodes(scene).flatMap(::texts)).contains("paper.example:443")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("policy.example:443")
            pressTag(scene, "flow_record")
            val facts = nodes(scene).flatMap(::texts)
            assertThat(facts.any { "system_route_changed" in it && "Выбор пути" in it }).isTrue()
            assertThat(facts.any { requireNotNull(flowTimestamp(ended)) in it }).isTrue()
            assertThat(facts.any { "3 с" in it }).isTrue()
            screenshot(scene, "windows-expert-flow-route-change")
            pressTag(scene, "flow_data")
            assertThat(nodes(scene).flatMap(::texts).any { "Фрагменты и интервалы не переданы" in it }).isTrue()
            screenshot(scene, "windows-expert-flow-limited")
        } finally {
            scene.close()
        }
    }

    @Test fun purgingAnEditedHistoryExampleKeepsOnlyTheValuesTypedByTheUser() {
        val row = ExpertConnection(
            "session:3", "Браузер", "old.example", "tcp", "По правилу", "",
            domain = "old.example", destinationIp = "2001:db8::7", destinationPort = 8443, active = false,
            processName = "private.exe", processPath = """C:\Private\private.exe"""
        )
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), connections = listOf(row)))
        val scene = expertScene(790, 840) {
            ExpertRoutePreview(state, Modifier.fillMaxSize(), {}, {})
        }
        try {
            render(scene)
            pressTag(scene, "simulation_history")
            pressTag(scene, "flow_history_item_0")
            pressTag(scene, "simulation_edit")
            enterText(scene, "simulation_domain", "new.example")
            fun values() = nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
            assertThat(values()).containsAtLeast("2001:db8::7", "new.example", row.processPath)
            state = state.copy(historyChange = 1, connections = emptyList())
            render(scene)
            assertThat(values()).contains("new.example")
            assertThat(values()).containsNoneOf("old.example", "2001:db8::7", row.processPath, "private.exe")
            click(scene, "Дополнительные данные")
            assertThat(values()).doesNotContain("8443")
        } finally {
            scene.close()
        }
    }

    @Test fun simulatingAPastedUrlAndProgramNeverExecutesAnInvalidNetwork() {
        val wifi = ConnectionNetworkSelector("wifi", ssid = "Офис")
        val node = PolicyNode(
            "desk", title = "Работа", target = PolicyTarget.Direct,
            conditions = RuleConditions(
                blocks = listOf(ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = wifi))
            )
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node), defaultTarget = PolicyTarget.Block))
        val scene = expertScene(790, 820) {
            ExpertRoutePreview(
                ExpertUiState(policy, reducedMotion = true), Modifier.fillMaxSize(),
                { error("Local simulation must not issue commands") }, {}
            )
        }
        try {
            render(scene)
            pressTag(scene, "simulation_create")
            pressTag(scene, "network_rule_example")
            pressTag(scene, "network_rule_example_option_0")
            enterText(scene, "network_ssid", "я".repeat(17))
            assertThat(byTag(scene, "simulation_run").config.contains(SemanticsProperties.Disabled)).isTrue()
            enterText(scene, "network_ssid", "Офис")
            enterText(scene, "simulation_domain", "https://radio.example:9443/a?key=hidden")
            enterText(scene, "simulation_process", """C:\Apps\radio.exe""")
            pressTag(scene, "simulation_transport")
            pressTag(scene, "simulation_transport:1")
            pressTag(scene, "simulation_protocol")
            pressTag(scene, "choice:1")
            val values = nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
            assertThat(values).containsAtLeast("radio.example", "9443", """C:\Apps\radio.exe""")
            assertThat(values.joinToString()).doesNotContain("hidden")
            screenshot(scene, "windows-expert-simulation-data")
            pressTag(scene, "simulation_edit")
            pressTag(scene, "simulation_run")
            val deadline = System.nanoTime() + 5_000_000_000L
            while ("Результат локального расчёта" !in nodes(scene).flatMap(::texts) &&
                System.nanoTime() < deadline
            ) {
                render(scene)
            }
            val labels = nodes(scene).flatMap(::texts)
            assertThat(labels).contains("Wi-Fi · Офис")
            assertThat(labels.joinToString()).doesNotContain("hidden")
            screenshot(scene, "windows-expert-simulation-result")
        } finally {
            scene.close()
        }
    }

    @Test fun historyPickerFreezesItsRowsAndLosesOldChoicesAfterClear() {
        val policy = NetworkPolicy()
        val row = ExpertConnection(
            "session:3", "Браузер", "2001:db8::7", "tcp", "По правилу", "",
            destinationIp = "2001:db8::7", destinationPort = 8443, active = false, startedAtMs = 8000,
            processName = "browser.exe", policyRevision = policy.revision
        )
        val old = row.copy(id = "session:2", destination = "older.example", startedAtMs = 6000)
        var ui by mutableStateOf(ExpertUiState(policy, applied = policy, connections = listOf(old, row)))
        val scene = ImageComposeScene(800, 700, Density(1f, 1.3f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertRoutePreview(ui, Modifier.fillMaxSize(), {}, {})
                }
            }
        }
        try {
            repeat(4) { scene.render(0).close() }
            pressTag(scene, "simulation_history")
            assertThat(texts(byTag(scene, "flow_history_item_0"))).contains("[2001:db8::7]:8443")
            ui = ui.copy(connections = ui.connections + row.copy(id = "session:4", startedAtMs = 9000, destination = "new.example"))
            enterText(scene, "flow_history_search", "NO MATCH")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("Совпадений нет") }).isTrue()
            enterText(scene, "flow_history_search", "browser.exe")
            screenshot(scene, "windows-expert-history-picker")
            pressTag(scene, "flow_history_item_0")
            assertThat(texts(byTag(scene, "simulation_history")).joinToString()).contains("[2001:db8::7]:8443")
            byTag(scene, "recorded_route_proof")
            ui = ui.copy(historyChange = 1, connections = emptyList())
            repeat(4) { scene.render(0).close() }
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("2001:db8") }).isFalse()
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "recorded_route_proof" }).isFalse()
        } finally {
            scene.close()
        }
    }

    @Test fun desktopPolicyCanReturnAnOrphanToAProtectedBranchAndCancelSafely() {
        val locked = PolicyNode(
            "work", title = "Работа", protected = true, target = PolicyTarget.Block,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("office.example"))))
        )
        val node = PolicyNode(
            "notes", title = "Документы", detached = true,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("notes.example"))))
        )
        val tree = PolicyTree(PolicyScope.Device, listOf(locked, node))
        val state = ExpertUiState(NetworkPolicy(device = tree))
        var saved: PolicyNode? = null
        var closed = false
        val scene = ImageComposeScene(800, 640, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertRuleEditor(node, tree, state, { closed = true }, onSave = { saved = it })
                }
            }
        }
        try {
            screenshot(scene, "windows-expert-orphan")
            pressTag(scene, "route_parent")
            screenshot(scene, "windows-expert-parent-picker")
            pressTag(scene, "route_parent:work")
            screenshot(scene, "windows-expert-reparented")
            pressTag(scene, "route-modal-cancel")
            screenshot(scene, "windows-expert-discard")
            assertThat(closed).isFalse()
            pressTag(scene, "route-modal-stay")
            pressTag(scene, "route-modal-save")
            assertThat(saved?.parentId).isEqualTo("work")
            assertThat(saved?.detached).isFalse()
            assertThat(saved?.target).isEqualTo(PolicyTarget.Block)
        } finally {
            scene.close()
        }
    }

    @Test fun incomingChannelsRemainSearchableAndCannotConnectBackToThemselves() {
        val owner = PolicyScope.Device
        val shared = PolicyChannel("shared", "Связь", owner, PolicyTarget.Block)
        val next = PolicyChannel("next", "Резерв", owner, PolicyTarget.Block)
        val inputs = (1..80).map { PolicyChannel("src-$it", "Вход $it", owner, PolicyTarget.Channel(shared.id)) }
        val state = ExpertUiState(NetworkPolicy(channels = listOf(shared, next) + inputs))
        var saved: PolicyChannel? = null
        val scene = ImageComposeScene(750, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertChannelEditor(shared, state, {}, { saved = it }, { error("used channel deleted") })
                }
            }
        }
        try {
            screenshot(scene, "windows-expert-channel-inputs")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_channel_delete" }).isFalse()
            val find = byTag(scene, "channel_source_query")
            check(find.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Вход 79")))
            screenshot(scene, "windows-expert-channel-filter")
            pressTag(scene, "channel_source:78")
            screenshot(scene, "windows-expert-channel-source")
            click(scene, "Назад")
            pressTag(scene, "expert_target")
            screenshot(scene, "windows-expert-channel-candidates")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Канал · Вход 79")
            click(scene, "Канал · Резерв")
            pressTag(scene, "route-modal-save")
            assertThat(saved?.target).isEqualTo(PolicyTarget.Channel("next"))
        } finally {
            scene.close()
        }
    }

    @Test fun lateInputsPreventTheRemovalOfAChannelFromTheBoard() {
        val wire = PolicyChannel("free", "Звонки", PolicyScope.Device, PolicyTarget.Block)
        val policy = NetworkPolicy(channels = listOf(wire))
        var state by mutableStateOf(ExpertUiState(policy))
        val scene = expertScene(1000, 780) {
            ExpertRoutes(state, { error("Unexpected edit") }, Modifier.fillMaxSize())
        }
        try {
            render(scene)
            pressTag(scene, "branch-list-open")
            pressTag(scene, "branch-list-channel:Звонки")
            pressTag(scene, "expert_channel_delete")
            assertThat(byTag(scene, "expert_channel_delete_confirm").config.contains(SemanticsProperties.Disabled)).isFalse()
            state = state.copy(draft = policy.copy(device = policy.device.copy(defaultTarget = PolicyTarget.Channel("free"))))
            render(scene)
            screenshot(scene, "windows-expert-wire-changed")
            assertThat(byTag(scene, "expert_channel_delete_confirm").config.contains(SemanticsProperties.Disabled)).isTrue()
            pressTag(scene, "expert_channel_delete_cancel")
            byTag(scene, "channel_source:0")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_channel_delete" }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun deletingAnUnusedChannelRequiresAnExplicitSecondAction() {
        val wire = PolicyChannel("free", "Звонки", PolicyScope.Device, PolicyTarget.Block)
        val state = ExpertUiState(NetworkPolicy(channels = listOf(wire)))
        var removed = 0
        val scene = ImageComposeScene(700, 840, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertChannelEditor(wire, state, {}, { error("unexpected edit") }, { removed++ })
                }
            }
        }
        try {
            repeat(3) { scene.render(0).close() }
            pressTag(scene, "expert_channel_delete")
            screenshot(scene, "windows-expert-confirm-wire")
            assertThat(removed).isEqualTo(0)
            pressTag(scene, "expert_channel_delete_confirm")
            assertThat(removed).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    @Test fun templateToolbarShowsBothMenusAndWithdrawsStaleConsent() {
        val choices = listOf("home" to "Домашняя", "work" to "Офис", "test" to "Временная")
        var version by mutableStateOf(1)
        val sent = mutableListOf<TemplateAction>()
        val scene = ImageComposeScene(760, 550, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertTemplatePicker(
                        choices, "home", enabled = true, compact = true, protectedId = "work",
                        catalog = listOf(version), onChange = {
                            sent += it
                            null
                        },
                    )
                }
            }
        }
        try {
            fun manage(action: String) {
                repeat(3) { scene.render(0).close() }
                pressTag(scene, "expert_template_picker")
                click(scene, "Действия с шаблонами…")
                click(scene, action)
            }
            manage("Переименовать…")
            val field = byTag(scene, "expert_template_name")
            check(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Основная")))
            screenshot(scene, "windows-expert-template-rename")
            pressTag(scene, "expert_template_submit")
            assertThat(sent).containsExactly(TemplateAction.Rename("home", "Основная"))
            manage("Удалить другой шаблон…")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Офис")
            click(scene, "Временная")
            screenshot(scene, "windows-expert-template-clear")
            val staleDelete = byTag(scene, "expert_template_submit").config[SemanticsActions.OnClick].action!!
            val cancel = nodes(scene).first { "Отмена" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            check(cancel.config[SemanticsActions.OnClick].action!!.invoke())
            check(staleDelete())
            render(scene)
            assertThat(sent).containsExactly(TemplateAction.Rename("home", "Основная"))
            manage("Удалить другой шаблон…")
            click(scene, "Временная")
            check(staleDelete())
            render(scene)
            assertThat(sent).hasSize(1)
            assertThat(nodes(scene).flatMap(::texts)).contains("Удалить шаблон?")
            version++
            repeat(4) { scene.render(0).close() }
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Удалить шаблон?")
            assertThat(sent).hasSize(1)
            manage("Удалить другой шаблон…")
            click(scene, "Временная")
            val right = byTag(scene, "expert_template_submit").config[SemanticsActions.OnClick].action!!
            check(right())
            check(right())
            render(scene)
            assertThat(sent).containsExactly(TemplateAction.Rename("home", "Основная"), TemplateAction.Delete("test"))
        } finally {
            scene.close()
        }
    }

    private fun enterText(scene: ImageComposeScene, tag: String, value: String) {
        check(byTag(scene, tag).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
        repeat(3) { scene.render(0).close() }
    }

    @Test fun profileLifecycleIsIndependentAndSubscribedRowsOnlyOfferACopy() {
        val own = ExpertProfile("own", "Север")
        val supplied = ExpertProfile("provider", "Из подписки", subscriptionUrl = "https://list.invalid/demo")
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), profiles = listOf(own, supplied)))
        val sent = mutableListOf<ExpertIntent>()
        val copies = mutableListOf<String>()
        val scene = expertScene(714, 828, 1.15f) {
            ExpertExits(state, sent::add, Modifier.fillMaxSize(), onCopyProfile = {
                copies.add(it)
                "mine"
            })
        }
        try {
            render(scene)
            pressTag(scene, "expert_exit_profile_provider")
            screenshot(scene, "windows-expert-subscribed-profile")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_cold" }).isTrue()
            pressTag(scene, "expert_subscription_copy")
            assertThat(copies).containsExactly("provider")
            state = state.copy(profiles = state.profiles + ExpertProfile("mine", "Из подписки (копия)"))
            render(scene)
            screenshot(scene, "windows-expert-copy-ready")
            pressTag(scene, "library_open_copy")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_subscription_copy" }).isTrue()
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "expert_exit_profile_own")
            pressTag(scene, "exit_cold")
            pressTag(scene, "exit_idle_60")
            screenshot(scene, "windows-expert-profile-sleep")
            pressTag(scene, "route-modal-save")
            val edit = sent.single() as ExpertIntent.EditPolicy
            assertThat(edit.policy.profilePolicies.single().profileId).isEqualTo(own.id)
            assertThat(edit.policy.profilePolicies.single().lifecycle.idleTimeoutMs).isEqualTo(60_000L)
            assertThat(edit.policy.folderPolicies).isEmpty()
            state = state.copy(draft = edit.policy, editReceipt = ExpertEditReceipt(requireNotNull(edit.requestId), null))
            render(scene)
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_cold" }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun externalDetailsOpenTheSameEditorAndWithholdChangesWhenTheProfileIsReplaced() {
        val profile = ExpertExternalProfile(
            "web",
            ExternalExitRequest(
                ExternalExitKind.HTTP,
                "Тестовый выход", "proxy.example", 8080, tls = true
            ),
            "old"
        )
        val exit = ExpertExit("physical", profile.request.name, "Отдельный конфиг", ExitPhase.READY, profileId = profile.id)
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), externalProfiles = listOf(profile),
                profiles = listOf(ExpertProfile(profile.id, profile.request.name)), exits = listOf(exit)
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        val scene = expertScene(940, 1360) { ExpertExits(state, commands::add, Modifier.fillMaxSize()) }
        fun editorName() = byTag(scene, "external_name").config[SemanticsProperties.EditableText].text
        try {
            render(scene)
            pressTag(scene, "external_edit:web")
            assertThat(editorName()).isEqualTo(profile.request.name)
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "expert_live_physical")
            click(scene, "Настройки внешнего конфига")
            state = state.copy(externalSavePending = "other-request")
            render(scene)
            assertThat(byTag(scene, "external_details_edit").config.contains(SemanticsProperties.Disabled)).isTrue()
            state = state.copy(externalSavePending = null)
            render(scene)
            pressTag(scene, "external_details_edit")
            assertThat(editorName()).isEqualTo(profile.request.name)
            state = state.copy(externalProfiles = listOf(profile.copy(fingerprint = "new")))
            render(scene)
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(nodes(scene).flatMap(::texts).joinToString()).contains("Конфиг изменился или удалён")
            assertThat(commands).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun subscribedExitsUseCopiesAndNewHttpCredentialsWaitForTheirOwnReceipt() {
        val owned = ExpertExternalProfile(
            "owned",
            ExternalExitRequest(
                ExternalExitKind.HTTP, "Офисный", "2001:db8::8", 8080, "test-account", "test-only", tls = true,
            )
        )
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), externalProfiles = listOf(owned),
                profiles = listOf(ExpertProfile("owned", "Офисный", subscriptionUrl = "https://list.invalid/test"))
            )
        )
        val copies = mutableListOf<String>()
        val sent = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(840, 1260, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExits(state, sent::add, Modifier.fillMaxSize(), onCopyProfile = {
                        copies.add(it)
                        "external-copy"
                    })
                }
            }
        }
        try {
            screenshot(scene, "windows-expert-proxy-subscribed")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Изменить конфиг")
            pressTag(scene, "external_details:owned")
            assertThat(nodes(scene).flatMap(::texts)).contains("Сервер: [2001:db8::8]:8080")
            assertThat(nodes(scene).flatMap(::texts).joinToString()).doesNotContain("test-account")
            pressTag(scene, "external_details_copy")
            pressTag(scene, "external_copy:owned")
            assertThat(copies).containsExactly("owned", "owned")
            click(scene, ExpertWords.EXTERNAL_ADD)
            click(scene, "SOCKS5-прокси")
            click(scene, "HTTP-прокси")
            enterText(scene, "external_name", "Свой")
            enterText(scene, "host_address", "proxy.invalid")
            click(scene, "TLS к HTTP-прокси")
            click(scene, "Нужна авторизация")
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            enterText(scene, "external_username", "demo")
            enterText(scene, "external_password", "test-only")
            screenshot(scene, "windows-expert-proxy-credentials")
            pressTag(scene, "route-modal-save")
            val command = sent.filterIsInstance<ExpertIntent.SaveExternalExit>().single()
            assertThat(command.profileId).isNull()
            assertThat(command.request.tls).isTrue()
            assertThat(command.request.username).isEqualTo("demo")
            assertThat(command.request.password).isEqualTo("test-only")
            assertThat(command.request.port).isEqualTo(8080)
            state = state.copy(externalSaveAck = "unrelated")
            screenshot(scene, "windows-expert-proxy-pending")
            assertThat(byTag(scene, "host_address").config.contains(SemanticsProperties.Disabled)).isTrue()
            state = state.copy(externalSaveAck = command.requestId)
            repeat(6) { scene.render(0).close() }
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Нужна авторизация")
        } finally {
            scene.close()
        }
    }

    @Test fun adapterPickerRevokesAListWhenTheVerifiedSetChangesUnderThePointer() {
        fun adapter(i: Int) = ExpertInterface(
            VerifiedInterfaceBinding(
                "12345678-1234-1234-1234-" + i.toString().padStart(12, '0'), "Сеть $i", i,
            ),
            "Сеть $i", "Подключён", true
        )
        val offered = (1..11).map(::adapter)
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), interfaces = offered))
        val sent = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(860, 850, Density(1f, 1.3f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExternalExitEditor(null, state, sent::add, {}, ExternalExitKind.CORPORATE_INTERFACE)
                }
            }
        }
        try {
            repeat(3) { scene.render(0).close() }
            enterText(scene, "external_name", "Сеть офиса")
            click(scene, "Выбери адаптер")
            enterText(scene, "choice_search", "Сеть 11")
            screenshot(scene, "windows-expert-adapter-search")
            state = state.copy(interfaces = offered.drop(1))
            repeat(4) { scene.render(0).close() }
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "choice_search" }).isFalse()
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            click(scene, "Выбери адаптер")
            enterText(scene, "choice_search", "Сеть 11")
            pressTag(scene, "choice:10")
            pressTag(scene, "route-modal-save")
            val request = sent.filterIsInstance<ExpertIntent.SaveExternalExit>().single()
            assertThat(request.request.binding).isEqualTo(offered.last().binding)
        } finally {
            scene.close()
        }
    }

    private fun expertScene(width: Int, height: Int, font: Float = 1f, body: @Composable () -> Unit) =
        ImageComposeScene(width, height, Density(1f, font)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        body()
                    }
                }
            }
        }

    private fun render(scene: ImageComposeScene) {
        repeat(5) { scene.render(0).close() }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun send(scene: ImageComposeScene, key: Key) {
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
        render(scene)
    }

    @Test fun cancelKeepsItsOwnEnterAndAConfirmationCannotRunTwiceWhilePending() {
        var changed = 0
        var cancelled = 0
        var pending by mutableStateOf(false)
        var visible by mutableStateOf(true)
        val scene = expertScene(640, 310, 1.5f) {
            if (visible) {
                ExpertConfirm(
                    "Удалить ветку?", "Закупки и доставка · ".repeat(40) + "Изменение останется в черновике.",
                    "Удалить", { changed++ }, {
                        cancelled++
                        visible = false
                    }, pending = pending
                )
            }
        }
        try {
            screenshot(scene, "windows-expert-confirm-compact")
            check(byTag(scene, "expert_cancel").config[SemanticsActions.RequestFocus].action!!.invoke())
            send(scene, Key.Enter)
            assertThat(cancelled).isEqualTo(1)
            assertThat(changed).isEqualTo(0)
            // Reopen before checking Escape. Two keys cannot cancel the same question twice.
            visible = true
            render(scene)
            check(byTag(scene, "expert_confirm").config[SemanticsActions.RequestFocus].action!!.invoke())
            send(scene, Key.Escape)
            assertThat(cancelled).isEqualTo(2)
            visible = true
            pending = true
            render(scene)
            assertThat(byTag(scene, "expert_confirm").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(byTag(scene, "expert_cancel").config.contains(SemanticsProperties.Disabled)).isTrue()
            send(scene, Key.Enter)
            assertThat(changed).isEqualTo(0)
            assertThat(cancelled).isEqualTo(2)
            pending = false
            render(scene)
            val submit = byTag(scene, "expert_confirm").config[SemanticsActions.OnClick].action!!
            check(submit())
            check(submit())
            assertThat(changed).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    @Test fun anExitLibraryWithHundredsOfMembersCanFindItsFolderAndCreateAChannelWithoutChangingTheTunnel() {
        val profiles = (1..600).map { ExpertProfile("p$it", "Кассета $it", "work", "SOCKS") }
        val sleeping = ExpertExit(
            "doze", "Резерв", "Запасной выход", ExitPhase.SLEEPING,
            profileId = "p600", canWake = true, folderId = "work"
        )
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), profiles = profiles, exits = listOf(sleeping),
                folders = listOf(ExpertFolder("work", "Редакция", members = profiles.map { it.id }))
            )
        )
        val sent = mutableListOf<ExpertIntent>()
        val scene = expertScene(760, 920, 1.25f) { ExpertExits(state, sent::add, Modifier.fillMaxSize()) }
        try {
            render(scene)
            fun hasTag(tag: String) = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            assertThat(hasTag("expert_exit_profile_p600")).isFalse()
            enterText(scene, "expert_exit_find", "нет такого")
            pressTag(scene, "exit_filter_reset")
            enterText(scene, "expert_exit_find", "600")
            assertThat(hasTag("expert_exit_profile_p600")).isTrue()
            assertThat(hasTag("expert_exit_profile_p1")).isFalse()
            screenshot(scene, "windows-expert-exit-filter")
            pressTag(scene, "expert_sleeping_only")
            click(scene, "Разбудить")
            assertThat(sent).containsExactly(ExpertIntent.WakeExit("doze"))
            sent.clear()
            pressTag(scene, "expert_sleeping_only")
            enterText(scene, "expert_exit_find", "")
            pressTag(scene, "expert_exit_sections")
            click(scene, "Папки · 1")
            pressTag(scene, "expert_folder_settings_work")
            pressTag(scene, "expert_folder_strategy")
            click(scene, "Задержка при выборе")
            pressTag(scene, "expert_folder_preferred_pick")
            enterText(scene, "choice_search", "Кассета 599")
            screenshot(scene, "windows-expert-folder-list")
            pressTag(scene, "choice:599")
            click(scene, "Автоматическая смена")
            pressTag(scene, "route-modal-save")
            val edit = sent.single() as ExpertIntent.EditPolicy
            assertThat(edit.policy.folderPolicies.single().preferredProfileId).isEqualTo("p599")
            assertThat(edit.policy.folderPolicies.single().selection)
                .isEqualTo(FolderSelection.LATENCY_AT_SELECTION)
            state = state.copy(draft = edit.policy, editReceipt = ExpertEditReceipt(requireNotNull(edit.requestId), null))
            render(scene)
            assertThat(hasTag("expert_folder_strategy")).isFalse()
            sent.clear()
            pressTag(scene, "expert_exit_sections")
            click(scene, "Каналы · 0")
            pressTag(scene, "expert_channel_add")
            enterText(scene, "expert_scope_search", "Кассета 600")
            screenshot(scene, "windows-expert-select-channel-owner")
            pressTag(scene, "expert_scope_profile_p600")
            enterText(scene, "expert_channel_name", "Переговоры")
            pressTag(scene, "route-modal-save")
            val append = sent.single() as ExpertIntent.EditPolicy
            val wire = append.policy.channels.single()
            assertThat(wire.owner).isEqualTo(PolicyScope.Profile("p600"))
            assertThat(wire.target).isEqualTo(PolicyTarget.CurrentExit)
            assertThat(wire.name).isEqualTo("Переговоры")
            state = state.copy(draft = append.policy, editReceipt = ExpertEditReceipt(requireNotNull(append.requestId), null))
            screenshot(scene, "windows-expert-channel-catalog")
            pressTag(scene, "expert_channel_row_" + wire.id)
            assertThat(hasTag("expert_channel_delete")).isTrue()
            pressTag(scene, "route-modal-cancel")
            assertThat(sent).hasSize(1)
        } finally {
            scene.close()
        }
    }

    @Test fun subscriptionPolicyNeverDeletesChangedMembershipOrRenamesAnUncommittedName() {
        val address = "https://list.invalid/test"
        val profile = ExpertProfile("member", "Запас", "owned", subscriptionUrl = address)
        val folder = ExpertFolder("owned", "Редакция", address, listOf("member"))
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), profiles = listOf(profile), folders = listOf(folder)))
        val removed = mutableListOf<FolderRemoval>()
        val renamed = mutableListOf<String>()
        val scene = expertScene(690, 790) {
            ExpertExits(
                state, { error("Unexpected policy change") }, Modifier.fillMaxSize(),
                onRenameFolder = { _, name -> renamed += name },
                onDeleteFolder = {
                    removed += it
                    "Не удалось удалить подписку"
                },
                onRefreshSubscription = { "Обновление не требуется" }
            )
        }
        try {
            render(scene)
            pressTag(scene, "expert_folder_settings_owned")
            enterText(scene, "expert_subscription_name", " Новая ")
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(renamed).isEmpty()
            click(scene, "Вернуть имя")
            pressTag(scene, "expert_subscription_delete")
            screenshot(scene, "windows-expert-folder-remove")
            state = state.copy(
                profiles = listOf(profile, profile.copy(id = "fresh", name = "Новый")),
                folders = listOf(folder.copy(members = listOf("member", "fresh")))
            )
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Удалить подписку?")
            assertThat(removed).isEmpty()
            pressTag(scene, "expert_subscription_delete")
            pressTag(scene, "library_confirm_delete")
            assertThat(removed.single().profileIds).containsExactly("member", "fresh").inOrder()
            assertThat(nodes(scene).flatMap(::texts)).contains("Не удалось удалить подписку")
            assertThat(renamed).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun aLiveMemberOnlyShowsBranchesAndSettingsForItsPhysicalExit() {
        val folder = PolicyTarget.Folder("group", routeScope = null)
        val channel = PolicyChannel("mail", "Почта", PolicyScope.Device, folder)
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode("one", title = "Через канал", target = PolicyTarget.Channel(channel.id)),
                    PolicyNode("two", title = "В папку", target = folder),
                    PolicyNode("three", title = "Вне папки", target = PolicyTarget.Profile("de")),
                )
            ),
            channels = listOf(channel),
        )
        val via = ExpertExit(
            "primary", "Берлин", "Почта · База", ExitPhase.READY, profileId = "de",
            folderId = "group", channelId = channel.id, canSleep = true
        )
        val member = via.copy(id = "member", targetDescription = "База", channelId = null, chosen = true)
        val standalone = via.copy(id = "alone", targetDescription = "Отдельный конфиг", channelId = null, folderId = null)
        var state by mutableStateOf(
            ExpertUiState(
                policy, applied = policy,
                profiles = listOf(ExpertProfile("de", "Берлин", folderId = "group")),
                folders = listOf(ExpertFolder("group", "База", members = listOf("de"))),
                exits = listOf(via, member, standalone)
            )
        )
        val intents = mutableListOf<ExpertIntent>()
        val scene = expertScene(940, 1150) { ExpertExits(state, intents::add, Modifier.fillMaxSize()) }
        fun visible() = nodes(scene).flatMap(::texts)
        fun branches(title: String) {
            assertThat(visible().filter { it in setOf("Через канал", "В папку", "Вне папки") }.distinct()).containsExactly(title)
        }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            branches("Через канал")
            click(scene, "Настроить холодный старт и сон канала")
            byTag(scene, "expert_channel_name")
            pressTag(scene, "route-modal-cancel")
            state = state.copy(draft = policy.copy(channels = emptyList()))
            render(scene)
            assertThat(visible().none { it.startsWith("Настроить холодный старт") }).isTrue()
            assertThat(visible().joinToString()).contains("Канала уже нет в черновике")
            pressTag(scene, "route-modal-save")
            state = state.copy(draft = policy)
            render(scene)
            pressTag(scene, "expert_live_member")
            branches("В папку")
            screenshot(scene, "windows-expert-folder-physical")
            click(scene, "Настроить холодный старт папки")
            assertThat(visible()).contains("Политика папки")
            pressTag(scene, "route-modal-cancel")
            state = state.copy(folders = emptyList())
            render(scene)
            assertThat(visible().none { it.startsWith("Настроить холодный старт") }).isTrue()
            assertThat(visible().joinToString()).contains("Папки уже нет в библиотеке")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "expert_live_alone")
            branches("Вне папки")
            click(scene, "Настроить холодный старт конфига")
            byTag(scene, "exit_cold")
            pressTag(scene, "route-modal-cancel")
            state = state.copy(profiles = emptyList())
            render(scene)
            assertThat(visible().none { it.startsWith("Настроить холодный старт") }).isTrue()
            assertThat(visible().joinToString()).contains("Конфига уже нет в библиотеке")
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun liveSleepWakeAndRecoveryBelongToOneInstanceAndRespectPendingWork() {
        val ready = ExpertExit(
            "primary", "Берлин", "База", ExitPhase.READY, profileId = "de",
            folderId = "group", canSleep = true
        )
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), exits = listOf(ready),
                profiles = listOf(ExpertProfile("de", "Берлин", folderId = "group")),
                folders = listOf(ExpertFolder("group", "База"))
            )
        )
        val intents = mutableListOf<ExpertIntent>()
        val scene = expertScene(680, 865, 1.15f) { ExpertExits(state, intents::add, Modifier.fillMaxSize()) }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            pressTag(scene, "exit_sleep")
            assertThat(intents).containsExactly(ExpertIntent.SleepExit(ready.id))
            val sleeping = ready.copy(phase = ExitPhase.SLEEPING, canSleep = false, canWake = true)
            state = state.copy(exits = listOf(sleeping), busy = true)
            render(scene)
            assertThat(byTag(scene, "exit_wake").config.contains(SemanticsProperties.Disabled)).isTrue()
            state = state.copy(busy = false)
            render(scene)
            pressTag(scene, "exit_wake")
            state = state.copy(exits = listOf(sleeping.copy(phase = ExitPhase.DEGRADED)))
            render(scene)
            assertThat(texts(byTag(scene, "exit_wake"))).contains("Восстановить выход")
            pressTag(scene, "exit_wake")
            assertThat(intents).containsExactly(
                ExpertIntent.SleepExit(ready.id), ExpertIntent.WakeExit(ready.id),
                ExpertIntent.WakeExit(ready.id)
            ).inOrder()
            state = state.copy(exits = listOf(sleeping.copy(id = "different")))
            render(scene)
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_wake" }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun anExitShowsOnlyItsOwnHistoryAndSendsPayloadFreeExamplesToTheMap() {
        val exit = ExpertExit("primary", "Редакция", "База", ExitPhase.READY, profileId = "p", activeFlows = 1)
        val flow = ExpertConnection(
            "5", "Телефон", "work.example", "tcp", "По правилу", "",
            exitId = "primary", destinationPort = 443, active = true, startedAtMs = 5000,
            inspection = FlowInspection("YQ==", payloadAvailable = true)
        )
        val other = flow.copy(id = "6", exitId = "secondary", destination = "other.example")
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), profiles = listOf(ExpertProfile("p", "Офис")),
                exits = listOf(exit), connections = listOf(flow, other)
            )
        )
        var selected: ExpertConnection? = null
        val scene = expertScene(790, 820) {
            ExpertExits(state, { error("Unexpected action: $it") }, Modifier.fillMaxSize(), onSimulate = { row, recorded ->
                check(recorded)
                selected = row
            })
        }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_sleep" }).isFalse()
            screenshot(scene, "windows-expert-live-exit")
            pressTag(scene, "exit_history")
            assertThat(texts(byTag(scene, "flow_history_item_0"))).contains("work.example:443")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("other.example:443")
            state = state.copy(historyChange = 1, connections = listOf(flow))
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_history_list" }).isFalse()
            pressTag(scene, "exit_history")
            pressTag(scene, "flow_history_item_0")
            click(scene, "Показать путь")
            assertThat(selected).isEqualTo(flow.copy(inspection = null))
        } finally {
            scene.close()
        }
    }

    @Test fun aShortExpertWorkspaceDismissesOnlyTheCurrentStopAndShowsTheActualBoundary() {
        val commands = mutableListOf<ExpertIntent>()
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), phase = ExpertPhase.RUNNING, desiredEnabled = true,
                administrator = true, tunnelIdentity = "old", tunnelHealth = ExpertTunnelHealth.HEALTHY,
                protection = ExpertProtection(systemGuardEnforced = true), reducedMotion = true
            )
        )
        val scene = expertScene(652, 410, 1.4f) { DesktopExpert(state, commands::add) }
        fun lever() {
            val control = nodes(scene).single { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Постоянный туннель") }
            }
            check(control.config[SemanticsActions.OnClick].action!!.invoke())
            render(scene)
        }
        try {
            render(scene)
            lever()
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("останется включённой") }).isTrue()
            screenshot(scene, "windows-expert-confirm-stop-held")
            state = state.copy(tunnelIdentity = "new", protection = ExpertProtection(systemGuardEnforced = false))
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Остановить управление сетью?")
            lever()
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("может идти напрямую") }).isTrue()
            pressTag(scene, "expert_cancel")
            assertThat(commands).isEmpty()
            lever()
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(ExpertIntent.Stop)
        } finally {
            scene.close()
        }
    }

    @Test fun anEmptyRailAddsOnceAndAnEmptySearchCanAlwaysReturnToTheLibrary() {
        val blank = ExpertUiState(NetworkPolicy())
        val populated = blank.copy(profiles = listOf(ExpertProfile("work", "Офис")))
        var state by mutableStateOf(blank)
        var added = 0
        val scene = expertScene(302, 470, 1.25f) {
            Column(Modifier.fillMaxSize()) {
                ExpertLibraryRail(state, { error("Unexpected navigation") }) { added++ }
            }
        }
        try {
            render(scene)
            pressTag(scene, "expert_library_add")
            assertThat(added).isEqualTo(1)
            state = populated
            render(scene)
            enterText(scene, "expert_library_query", "Дома")
            assertThat(nodes(scene).flatMap(::texts)).contains("Ничего не найдено")
            click(scene, "Сбросить поиск")
            assertThat(nodes(scene).flatMap(::texts)).contains("Офис")
            enterText(scene, "expert_library_query", "Дома")
            state = blank
            render(scene)
            state = populated
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).contains("Офис")
        } finally {
            scene.close()
        }
    }

    @Test fun openingAReferenceShowsTheOwnerAndTheListDoesNotComposeHundredsAtOnce() {
        val folder = PolicyScope.Folder("eu")
        val tree = PolicyTree(
            folder,
            (1..150).map { index ->
                PolicyNode("n$index", title = "Ветка $index", target = PolicyTarget.Profile("de"))
            }
        )
        val profile = ExpertProfile("de", "Берлин")
        val state = ExpertUiState(
            NetworkPolicy(trees = listOf(tree)), profiles = listOf(profile),
            folders = listOf(ExpertFolder("eu", "База")),
            exits = listOf(
                ExpertExit("primary", "Берлин", "Отдельный конфиг", ExitPhase.READY, profileId = "de")
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        var opened = 0
        val scene = expertScene(812, 970) {
            ExpertExits(state, commands::add, Modifier.fillMaxSize(), openRoutes = { opened++ })
        }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            val initial = nodes(scene).flatMap(::texts)
            assertThat(initial).contains("Ветка 6")
            assertThat(initial).doesNotContain("Ветка 7")
            pressTag(scene, "exit_references_more")
            assertThat(nodes(scene).flatMap(::texts)).contains("Ветка 7")
            pressTag(scene, "exit_reference_6")
            assertThat(commands).containsExactly(ExpertIntent.SelectScope(folder))
            assertThat(opened).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    @Test fun aNarrowSideLibraryOpensTheExactProfileAndDoesNotMutateASubscription() {
        val commands = mutableListOf<ExpertIntent>()
        val copies = mutableListOf<String>()
        val url = "https://list.invalid/private"
        val state = ExpertUiState(
            NetworkPolicy(), administrator = true, reducedMotion = true,
            profiles = listOf(ExpertProfile("p1", "Персональный"), ExpertProfile("p2", "Читаю", "feeds", subscriptionUrl = url)),
            folders = listOf(ExpertFolder("feeds", "Подборка", url, listOf("p2")))
        )
        val scene = expertScene(614, 650, 1.2f) {
            DesktopExpert(state, commands::add, onCopyProfile = {
                copies.add(it)
                "p3"
            })
        }
        try {
            render(scene)
            pressTag(scene, "library_open")
            screenshot(scene, "windows-expert-compact-library")
            click(scene, "Персональный")
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).contains("Холодный старт конфига")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "workspace_library" }).isTrue()
            pressTag(scene, "exit_cold")
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "route-modal-stay")
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "route-modal-discard")
            pressTag(scene, "library_open")
            click(scene, "Читаю")
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).contains("Конфиг подписки")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains(url) }).isFalse()
            screenshot(scene, "windows-expert-compact-subscription")
            val copy = nodes(scene).last { "Скопировать себе" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            check(copy.config[SemanticsActions.OnClick].action!!.invoke())
            render(scene)
            assertThat(copies).containsExactly("p2")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Конфиг подписки")
            assertThat(commands).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun guardDamagedChoiceKeepsTheObservedFiltersAndAllowsInspectionWithoutConsent() {
        val commands = mutableListOf<ExpertIntent>()
        val broken = ExpertProtection(
            observed = ProtectionState.OFF,
            explanation = WindowsGuardPreference.UNKNOWN,
            preferenceKnown = false,
        )
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), administrator = true, protection = broken))
        val scene = expertScene(790, 710, 1.25f) { DesktopExpert(state, { commands.add(it) }) }
        try {
            render(scene)
            pressTag(scene, "expert_tools_open")
            pressTag(scene, "expert_protection_open")
            val labels = nodes(scene).flatMap(::texts)
            assertThat(labels.any { it.contains("Не удалось прочитать настройку") }).isTrue()
            assertThat(labels).contains(broken.explanation)
            screenshot(scene, "windows-expert-guard-damaged")
            pressTag(scene, "guard_inspect")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard)
            pressTag(scene, "guard_restore")
            state = state.copy(protection = broken.copy(preferenceKnown = true, explanation = "Состояние прочитано"))
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_confirm" }).isFalse()
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "guard_restore" }).isFalse()
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard)
        } finally {
            scene.close()
        }
    }

    @Test fun guardInspectionNeedsNoConsentAndCannotStopExpertOrOfferAnAccidentalRecovery() {
        val commands = mutableListOf<ExpertIntent>()
        val active = ExpertProtection(systemGuardEnforced = true, explanation = "Windows удерживает трафик", checkedAt = "09:22:05")
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), phase = ExpertPhase.RUNNING, desiredEnabled = true,
                administrator = true, tunnelIdentity = "t1", protection = active
            )
        )
        val scene = expertScene(820, 620, 1.25f) { DesktopExpert(state, { commands.add(it) }) }
        try {
            render(scene)
            pressTag(scene, "expert_tools_open")
            pressTag(scene, "expert_protection_open")
            pressTag(scene, "guard_inspect")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Снять защиту")
            screenshot(scene, "windows-expert-guard-active")
            pressTag(scene, "guard_restore")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("соединения через его туннель прервутся") }).isTrue()
            screenshot(scene, "windows-expert-guard-stop")
            pressTag(scene, "expert_cancel")
            pressTag(scene, "guard_restore")
            state = state.copy(tunnelIdentity = "t2")
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_confirm" }).isFalse()
            pressTag(scene, "guard_restore")
            state = state.copy(protection = active.copy(checkedAt = "09:22:11"))
            render(scene)
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard, ExpertIntent.DisableSystemGuard).inOrder()
            state = state.copy(
                phase = ExpertPhase.STOPPED, desiredEnabled = false, tunnelIdentity = null,
                protection = ExpertProtection(observed = ProtectionState.OFF)
            )
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "guard_restore" }).isFalse()
            pressTag(scene, "guard_enable")
            screenshot(scene, "windows-expert-guard-enable")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("сразу заблокирует") }).isTrue()
            pressTag(scene, "expert_confirm")
            assertThat(commands.last()).isEqualTo(ExpertIntent.EnableSystemGuard)
            state = state.copy(protection = state.protection.copy(changing = true))
            render(scene)
            assertThat(byTag(scene, "guard_enable").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(byTag(scene, "guard_inspect").config.contains(SemanticsProperties.Disabled)).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun protectionCanBeCheckedAndRecoveredEvenIfTheWorkspaceIsUnreadable() {
        val commands = mutableListOf<ExpertIntent>()
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), workspaceReady = false, workspaceError = "Повреждён файл",
                protection = ExpertProtection(requested = true, checkedAt = "11:24:49")
            )
        )
        val scene = expertScene(780, 575, 1.5f) { DesktopExpert(state, { commands.add(it) }) }
        try {
            render(scene)
            pressTag(scene, "guard_without_workspace")
            pressTag(scene, "guard_inspect")
            assertThat(byTag(scene, "guard_restore").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "guard_enable" }).isFalse()
            state = state.copy(administrator = true, protection = state.protection.copy(failure = "Не удалось удалить фильтры"))
            screenshot(scene, "windows-expert-guard-recovery")
            pressTag(scene, "guard_details")
            assertThat(nodes(scene).flatMap(::texts)).contains("Другой VPN и корпоративная сеть")
            screenshot(scene, "windows-expert-guard-limits")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "guard_restore")
            assertThat(nodes(scene).flatMap(::texts)).contains("Вернуть обычный доступ?")
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard, ExpertIntent.RecoverSystemGuard).inOrder()
        } finally {
            scene.close()
        }
    }

    @Test fun exportHistoryAndDraftActionsHaveSeparateScopedConfirmations() {
        val commands = mutableListOf<ExpertIntent>()
        val saved = NetworkPolicy(revision = 8)
        val applied = saved.copy(revision = 7)
        val row = ExpertConnection("f", "Телефон", "local.example", "tcp", "По правилу", "", active = false)
        val url = "https://sub.example/private-value"
        val account = StoredGroup("base", "База", subscriptionUrl = url)
        val exit = StoredOutbound("a", "office", "socks", """{"type":"socks","tag":"office","server":"127.0.0.1","server_port":1}""")
        val item = StoredProfile("de", "Берлин", "JSON_PASTE", listOf(exit), exit.id, groupId = "base", subscriptionUrl = url)
        val library = StoredState(profiles = listOf(item), groups = listOf(account))
        var state by mutableStateOf(
            ExpertUiState(
                saved, applied = applied, appliedRevision = applied.revision,
                profiles = listOf(ExpertProfile(item.id, item.name, account.id, subscriptionUrl = url)),
                folders = listOf(ExpertFolder(account.id, account.name, url, listOf(item.id))),
                phase = ExpertPhase.RUNNING, connections = listOf(row), capabilities = PolicyControlCapabilities(true, true, true)
            )
        )
        val request = DesktopWorkspaceExport()
        val options = mutableListOf<ArchiveOptions>()
        val scene = expertScene(990, 770) {
            DesktopExpert(state, { event ->
                if (event == ExpertIntent.Export) {
                    request.review(DesktopArchiveOffer(library, visible = state) { error("No disk access") })
                } else {
                    commands.add(event)
                }
            })
            request.Dialog { offer, choice ->
                check(offer.matchesWorkspace(library, state))
                options.add(choice)
                commands.add(ExpertIntent.Export)
            }
        }
        try {
            render(scene)
            fun tool(tag: String) {
                pressTag(scene, "expert_tools_open")
                pressTag(scene, tag)
            }
            tool("expert_workspace_export")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("секреты конфигов") }).isTrue()
            assertThat(nodes(scene).flatMap(::texts).none { it.contains("private-value") }).isTrue()
            screenshot(scene, "windows-expert-workspace-secrets")
            pressTag(scene, "expert_export_cancel")
            assertThat(options).isEmpty()
            tool("expert_workspace_export")
            pressTag(scene, "archive_export_subscriptions")
            byTag(scene, "archive_export_detached")
            screenshot(scene, "windows-expert-workspace-detached")
            pressTag(scene, "expert_export_accept")
            assertThat(options).containsExactly(ArchiveOptions(true, false))
            tool("expert_workspace_import")
            tool("expert_clear_history")
            pressTag(scene, "expert_confirm")
            tool("expert_restore_draft")
            pressTag(scene, "expert_confirm")
            pressTag(scene, "expert_apply_saved")
            pressTag(scene, "expert_confirm")
            state = state.copy(
                draft = saved.copy(revision = 9),
                draftErrors = listOf("Открой ветку и выбери выход.", "Выбери рабочую папку.")
            )
            render(scene)
            pressTag(scene, "expert_draft_errors")
            screenshot(scene, "windows-expert-draft-problems")
            assertThat(nodes(scene).flatMap(::texts)).contains("Выбери рабочую папку.")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "expert_draft_cancel")
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(
                ExpertIntent.Export, ExpertIntent.Import, ExpertIntent.ClearConnectionHistory,
                ExpertIntent.RestoreAppliedToDraft, ExpertIntent.ApplySaved, ExpertIntent.DiscardDraft
            ).inOrder()
        } finally {
            scene.close()
        }
    }

    private fun click(scene: ImageComposeScene, text: String) {
        val node = nodes(scene).first { texts(it).contains(text) && it.config.getOrNull(SemanticsActions.OnClick) != null }
        node.config[SemanticsActions.OnClick].action!!.invoke()
        repeat(3) { scene.render(0).close() }
    }

    @Test fun shortWindowConfirmsTheExactScopeAndCanExcludeTemplatesOrSubscriptionLinks() {
        var contents by mutableStateOf(ArchiveContents(null, 3, 7, 2, 4, rules = 8))
        var options: ArchiveOptions? = null
        var dismissed = false
        val scene = expertScene(720, 320, 1.5f) {
            ArchiveExportDialog(contents, { dismissed = true }) { options = it }
        }
        try {
            render(scene)
            screenshot(scene, "windows-archive-all-short")
            pressTag(scene, "archive_export_choose")
            assertThat(options).isEqualTo(ArchiveOptions(true, true))
            // The chooser consumed this review. A second export starts from a fresh snapshot.
            contents = ArchiveContents(null, 3, 7, 2, 4, rules = 8)
            render(scene)
            pressTag(scene, "archive_export_subscriptions")
            pressTag(scene, "archive_export_templates")
            byTag(scene, "archive_export_detached")
            pressTag(scene, "archive_export_choose")
            assertThat(options).isEqualTo(ArchiveOptions(false, false))
            contents = ArchiveContents(null, 1, 2, 0, null, rules = 8)
            render(scene)
            assertThat(byTag(scene, "archive_export_choose").config.contains(SemanticsProperties.Disabled)).isTrue()
            pressTag(scene, "archive_export_templates")
            assertThat(byTag(scene, "archive_export_choose").config.contains(SemanticsProperties.Disabled)).isFalse()
            contents = ArchiveContents("Редакция", 1, 9, 0, null, rules = 8)
            render(scene)
            screenshot(scene, "windows-archive-folder-short")
            assertThat(texts(byTag(scene, "archive_export_scope")).joinToString()).contains("Редакция")
            pressTag(scene, "archive_export_cancel")
            assertThat(dismissed).isTrue()
        } finally {
            scene.close()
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
        try {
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
        } finally {
            scene.close()
        }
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

    private fun branchForWindow(id: String, title: String, index: Int, parent: String? = null) =
        PolicyNode(
            id, title = title, sortIndex = index, parentId = parent, target = PolicyTarget.Block,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("$id.example"))))
        )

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

    private fun screenshot(scene: ImageComposeScene, name: String) {
        repeat(3) { scene.render(0).close() }
        scene.render(0).use { image ->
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

/** The wide map keeps the same destinations under the brand menu. Other pages use the sidebar. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun openExpertNavigation(scene: ImageComposeScene): Boolean {
    fun find(node: SemanticsNode): SemanticsNode? {
        if ((
                node.config.getOrNull(SemanticsProperties.TestTag) == "expert_tools_open" ||
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Инструменты ▾" } ||
                    "Инструменты" in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                ) &&
            node.config.getOrNull(SemanticsActions.OnClick) != null
        ) {
            return node
        }
        return node.children.firstNotNullOfOrNull(::find)
    }
    val menu = scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) } ?: return false
    menu.config[SemanticsActions.OnClick].action!!.invoke()
    repeat(6) { scene.render(it * 75_000_000L).close() }
    return true
}
