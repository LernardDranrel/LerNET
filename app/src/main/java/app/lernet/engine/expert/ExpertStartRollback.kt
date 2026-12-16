package app.lernet.engine.expert

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext

/** An unsuccessful cleanup must keep traffic paused. A newer user action always wins over restoring Simple. */
internal enum class ExpertStartRollback {
    CLEANUP_UNCONFIRMED,
    NO_RESTORE,
    RESTORED,
    RESTORE_FAILED,
}

/**
 * The startup budget can expire after we acquired the lease. Release it and, for a timeout,
 * give the suspended Simple session a chance to resume. Never turn caller cancellation into a new start.
 */
internal suspend fun rollbackExpertStart(
    failure: Throwable,
    cleanup: suspend () -> Unit,
    stillSuspended: () -> Boolean,
    restore: suspend () -> Boolean,
    releaseHold: () -> Unit,
): ExpertStartRollback {
    try {
        withContext(NonCancellable) { cleanup() }
    } catch (cleanupFailure: Throwable) {
        failure.addSuppressed(cleanupFailure)
        return ExpertStartRollback.CLEANUP_UNCONFIRMED
    }

    try {
        val stopRequested = failure is CancellationException && failure !is TimeoutCancellationException
        if (stopRequested || !stillSuspended()) return ExpertStartRollback.NO_RESTORE
        val restored = try {
            withContext(NonCancellable) { restore() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (restoreFailure: Exception) {
            failure.addSuppressed(restoreFailure)
            false
        }
        return if (restored) ExpertStartRollback.RESTORED else ExpertStartRollback.RESTORE_FAILED
    } finally {
        releaseHold()
    }
}
