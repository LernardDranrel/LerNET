package app.lernet.desktop.expert

import app.lernet.config.model.FolderRemoval

internal class SubscriptionCommands(
    val onRename: ((String) -> Unit)? = null,
    val onDelete: (suspend (FolderRemoval) -> String?)? = null,
    val onRefresh: (suspend () -> String)? = null,
)
