package app.lernet.ui.expert

import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.vpn.expert.AndroidExpertEnvironmentState

data class ExpertUiState(
    val runtime: ExpertRuntimeState? = null,
    val inventory: TransferBundle? = null,
    val storageError: String? = null,
    val inventoryNotes: List<String> = emptyList(),
    val environment: AndroidExpertEnvironmentState? = null,
    val restoreWarning: String? = null,
    val selectedTemplateId: String = PolicyWorkspace.DEFAULT_TEMPLATE_ID,
    val templates: List<PolicyTemplateChoice> = listOf(
        PolicyTemplateChoice(PolicyWorkspace.DEFAULT_TEMPLATE_ID, PolicyWorkspace.DEFAULT_TEMPLATE_NAME)
    ),
    val appliedTemplateId: String? = null,
)

internal fun ExpertUiState.withTemplates(workspace: PolicyWorkspace, snapshot: ExpertRuntimeState?) = copy(
    selectedTemplateId = workspace.selectedTemplateId,
    templates = workspace.templateChoices,
    appliedTemplateId = when {
        snapshot?.appliedPolicy == null -> null
        snapshot.appliedPolicy == workspace.saved -> workspace.selectedTemplateId
        else -> appliedTemplateId
    },
)
