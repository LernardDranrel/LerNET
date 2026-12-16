package app.lernet.engine.log

/** Only a genuine failure or an interrupted active connection justifies a notice. */
enum class PreviousExit { UNKNOWN, ROUTINE, FAILURE }

object SessionHealth {
    const val MARKER_IDLE = "idle"
    const val MARKER_RUNNING = "running"
    const val MARKER_CLEAN = "clean"

    fun previousUnclean(previousMarker: String?): Boolean =
        previousMarker?.trim() == MARKER_RUNNING

    /**
     * A native crash may not write crash-last. An idle process can be reclaimed normally by Android.
     * A pending notice survives a later force stop, and an unseen report always takes precedence.
     */
    fun shouldOffer(
        previousMarker: String?,
        pendingExists: Boolean,
        ringBytes: Long,
        crashLastModifiedMs: Long? = null,
        seenCrashModifiedMs: Long? = null,
        acknowledged: Boolean = false,
        exit: PreviousExit = PreviousExit.UNKNOWN,
    ): Boolean {
        val crashUnseen = crashLastModifiedMs != null && crashLastModifiedMs != seenCrashModifiedMs
        val interrupted = previousUnclean(previousMarker) || pendingExists
        return when {
            crashUnseen || exit == PreviousExit.FAILURE -> true
            exit == PreviousExit.ROUTINE && !pendingExists -> false
            interrupted -> !acknowledged
            else -> ringBytes > 0L && previousMarker.isNullOrBlank()
        }
    }
}
