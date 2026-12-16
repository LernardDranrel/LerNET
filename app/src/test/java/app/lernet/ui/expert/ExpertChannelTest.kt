package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertChannelTest : ExpertScreenFixture() {
    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aDetachedBranchFindsItsParentByConditionAndUsesTheExactValidatedDraft() {
        val closed = PolicyNode(
            "work", title = "Работа", protected = true, conditions = host("office.example"),
            target = PolicyTarget.Block
        )
        val node = PolicyNode("child", title = "Документы", conditions = host("docs.example"), detached = true)
        val branch = PolicyTree(PolicyScope.Device, listOf(closed, node))
        val policy = NetworkPolicy(device = branch)
        var edited: NetworkPolicy? = null
        var dismissed = false
        rule.setContent {
            FixtureTheme {
                ExpertRuleEditor(
                    node, PolicyScope.Device, bundle, policy,
                    { _, draft ->
                        edited = draft
                        null
                    }, { dismissed = true }
                )
            }
        }
        rule.onNodeWithTag("expert_branch_detached").performScrollTo().assertIsOn()
        rule.onNodeWithTag("route_parent").performScrollTo().performClick()
        rule.onNodeWithTag("route_parent_search").performTextReplacement("office")
        rule.onNodeWithTag("route_parent:work").assertIsDisplayed()
        capture("android-expert-find-parent.png", true)
        rule.onNodeWithTag("route_parent:work").performClick()
        rule.onNodeWithTag("expert_rule_cancel").performClick()
        rule.onNodeWithTag("expert_edit_stay").assertIsDisplayed()
        capture("android-expert-unsaved.png", true)
        rule.onNodeWithTag("expert_edit_stay").performClick()
        rule.onNodeWithTag("route_parent").performScrollTo().assertIsDisplayed()
        capture("android-expert-reparented.png", true)
        rule.runOnIdle {
            assertThat(dismissed).isFalse()
            assertThat(edited).isNull()
        }
        rule.onNodeWithTag("expert_rule_save_draft").performClick()
        rule.waitUntil(7_000) { edited != null }
        val nodes = requireNotNull(edited).device.nodes
        val moved = nodes.single { it.id == node.id }
        assertThat(moved.parentId).isEqualTo("work")
        assertThat(moved.detached).isFalse()
        assertThat(moved.target).isEqualTo(PolicyTarget.Block)
        assertThat(nodes.single { it.parentId == "work" && it.otherwise }.target).isEqualTo(PolicyTarget.Block)
    }

    @Test fun discardAndRestoreAreBoundToTheDraftAndIgnoreLiveCounters() {
        val policy = NetworkPolicy()
        val dirty = policy.copy(device = policy.device.copy(defaultTarget = PolicyTarget.Block))
        val runtime = mutableStateOf(
            ExpertRuntimeState(
                saved = policy, draft = dirty,
                appliedPolicy = policy, appliedRevision = 0
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        rule.setContent {
            FixtureTheme {
                Column(
                    Modifier.verticalScroll(
                        rememberScrollState()
                    )
                ) {
                    ExpertDraftActions(runtime.value, commands::add, bundle)
                }
            }
        }
        rule.onNodeWithTag("expert_discard").performScrollTo().performClick()
        rule.onNodeWithTag("expert_replace_draft").assertIsDisplayed()
        capture("android-expert-discard.png", true)
        rule.runOnIdle { runtime.value = runtime.value.copy(networkReason = "Wi-Fi") }
        rule.onNodeWithTag("expert_replace_draft").performClick()
        rule.onNodeWithTag("expert_restore").performScrollTo().performClick()
        rule.runOnIdle { runtime.value = runtime.value.copy(draft = dirty.copy(revision = 8)) }
        rule.onNodeWithTag("expert_replace_draft").assertDoesNotExist()
        rule.onNodeWithTag("expert_restore").performScrollTo().performClick()
        rule.onNodeWithTag("expert_replace_draft").performClick()
        rule.runOnIdle {
            assertThat(commands).containsExactly(ExpertIntent.DiscardDraft, ExpertIntent.RestoreAppliedToDraft).inOrder()
        }
    }

    @Test fun deletingAnExitClosesNoChannelThatWasConnectedAfterTheQuestionOpened() {
        val edited = PolicyChannel("wire", "Звонки", PolicyScope.Device, PolicyTarget.Block)
        val policy = NetworkPolicy(channels = listOf(edited))
        val current = mutableStateOf(policy)
        val memory = ExpertFormMemory()
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(edited, policy, bundle, memory, {}, current.value) { _, _ ->
                    error("No deletion allowed")
                }
            }
        }
        rule.onNodeWithTag("expert_channel_delete").performScrollTo().performClick()
        rule.onNodeWithTag("expert_channel_delete_confirm").assertIsEnabled()
        rule.runOnIdle {
            current.value = policy.copy(device = policy.device.copy(defaultTarget = PolicyTarget.Channel("wire")))
        }
        rule.onNodeWithTag("expert_channel_delete_confirm").assertIsNotEnabled()
        capture("android-expert-wire-changed.png", true)
        rule.onNodeWithTag("expert_channel_delete_cancel").performClick()
        rule.onNodeWithTag("expert_channel_delete").assertDoesNotExist()
        rule.onNodeWithTag("channel_source:0").performScrollTo().assertIsDisplayed()
    }

    @Test fun anExistingSharedExitKeepsItsFallbackAndTreeWhenItsPortIsSelectedAgain() {
        val profile = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.SOCKS5, "Резерв", "127.0.0.1", 1080))
        val library = bundle.copy(profiles = listOf(profile))
        val original = PolicyTarget.Profile(profile.id, routeScope = null, fallback = UnavailableFallback.DIRECT)
        val channel = PolicyChannel("wire", "Звонки", PolicyScope.Device, original)
        val policy = NetworkPolicy(channels = listOf(channel))
        val memory = ExpertFormMemory()
        var saved: NetworkPolicy? = null
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(channel, policy, library, memory, {}) { basis, next ->
                    assertThat(basis).isSameInstanceAs(policy)
                    saved = next
                    null
                }
            }
        }
        rule.onNodeWithTag("expert_target").performScrollTo().performClick()
        rule.onNode(hasText("Конфиг · Резерв") and isSelected()).performClick()
        rule.onNodeWithTag("expert_fallback_DIRECT").performScrollTo().assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("expert_channel_name").performScrollTo().performTextReplacement("Голос")
        capture("android-expert-wire-draft.png", true)
        rule.onNodeWithTag("expert_channel_save").performClick()
        rule.waitUntil(6_000) { saved != null }
        val result = checkNotNull(saved)
        assertThat(result.channels).containsExactly(channel.copy(name = "Голос"))
        assertThat(result.trees).isEmpty()
    }

    @Test fun aChannelCanLinkToANeighbourButNeverBackToAnUpstreamInput() {
        val owner = PolicyScope.Device
        val edited = PolicyChannel("wire", "Выход", owner, PolicyTarget.Block)
        val first = PolicyChannel("source", "Вход", owner, PolicyTarget.Channel("wire"))
        val sink = PolicyChannel("next", "Резерв", owner, PolicyTarget.Block)
        val source = PolicyNode(
            "protected", conditions = host("mail.example"),
            protected = true, title = "Почта", target = PolicyTarget.Channel("source")
        )
        val policy = NetworkPolicy(device = PolicyTree(owner, listOf(source)), channels = listOf(edited, first, sink))
        val memory = ExpertFormMemory()
        var saved: NetworkPolicy? = null
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(edited, policy, bundle, memory, {}) { _, next ->
                    saved = next
                    null
                }
            }
        }
        rule.onNodeWithTag("channel_source:0").performScrollTo().performClick()
        rule.onNodeWithText("Откуда приходит трафик").assertIsDisplayed()
        capture("android-expert-channel-input.png", true)
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("expert_channel_delete").assertDoesNotExist()
        rule.onNodeWithTag("expert_target").performScrollTo().performClick()
        rule.onNodeWithText("Канал · Вход").assertDoesNotExist()
        rule.onNodeWithText("Напрямую").assertIsNotEnabled()
        capture("android-expert-wire-safety.png", true)
        rule.onNodeWithText("Канал · Резерв").performClick()
        rule.onNodeWithTag("expert_channel_save").performClick()
        rule.waitUntil(6_000) { saved != null }
        assertThat(saved!!.channels.first()).isEqualTo(edited.copy(target = PolicyTarget.Channel("next")))
    }

    @Test fun deletingAnUnlinkedChannelRequiresConfirmationAndACheckedWrite() {
        val edited = PolicyChannel("free", "Звонки", PolicyScope.Device, PolicyTarget.Block)
        val policy = NetworkPolicy(channels = listOf(edited))
        var saved: NetworkPolicy? = null
        var attempts = 0
        val memory = ExpertFormMemory()
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(edited, policy, bundle, memory, {}) { _, next ->
                    if (++attempts == 1) {
                        "Запись не подтверждена"
                    } else {
                        saved = next
                        null
                    }
                }
            }
        }
        fun request() = rule.onNodeWithTag("expert_channel_delete").performScrollTo().performClick()
        request()
        rule.runOnIdle { assertThat(attempts).isEqualTo(0) }
        capture("android-expert-remove-wire.png", true)
        rule.onNodeWithTag("expert_channel_delete_confirm").performClick()
        rule.waitUntil(5_000) { attempts == 1 }
        rule.onNodeWithText("Запись не подтверждена").assertIsDisplayed()
        capture("android-expert-wire-write-error.png", true)
        rule.runOnIdle { assertThat(saved).isNull() }
        request()
        rule.onNodeWithTag("expert_channel_delete_confirm").performClick()
        rule.waitUntil(5_000) { saved != null }
        assertThat(saved!!.channels).isEmpty()
    }
}
