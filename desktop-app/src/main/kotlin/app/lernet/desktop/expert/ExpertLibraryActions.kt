package app.lernet.desktop.expert

import app.lernet.config.model.FolderRemoval

internal class ExpertLibraryActions(
    val onCopyProfile: (suspend (String) -> String?)? = null,
    val onRenameFolder: ((String, String) -> Unit)? = null,
    val onDeleteFolder: (suspend (FolderRemoval) -> String?)? = null,
    val onRefreshSubscription: (suspend (String) -> String)? = null,
    val onAddProfile: (() -> Unit)? = null,
)

internal class ExitNavigation(
    val openRoutes: () -> Unit = {},
    val inspectObject: LibraryObject? = null,
    val onInspected: () -> Unit = {},
    val onSimulate: ((ExpertConnection, Boolean) -> Unit)? = null,
)
