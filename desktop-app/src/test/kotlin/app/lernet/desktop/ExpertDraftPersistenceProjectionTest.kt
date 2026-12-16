package app.lernet.desktop

import app.lernet.desktop.expert.ExpertDraftResponse
import app.lernet.desktop.expert.ExpertDraftSubmission
import app.lernet.desktop.expert.ExpertEditReceipt
import app.lernet.desktop.expert.ExpertFolder
import app.lernet.desktop.expert.ExpertProfile
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.expert.forOpenEditor
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyDraftMerge
import app.lernet.routing.policy.PolicyTarget
import org.junit.Assert
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ExpertDraftPersistenceProjectionTest {
    @Test fun testedPacketUsesTheSameMemberOrderAndPlatformAsTheEngine() {
        val platform = RoutePlatform.ANDROID
        val group = ExpertFolder("base", "База", members = listOf("b", "a"))
        val state = ExpertUiState(
            NetworkPolicy(),
            profiles = listOf(
                ExpertProfile("a", "Первый", "base", requiredPlatform = platform),
                ExpertProfile("b", "Второй", "base"),
            ),
            folders = listOf(group)
        )
        Assert.assertEquals(listOf("b", "a"), state.inventory.folderMembers["base"])
        Assert.assertEquals(platform, state.inventory.profilePlatformRequirements["a"])
    }

    @Test fun independentPositionsCannotHideReceiptOrConfirmAnotherTemplate() {
        val base = NetworkPolicy()
        val initial = ExpertUiState(base)
        val edited = base.copy(device = base.device.copy(defaultTarget = PolicyTarget.Block))
        val moved = base.device.copy(positions = mapOf("root" to PolicyCanvasPoint(36f, 92f)))
        val request = ExpertDraftSubmission.capture(edited, initial)
        val first = initial.copy(draft = base.copy(device = moved))
        val merged = PolicyDraftMerge.merge(base, edited, first.draft)
        Assert.assertEquals(ExpertDraftResponse.WAITING, request.response(first))
        val receipt = ExpertEditReceipt(request.requestId, null)
        Assert.assertEquals(ExpertDraftResponse.WAITING, request.response(initial.copy(draft = merged)))
        Assert.assertEquals(
            ExpertDraftResponse.WAITING,
            request.response(initial.copy(draft = merged, editReceipt = ExpertEditReceipt("other", null)))
        )
        Assert.assertEquals(
            ExpertDraftResponse.CONFIRMED,
            request.response(initial.copy(draft = merged, editReceipt = receipt))
        )
        Assert.assertEquals(
            ExpertDraftResponse.FAILED,
            request.response(initial.copy(selectedTemplateId = "other", draft = edited))
        )
        Assert.assertEquals(
            ExpertDraftResponse.FAILED,
            request.response(initial.copy(draft = merged, error = "Файл занят", editReceipt = receipt.copy(failure = "Файл занят")))
        )
    }

    @Test fun anEditorKeepsItsOwnTemplateAndBaseWhileReadingLiveSaveErrors() {
        val base = NetworkPolicy()
        val initial = ExpertUiState(base)
        val newer = base.copy(device = base.device.copy(defaultTarget = PolicyTarget.Block))
        val current = initial.copy(draft = newer, error = "Файл занят")
        val edited = current.forOpenEditor(base, initial.selectedTemplateId)
        Assert.assertSame(base, edited.edit(newer).base)
        Assert.assertEquals(current.error, edited.error)
        val other = current.copy(selectedTemplateId = "other").forOpenEditor(base, initial.selectedTemplateId)
        Assert.assertTrue(other.busy)
        Assert.assertEquals(initial.selectedTemplateId, other.edit(newer).templateId)
        Assert.assertNotEquals(current.error, other.error)
    }

    @Test fun `window action projection cannot acknowledge matching draft with an unresolved write failure`() {
        val policy = NetworkPolicy()
        val before = ExpertUiState(policy)
        val submission = ExpertDraftSubmission.capture(policy, before)
        val runtime = ExpertRuntimeState(saved = policy, draftPersistenceError = "Не удалось записать черновик")
        val afterExport = before.copy(error = projectedRuntimeError(runtime))
        assertFalse(submission.response(afterExport) == ExpertDraftResponse.CONFIRMED)
        assertNull(projectedRuntimeError(runtime.copy(draftPersistenceError = null)))
    }
}
