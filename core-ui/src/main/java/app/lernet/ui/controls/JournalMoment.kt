package app.lernet.ui.controls

/** Exclude undated rows, even if they happen to sit next to a match in the retained buffer. */
data class JournalMoment(val atMs: Long) {
    fun includes(start: Long) = start > 0L && start - atMs in -30_000L..30_000L
}
