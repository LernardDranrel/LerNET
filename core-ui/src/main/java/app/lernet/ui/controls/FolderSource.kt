package app.lernet.ui.controls

import app.lernet.config.model.FolderConnection

/** The saved baseline for the folder editor and the Boost key. */
class FolderSource(
    val name: String,
    val members: List<Pair<String, String>>,
    val initial: FolderConnection,
    val autoSwap: Boolean,
)
