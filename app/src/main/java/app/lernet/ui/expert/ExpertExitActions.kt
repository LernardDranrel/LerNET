package app.lernet.ui.expert

import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertExitState
import app.lernet.routing.policy.PolicyChannel

internal class ExpertExitActions(
    val onFolderSettings: (String) -> Unit,
    val onProfileTap: (TransferProfile) -> Unit,
    val onEditChannel: (PolicyChannel) -> Unit,
    val onAddChannel: () -> Unit,
    val onOpenExternal: (() -> Unit)?,
    val openLibrary: (() -> Unit)?,
    val onExit: (ExpertExitState) -> Unit,
)

internal class ExpertExitLinks(
    val openLibrary: (() -> Unit)? = null,
    val onSimulate: ((ExpertConnectionObservation, Boolean) -> Unit)? = null,
)
