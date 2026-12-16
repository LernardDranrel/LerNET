package app.lernet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.desktop.expert.BranchBoard
import app.lernet.desktop.expert.BranchChrome
import app.lernet.desktop.expert.BranchCommands
import app.lernet.desktop.expert.BranchOptions
import app.lernet.desktop.expert.BranchSelection
import app.lernet.desktop.expert.DesktopBranchWorkspace
import app.lernet.desktop.expert.DesktopRuleBranches
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.DestinationCountry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioBranchTest : StudioFixture() {
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun changingTheBranchSearchInvalidatesOldHitsEvenBeforeTheNextFrame() {
        fun rule(id: String) = PolicyNode(
            id, title = "Вход", target = PolicyTarget.Block,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("$id.office.example"))))
        )
        val tree = PolicyTree(PolicyScope.Device, listOf(rule("employees"), rule("guests")))
        val branches = DesktopRuleBranches(tree)
        val selected = mutableListOf<String?>()
        val scene = ImageComposeScene(966, 735, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopBranchWorkspace(
                    BranchBoard(
                        tree,
                        branches = branches,
                        targetName = { "Блок" },
                        inactiveReason = { null },
                    ),
                    BranchSelection(null, onSelect = { selected += it?.id }),
                    commands = BranchCommands(
                        canAdd = { true },
                        add = {},
                        move = { _, _ -> },
                        arrange = {},
                        edit = {},
                    ),
                    chrome = BranchChrome(scopePicker = {}, inspector = { _, _, _, _ -> }),
                    options = BranchOptions(compilePacket = { error("Unrequested test") }),
                )
            }
        }
        try {
            fun open() {
                scene.invokeTag("branch-workspace-menu")
                scene.invokeTag("branch-search")
            }
            fun show(term: String) {
                scene.changeText("branch-search-field", term)
                repeat(5) { scene.frame() }
            }
            repeat(5) { scene.frame() }
            open()
            show("office.example")
            val old = scene.action("branch-search-result:employees")
            scene.changeText("branch-search-field", "guests.")
            old()
            assertTrue(selected.isEmpty())
            repeat(5) { scene.frame() }
            val guest = scene.action("branch-search-result:guests")
            scene.frame("windows-branch-search-verified")
            scene.action("branch-search-close")()
            guest()
            assertTrue(selected.isEmpty())
            repeat(5) { scene.frame() }
            open()
            show("office.example")
            val guests = scene.action("branch-search-result:guests")
            guests()
            guests()
            assertEquals(listOf("guests"), selected)
            repeat(5) { scene.frame() }
            open()
            show("employees.")
            val retired = scene.action("branch-search-result:employees")
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            retired()
            assertEquals(listOf("guests", "employees"), selected)
        } finally {
            scene.close()
        }
    }

    @Test
    fun aBranchWithTheSameLabelStaysBoundToTheCurrentPolicy() {
        val rule = PolicyNode("desk", title = "Приложения", target = PolicyTarget.Block)
        val tree = PolicyTree(PolicyScope.Device, listOf(rule))
        val branches = DesktopRuleBranches(tree)
        val selected = mutableListOf<Pair<Int, String?>>()
        val revision = mutableStateOf(1)
        val scene = ImageComposeScene(960, 720, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val shown = revision.value
                DesktopBranchWorkspace(
                    BranchBoard(
                        tree,
                        branches = branches,
                        targetName = { "Блок" },
                        inactiveReason = { null },
                    ),
                    BranchSelection(null, onSelect = { selected += shown to it?.id }),
                    commands = BranchCommands(
                        canAdd = { true },
                        add = {},
                        move = { _, _ -> },
                        arrange = {},
                        edit = {},
                    ),
                    chrome = BranchChrome(scopePicker = {}, inspector = { _, _, _, _ -> }),
                    options = BranchOptions(compilePacket = { error("Unrequested test") }),
                )
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("branch-list-open")
            scene.tag("branch-list-node:desk")
            revision.value = 2
            Snapshot.sendApplyNotifications()
            repeat(4) { scene.frame() }
            scene.invokeTag("branch-list-node:desk")
            assertEquals(listOf(2 to "desk"), selected)
        } finally {
            scene.close()
        }
    }

    @Test fun editingTheActiveWindowsProcessConditionPreservesSpacesAndRejectsAnAccidentalPath() {
        val conditions = mutableStateOf(RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.PROCESS))))
        val scene = ImageComposeScene(690, 776, Density(1f, 1.2f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteConditionsEditor(conditions.value, { conditions.value = it }, ConditionKind.entries)
                    }
                }
            }
        }
        try {
            fun input(value: String) {
                assertTrue(scene.tag("pattern_input").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
                repeat(4) { scene.frame() }
            }
            repeat(4) { scene.frame() }
            scene.press("pattern_add")
            input("C:\\Program Files\\Work App.exe")
            assertTrue(scene.tag("pattern_apply").config.contains(SemanticsProperties.Disabled))
            scene.frame("windows-process-path")
            input("Beta.exe")
            assertFalse(scene.tag("pattern_apply").config.contains(SemanticsProperties.Disabled))
            input("Work App.exe\nTools, Ltd.exe")
            scene.invokeTag("pattern_apply")
            assertEquals(listOf("Work App.exe", "Tools, Ltd.exe"), conditions.value.blocks.single().values)
            scene.invokeTag("pattern_value_1")
            scene.invokeTag("pattern_except_true")
            scene.invokeTag("pattern_apply")
            scene.frame("windows-process-and-or")
            scene.invokeTag("condition-split-0")
            scene.invokeTag("condition-split-accept")
            assertEquals(MatchJoin.AND, conditions.value.join)
            assertEquals(listOf("!Tools, Ltd.exe"), conditions.value.blocks.last().values)
        } finally {
            scene.close()
        }
    }

    @Test fun geoRulesAndTheObservedCountryAreDifferentChoicesOnWindows() {
        val rule = mutableStateOf(ConditionBlock(ConditionKind.GEOIP))
        val localOnly = mutableStateOf(ConditionBlock(ConditionKind.PRIVATE, listOf("private")))
        val fact = mutableStateOf<String?>(null)
        val scene = ImageComposeScene(670, 692, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteConditionBlockEditor(rule.value, { rule.value = it }, {})
                        RouteConditionBlockEditor(localOnly.value, { localOnly.value = it }, {})
                        DestinationCountry(fact.value) { fact.value = it }
                    }
                }
            }
        }
        try {
            fun find(value: String) {
                scene.tag("country_query").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value))
                repeat(4) { scene.frame() }
            }
            repeat(4) { scene.frame() }
            scene.press("country_!private")
            assertEquals(listOf("!private"), localOnly.value.values)
            scene.press("country_open")
            find("Нидерланды")
            scene.invokeTag("country_item_nl")
            scene.invokeTag("country_mode_EXCLUDE")
            find("ОАЭ")
            scene.invokeTag("country_item_ae")
            scene.frame("windows-country-catalog")
            scene.invokeTag("country_apply")
            assertEquals(listOf("nl", "!ae"), rule.value.values)
            scene.invokeTag("country_fact")
            find("DE")
            scene.invokeTag("country_item_de")
            assertEquals("DE", fact.value)
        } finally {
            scene.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun keepingABranchIsTheDefaultAndAnEarlierChoiceDoesNotSurviveCancellation() {
        val draft = StoredRule("work", "p", sortIndex = 0, title = "Работа", domains = listOf("private.example"))
        val rows = listOf(
            draft, StoredRule("files", "p", "work", 0, domains = listOf("docs.example")),
            StoredRule("tail", "p", "work", 1, action = "BLOCK"), StoredRule("default", "p", sortIndex = 1)
        )
        val edits = mutableListOf<Pair<StoredRule, Boolean>>()
        val scene = ImageComposeScene(690, 590, Density(1f, 1.4f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RouteRuleEditor(
                    draft, rows, false, { error("Editor lost its draft") }, { error("Unexpected save") },
                    onReplace = { updated, keep -> edits += updated to keep }
                )
            }
        }
        try {
            repeat(6) { scene.frame() }
            scene.invokeTag("route_convert_branch")
            scene.invokeTag("route_outcome_direct")
            scene.invokeTag("route-modal-save")
            scene.frame("windows-route-existing-fork")
            scene.invokeTag("route_keep_branch")
            scene.frame("windows-route-remove-fork")
            scene.invokeTag("route_loss_stay")
            assertTrue(edits.isEmpty())
            scene.invokeTag("route-modal-save")
            scene.invokeTag("route_loss_accept")
            assertEquals(draft.copy(action = "DIRECT") to true, edits.single())
        } finally {
            scene.close()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun aFirstNamedConnectionCanBeCreatedOnWindowsAndEscDoesNotLoseIt() {
        val original = StoredRule("start", "p", sortIndex = 0, title = "Чат", domains = listOf("chat.example"))
        val saved = mutableListOf<StoredRule>()
        var closed = false
        val scene = ImageComposeScene(662, 638, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RouteRuleEditor(original, listOf(original), false, { closed = true }, { saved += it })
            }
        }
        try {
            repeat(6) { scene.frame() }
            scene.invokeTag("route_mode_NAMED")
            assertTrue(scene.tag("route-modal-save").config.contains(SemanticsProperties.Disabled))
            assertTrue(
                scene.tag("route_channel_name").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("  Второй выход  "))
            )
            repeat(6) { scene.frame() }
            scene.invokeTag("route_outcome_direct")
            scene.invokeTag("route_outcome_proxy")
            assertEquals("  Второй выход  ", scene.tag("route_channel_name").config[SemanticsProperties.EditableText].text)
            assertTrue(scene.tag("route_title").config[SemanticsActions.RequestFocus].action!!.invoke())
            repeat(5) { scene.frame() }
            scene.sendKeyEvent(
                KeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyDown
                )
            )
            scene.sendKeyEvent(
                KeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyUp
                )
            )
            repeat(5) { scene.frame() }
            assertTrue(!closed && saved.isEmpty())
            scene.frame("windows-route-cancel")
            scene.invokeTag("route-modal-stay")
            scene.invokeTag("route-modal-save")
            assertEquals(original.copy(pipeName = "Второй выход"), saved.single())
        } finally {
            scene.close()
        }
    }

    @Test fun theDesktopRuleEditorMovesByConditionAndReusesAChannelBeyondTheFirstPage() {
        val draft = StoredRule("start", "p", sortIndex = 0, title = "Сервис", domains = listOf("mine.example"), pipeName = "Офис")
        val cases = (1..600).map {
            StoredRule(
                "case$it", "p", sortIndex = it, title = "Работа", domains = listOf("move$it.example"),
                pipeName = if (it <= 36) "Сеть $it" else ""
            )
        }
        val saved = mutableListOf<StoredRule>()
        val scene = ImageComposeScene(730, 780, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                RouteRuleEditor(draft, listOf(draft) + cases, false, { error("unexpected cancel") }, { saved += it })
            }
        }
        try {
            fun input(tag: String, value: String) {
                val set = scene.tag(tag).config[SemanticsActions.SetText].action!!
                assertTrue(set(AnnotatedString(value)))
                repeat(5) { scene.frame() }
            }
            repeat(5) { scene.frame() }
            scene.invokeTag("route_parent")
            input("route_parent_search", "MOVE600.example")
            scene.frame("windows-route-parent-600")
            scene.invokeTag("route_parent:case600")
            assertTrue(scene.label("route_parent_detail").contains("move600.example"))
            scene.invokeTag("route_channel_existing")
            input("route_channel_search", "Сеть 36")
            scene.frame("windows-route-channel-36")
            scene.invokeTag("route_channel_option")
            scene.invokeTag("route-modal-save")
            assertEquals("case600", saved.single().parentId)
            assertEquals("Сеть 36", saved.single().pipeName)
            assertEquals(draft.domains, saved.single().domains)
        } finally {
            scene.close()
        }
    }
}
