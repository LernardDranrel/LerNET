package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.desktop.DesktopModeTabs
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.routing.BoardShift
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.fitPcbCamera
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertBoardRenderTest : ExpertRenderFixture() {
    @OptIn(InternalComposeUiApi::class)
    private inner class BoardSearch {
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
                DesktopExpert(
                    state,
                    intents::add,
                    chrome = DesktopExpertChrome(topChrome = { DesktopModeTabs(true, {}) }),
                )
            }
        }

        private fun fitAndFold() {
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
        }

        private fun verifySearch() {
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
        }

        fun verify() {
            try {
                fitAndFold()
                verifySearch()
            } finally {
                scene.close()
            }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private inner class Mounting {
        val domain = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("desk.example"))))
        val rules = (1..5).map { PolicyNode("n$it", sortIndex = it, title = "Ветка $it", conditions = domain) }
        var tree by mutableStateOf(PolicyTree(PolicyScope.Device, rules))
        var selected by mutableStateOf<String?>("n2")
        val changes = mutableListOf<BoardShift>()
        val scene = ImageComposeScene(780, 578, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RuleBranchMap(
                    BranchMapModel(
                        tree,
                        branches = DesktopRuleBranches(tree),
                        targetName = { "Напрямую" },
                        inactiveReason = { null },
                        channels = emptyList(),
                    ),
                    BranchMapView(
                        null,
                        selectedId = selected,
                        expanded = emptySet(),
                        collapsedOrigin = false,
                        cameraRequest = 0,
                        selectedChannel = null,
                    ),
                    actions = BranchMapActions(
                        select = { selected = it?.id },
                        fold = {},
                        move = { key, point ->
                            check(key == "n2")
                            changes += requireNotNull(point.shift)
                            tree = tree.copy(positions = tree.positions + (key to point))
                        },
                        openChannel = {},
                        arrange = {},
                    ),
                    preview = BranchMapPreview(highlighted = emptySet(), packet = null),
                    tools = BranchMapTools(layoutEnabled = true, selectionActions = { _, _ -> }),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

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

        private fun verifyBoardMotion() {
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
        }

        fun verify() {
            try {
                verifyBoardMotion()
            } finally {
                scene.close()
            }
        }
    }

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
        Mounting().verify()
    }

    @Test fun overviewAimsAndDragsAcrossTheWholeBoardWithoutChangingTheDraft() {
        val domain = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("office.example"))))
        val rules = (1..5).map { PolicyNode("n$it", sortIndex = it, title = "Ветка $it", conditions = domain) }
        val state = ExpertUiState(NetworkPolicy(device = PolicyTree(PolicyScope.Device, rules)), reducedMotion = true)
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1166, 724, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(
                    state,
                    intents::add,
                    chrome = DesktopExpertChrome(topChrome = { DesktopModeTabs(true, {}) }),
                )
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
        BoardSearch().verify()
    }
}
