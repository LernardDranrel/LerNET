package app.lernet.ui.controls

import app.lernet.routing.policy.PolicyDnsSettings

class ExpertDnsState(
    val draft: PolicyDnsSettings,
    val networkNote: String,
    val platformNote: String? = null,
    val saving: Boolean = false,
    val editable: Boolean = true,
    val failure: String? = null,
    val reducedMotion: Boolean = false,
) {
    internal val candidate = draft.copy(server = draft.server.trim())
    internal val enabled = editable && !saving
    internal val canSave = enabled && candidate.isValid()
}
