package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.ExpertTemplatePicker
import app.lernet.ui.controls.TemplateAction
import app.lernet.ui.controls.TemplateChoices
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertChannelRenderTest : ExpertRenderFixture() {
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
                        TemplateChoices(
                            choices,
                            selectedId = "home",
                            protectedId = "work",
                            catalog = listOf(version),
                        ),
                        enabled = true,
                        onChange = {
                            sent += it
                            null
                        },
                        compact = true,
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
}
