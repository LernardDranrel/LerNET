package app.lernet.ui.expert

import app.lernet.config.model.FolderRemoval
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertIntent
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.ui.controls.TemplateAction

internal class ExpertNavigation(
    val onVpn: () -> Unit,
    val selectedSection: ExpertSection? = null,
    val onSectionChange: ((ExpertSection) -> Unit)? = null,
    val onOpenDrawer: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onOpenDiag: () -> Unit = {},
    val onNetwork: () -> Unit = {},
    val frameAnimateIn: Boolean = false,
)

internal class ExpertSessionActions(
    val onIntent: (ExpertIntent) -> Unit,
    val onStart: () -> Unit,
    val onExport: () -> Unit,
    val onAndroidSettings: () -> Unit,
    val permissionDenied: Boolean,
    val onImport: () -> Unit = {},
)

internal class ExpertWorkspaceEdits(
    val onSaveExternal: (suspend (ExternalExitRequest, TransferProfile?) -> String?)? = null,
    val onSaveHealth: (suspend (PolicyHealthSettings, PolicyHealthSettings) -> String?)? = null,
    val onSaveDns: (suspend (PolicyDnsSettings, PolicyDnsSettings) -> String?)? = null,
    val onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)? = null,
    val onTemplateChange: (suspend (TemplateAction) -> String?)? = null,
    val onCopyProfile: (suspend (String) -> String)? = null,
    val onRenameFolder: (suspend (String, String) -> Unit)? = null,
    val onDeleteFolder: (suspend (FolderRemoval) -> String?)? = null,
    val onRefreshSubscription: (suspend (String) -> String)? = null,
)

internal class ExpertStartActions(
    val dismiss: () -> Unit,
    val start: () -> Unit,
    val openSettings: () -> Boolean,
    val retry: () -> Unit,
)
