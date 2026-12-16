package app.lernet.engine

/** A verified change may finish writing after a new user choice. Recheck ownership inside the store. */
class FailoverSelection(
    val previousId: String,
    val profileId: String,
    val folderId: String?,
    val mode: RunMode,
    val stillCurrent: () -> Boolean,
)
