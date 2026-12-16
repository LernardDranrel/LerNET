package app.lernet.ui.diag

import app.lernet.engine.live.LiveConn

internal class JournalEntry(
    val row: LiveConn,
    val face: AppFace,
    val title: String,
    val frozen: Boolean,
)
