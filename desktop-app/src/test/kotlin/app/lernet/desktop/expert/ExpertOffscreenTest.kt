package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.desktop.DesktopModeTabs
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.review.expertActionFixture
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.TemplateAction
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertOffscreenTest : ExpertRenderFixture() {
    private inner class PageNavigation {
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

        private fun open(title: String) {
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
        }

        private fun verifyEvents() {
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

        private fun verifyBoard() {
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

        fun verify() {
            try {
                screenshot(scene, "overview")
                assertThat(nodes(scene).any { texts(it).contains("Общий") }).isTrue()
                listOf("Схема", "Проверка пути", "Пульт", "Выходы", "Диагностика", "Защита и DNS").forEach { title ->
                    open(title)
                    if (title == "Диагностика") verifyEvents()
                    if (title == "Схема") verifyBoard()
                }
                assertThat(intents).isEmpty()
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `all desktop expert pages render without starting network`() {
        PageNavigation().verify()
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
                        state,
                        intents::add,
                        chrome = DesktopExpertChrome(
                            topChrome = { DesktopModeTabs(true, {}, reducedMotion = true) },
                        ),
                        onTemplateChange = {
                            chosen += it
                            state = state.copy(selectedTemplateId = "work", saved = work, draft = work)
                            null
                        },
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
