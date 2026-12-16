package app.lernet.ui.expert

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.config.model.FolderRemoval
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertIntent
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.ui.controls.TemplateAction
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ExpertViewModel @Inject constructor(private val coordinator: ExpertCoordinator) : ViewModel() {
    private var formTemplateId: String? = null
    private var forms = ExpertFormMemory(viewModelScope)
    internal fun formMemory(templateId: String): ExpertFormMemory {
        if (formTemplateId != templateId) {
            forms = ExpertFormMemory(viewModelScope)
            formTemplateId = templateId
        }
        return forms
    }
    val state = coordinator.state
    val messages = coordinator.messages
    internal fun captureStart(state: ExpertUiState) = coordinator.captureStart(state)
    internal fun start(approval: ExpertStartRequest.Approval?) = coordinator.start(approval)
    fun onIntent(intent: ExpertIntent, visible: ExpertUiState) = coordinator.dispatch(intent, visible)
    suspend fun changeTemplate(visible: ExpertUiState, action: TemplateAction): String? = coordinator.changeTemplate(visible, action)
    suspend fun saveDraft(templateId: String, expected: NetworkPolicy, next: NetworkPolicy): String? = coordinator.saveDraft(
        templateId,
        expected,
        next
    )

    // The system can recreate the Activity while a document provider is open.
    // This approval lives only in this ViewModel, never in the saved-state Bundle.
    private var exporting: ExpertArchiveApproval? = null

    internal fun beginExport(approval: ExpertArchiveApproval, choose: () -> Boolean): Boolean {
        if (exporting != null) return false
        exporting = approval
        return choose().also { if (!it) exporting = null }
    }

    internal fun finishExport(uri: Uri?) {
        val approval = exporting
        exporting = null
        if (uri != null) coordinator.export(uri, approval)
    }
    fun refreshEnvironment() = coordinator.refreshEnvironment()
    suspend fun saveExternalExit(request: ExternalExitRequest, expected: TransferProfile?): String? =
        coordinator.saveExternalExit(request, expected)
    suspend fun saveDnsSettings(templateId: String, expected: PolicyDnsSettings, next: PolicyDnsSettings): String? =
        coordinator.saveDnsSettings(templateId, expected, next)

    suspend fun saveHealthSettings(templateId: String, expected: PolicyHealthSettings, next: PolicyHealthSettings): String? =
        coordinator.saveHealthSettings(templateId, expected, next)

    suspend fun copyProfile(profileId: String): String =
        checkNotNull(coordinator.copyProfile(profileId)) { "Profile is unavailable" }

    suspend fun renameFolder(id: String, name: String) = coordinator.renameFolder(id, name)

    suspend fun deleteFolder(target: FolderRemoval) = coordinator.deleteFolder(target)

    suspend fun refreshSubscription(url: String): String = coordinator.refreshSubscription(url)
}
