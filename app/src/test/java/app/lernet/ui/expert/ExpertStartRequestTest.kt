package app.lernet.ui.expert

import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleModeOrigin
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.TunIdentity
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExpertStartRequestTest {
    private val source = SimpleModeOrigin(4L, "p", "one", RunMode.FULL_VPN, ConnectionState.CONNECTED, EngineCleanup.NONE, 45L)
    private val policy = NetworkPolicy(revision = 15)
    private val other = policy.copy(device = policy.device.copy(defaultTarget = PolicyTarget.Block))
    private val profile = TransferProfile(
        "p", "First", "JSON",
        listOf(TransferOutbound("one", "vpn", "socks", "private_inventory_fixture")), "one"
    )
    private val library = TransferBundle(scope = "all", groups = emptyList(), profiles = listOf(profile), rules = emptyList())
    private val runtime = ExpertRuntimeState(saved = policy)
    private val state = ExpertUiState(runtime, library, selectedTemplateId = "template")

    @Test fun launchMustStillMatchTheDurableDraftAndTemplate() {
        val approval = requireNotNull(ExpertStartRequest.capture(state, source, 6L)?.confirm(false))
        val launch = ExpertLaunch(7, source, approval)
        val editor = PolicyWorkspace(legacy = library, saved = policy, selectedTemplateId = state.selectedTemplateId)
        assertThat(launch.matches(editor, runtime)).isTrue()
        assertThat(launch.matches(editor.copy(draft = other), runtime)).isFalse()
        assertThat(launch.matches(editor.copy(saved = other), runtime)).isFalse()
        assertThat(launch.matches(editor.copy(selectedTemplateId = "elsewhere"), runtime)).isFalse()
        assertThat(launch.matches(editor, null)).isFalse()
    }

    @Test fun movingANodeCanMergeButClearingOrApplyingChecksTheVisibleInventory() {
        val editor = PolicyWorkspace(legacy = library, saved = policy, selectedTemplateId = state.selectedTemplateId)
        val visible = state.copy(templates = editor.templateChoices)
        val stale = visible.copy(inventory = library.copy(profiles = emptyList()))
        val move = ExpertIntent.UpdateLayout(PolicyScope.Device)
        assertThat(move.expectedVersion(stale, editor)).isNull()
        for (intent in listOf(move.copy(clear = true), ExpertIntent.ApplySaved, ExpertIntent.SaveDraft)) {
            assertThat(intent.expectedVersion(visible, editor)).isNotNull()
            val error = runCatching { intent.expectedVersion(stale, editor) }.exceptionOrNull()
            assertThat(error).isInstanceOf(StaleExpertSelection::class.java)
        }
    }

    @Test fun eitherChoiceRequiresTheSamePolicyInventoryAndActualSimpleSession() {
        for (keep in listOf(false, true)) {
            val request = requireNotNull(ExpertStartRequest.capture(state, source, 6L))
            assertThat(request.epoch).isEqualTo(6L)
            assertThat(request.handover).isSameInstanceAs(profile)
            assertThat(request.toString()).doesNotContain("private_inventory_fixture")
            val result = requireNotNull(request.confirm(keep))
            assertThat(result.handoverId).isEqualTo(if (keep) "p" else null)
            assertThat(request.confirm(!keep)).isNull()
            assertThat(result.matches("template", runtime, library, source)).isTrue()
            assertThat(result.matches("elsewhere", runtime, library, source)).isFalse()
            assertThat(result.matches("template", runtime, library.copy(profiles = emptyList()), source)).isFalse()
            assertThat(request.matches(state)).isFalse()
            val changed = library.copy(
                profiles = listOf(profile.copy(outbounds = listOf(profile.outbounds.single().copy(singBoxJson = "edited"))))
            )
            assertThat(result.matches("template", runtime, changed, source)).isFalse()
            for (stale in listOf(
                runtime.copy(saved = other), runtime.copy(draft = other),
                runtime.copy(phase = ExpertSessionPhase.RUNNING), runtime.copy(applying = true),
                runtime.copy(tun = TunIdentity("stale", "old-tun")), null
            )) {
                assertThat(result.matches("template", stale, library, source)).isFalse()
            }
            for (stale in listOf(
                source.copy(epoch = 5L), source.copy(profileId = "q"), source.copy(outboundId = "two"),
                source.copy(mode = RunMode.PROXY), source.copy(runningSince = 99L), source.copy(state = ConnectionState.DISCONNECTED)
            )) {
                assertThat(result.matches("template", runtime, library, stale)).isFalse()
            }
        }
    }

    @Test fun anArchiveConfirmationCannotExportAChangedSubscriptionOrAnotherDraft() {
        val workspace = PolicyWorkspace(legacy = library, saved = policy)
        val visible = state.copy(selectedTemplateId = workspace.selectedTemplateId, templates = workspace.templateChoices)
        val offer = ExpertExportOffer(visible)
        assertThat(offer.toString()).doesNotContain("private_inventory_fixture")
        assertThat(offer.matches(visible)).isTrue()
        assertThat(offer.matches(workspace)).isTrue()
        assertThat(offer.matches(visible.copy(runtime = null))).isFalse()
        assertThat(offer.matches(visible.copy(storageError = "disk"))).isFalse()
        assertThat(offer.matches(workspace.copy(draft = other))).isFalse()
        assertThat(
            offer.matches(
                workspace.copy(
                    legacy = library.copy(
                        profiles =
                        listOf(profile.copy(subscriptionUrl = "https://sub.example/synthetic"))
                    )
                )
            )
        ).isFalse()
    }

    @Test fun liveStartPromptRejectsANewSavedPolicyAnUnavailableDiskOrARenamedChoice() {
        val template = PolicyTemplateChoice("template", "Семья")
        val current = state.copy(templates = listOf(template))
        val request = requireNotNull(ExpertStartRequest.capture(current, source, 6L))
        assertThat(request.templateName).isEqualTo("Семья")
        assertThat(request.matches(current)).isTrue()
        assertThat(request.matches(current.copy(storageError = "disk"))).isFalse()
        assertThat(request.matches(current.copy(runtime = runtime.copy(draft = other)))).isFalse()
        assertThat(request.matches(current.copy(inventory = null))).isFalse()
        assertThat(request.matches(current.copy(templates = listOf(template.copy(name = "Работа"))))).isFalse()
        request.dismiss()
        assertThat(request.matches(current)).isFalse()
    }

    @Test fun noSilentDowngradeToDirectOnLostHandoverOrCancel() {
        for (invalid in listOf(
            source.copy(mode = RunMode.PROXY), source.copy(outboundId = "old"),
            source.copy(state = ConnectionState.DISCONNECTED), source.copy(profileId = "unknown")
        )) {
            val request = requireNotNull(ExpertStartRequest.capture(state, invalid, 4L))
            assertThat(request.handover).isNull()
            assertThat(request.confirm(true)).isNull()
            assertThat(request.confirm(false)).isNull()
        }
        val dismissed = requireNotNull(ExpertStartRequest.capture(state, source, 4L))
        dismissed.dismiss()
        assertThat(dismissed.confirm(true)).isNull()
        assertThat(ExpertStartRequest.capture(state.copy(runtime = null), source, 4L)).isNull()
        assertThat(ExpertStartRequest.capture(state.copy(inventory = null), source, 4L)).isNull()
        assertThat(ExpertStartRequest.capture(state.copy(storageError = "disk"), source, 4L)).isNull()
        assertThat(ExpertStartRequest.capture(state, source.copy(cleanup = EngineCleanup.UNCONFIRMED), 4L)).isNull()
        val dirty = requireNotNull(ExpertStartRequest.capture(state.copy(runtime = runtime.copy(draft = other)), source, 4L))
        assertThat(dirty.handover).isNull()
        assertThat(dirty.confirm(false)).isNotNull()
    }
}
