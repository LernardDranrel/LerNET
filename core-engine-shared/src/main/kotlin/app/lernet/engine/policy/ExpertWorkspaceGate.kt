package app.lernet.engine.policy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Waits until the Expert runtime exists, forcing one inventory refresh if it is still null.
 * Used by Windows (and any await before Edit/Save) so «Рабочая область ещё загружается» is not
 * thrown while the first collect is in flight, and a stuck load gets an honest timeout instead.
 */
object ExpertWorkspaceGate {
    const val DEFAULT_TIMEOUT_MS: Long = 30_000
    const val DEFAULT_STEP_MS: Long = 500

    /**
     * @return the ready value from [get], or null when [timeoutMs] elapsed without success
     *   (caller shows a timeout / [failed] message, never a perpetual «ещё загружается»).
     */
    suspend fun <T : Any> await(
        get: () -> T?,
        refreshOnce: suspend () -> Unit,
        failed: () -> Boolean = { false },
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        stepMs: Long = DEFAULT_STEP_MS,
    ): T? {
        require(stepMs > 0) { "A positive polling interval is required" }
        get()?.let { return it }
        if (failed() || timeoutMs <= 0L) return null

        // A concurrent inventory load may still complete even if this refresh fails.
        runCatching { refreshOnce() }.onFailure { if (it is CancellationException) throw it }
        var remaining = timeoutMs
        var value = get()
        while (value == null && remaining > 0L && !failed()) {
            val waitMs = minOf(stepMs, remaining)
            delay(waitMs)
            remaining -= waitMs
            value = get()
        }
        return value
    }
}
