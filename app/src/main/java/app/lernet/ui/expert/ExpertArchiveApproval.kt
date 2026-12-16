package app.lernet.ui.expert

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.subscriptionAddresses

/** Capture only what is required for consent, without retaining connections or their byte previews. */
internal class ExpertExportOffer(visible: ExpertUiState) {
    private val id = visible.selectedTemplateId
    private val templates = visible.templates
    private val inventory = visible.inventory
    private val saved = visible.runtime?.saved
    private val draft = visible.runtime?.draft
    val contents = ArchiveContents(
        folder = null, folders = inventory?.groups.orEmpty().size, profiles = inventory?.profiles.orEmpty().size,
        subscriptions = inventory?.subscriptionAddresses().orEmpty().size,
        templates = templates.size.takeIf { inventory != null && saved != null && visible.storageError == null },
        rules = inventory?.rules.orEmpty().size
    )
    fun matches(state: ExpertUiState) = inventory != null &&
        saved != null &&
        state.storageError == null &&
        state.selectedTemplateId == id &&
        state.templates == templates &&
        state.inventory == inventory &&
        state.runtime?.let { it.saved == saved && it.draft == draft } == true
    fun matches(current: PolicyWorkspace) = current.selectedTemplateId == id &&
        current.templateChoices == templates &&
        current.legacy == inventory &&
        current.saved == saved &&
        current.draft == draft
}

internal class ExpertArchiveApproval(val offer: ExpertExportOffer, subscriptions: Boolean) {
    private val options = ArchiveOptions(templates = true, subscriptions = subscriptions)

    fun encode(current: PolicyWorkspace): String = options.encode(current.legacy, current)
}
