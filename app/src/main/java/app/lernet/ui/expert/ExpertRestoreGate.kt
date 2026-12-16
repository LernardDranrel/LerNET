package app.lernet.ui.expert

import android.content.Context
import app.lernet.settings.commitSetting

/**
 * Boot and the always-on service can both arrive before the library. Queue one request,
 * bound to the same generation as the user's approval. Never let a delayed request
 * become a fresh Start after Stop or a change to the basic VPN.
 */
internal class ExpertRestoreGate(
    read: () -> Boolean,
    private val persist: (Boolean) -> Boolean,
    private val onClearResult: (Boolean) -> Unit = {},
) {
    @Volatile var epoch = 0L
        private set

    @Volatile var wanted = runCatching { read() }.getOrDefault(false)
        private set
    private var ready = false
    private var pending = false
    private var starting: Long? = null
    private var stopping: Long? = null
    private var retryClear = false

    @Synchronized fun requestRestore(): Long? {
        if (!wanted || starting != null || stopping != null) return null
        pending = !ready
        return if (ready) begin() else null
    }

    @Synchronized fun runtimeReady(): Long? {
        ready = true
        return if (pending) requestRestore() else null
    }

    @Synchronized fun approve(expected: Long): Long? =
        if (expected == epoch && stopping == null && starting == null) begin() else null

    private fun begin(): Long {
        pending = false
        return (++epoch).also { starting = it }
    }

    /** Called by the engine on IO, only after it has invalidated the previous restart receipt. */
    @Synchronized fun arm(ticket: Long): Boolean {
        if (ticket != starting || ticket != epoch) return false
        if (!wanted && !runCatching { persist(true) }.getOrDefault(false)) {
            // A failed SharedPreferences write can still change its process-local value.
            retryClear = true
            disarm()
            return false
        }
        wanted = true
        retryClear = false
        onClearResult(true)
        return true
    }

    @Synchronized fun finishStart(ticket: Long, running: Boolean) {
        if (starting != ticket) return
        starting = null
        if (!running) disarm()
    }

    @Synchronized fun stop(): Long {
        pending = false
        starting = null
        val ticket = ++epoch
        stopping = ticket
        disarm()
        return ticket
    }

    @Synchronized fun finishStop(ticket: Long) {
        if (ticket == stopping) stopping = null
    }

    @Synchronized fun simpleIntent(expertRunning: Boolean) {
        ++epoch
        pending = false
        starting = null
        if (!expertRunning) disarm()
    }

    private fun disarm() {
        if (!wanted && !retryClear) return
        wanted = false
        retryClear = !runCatching { persist(false) }.getOrDefault(false)
        onClearResult(!retryClear)
    }

    companion object {
        private const val FILE = "expert-session"
        private const val KEY = "desired"

        fun open(context: Context, onClearResult: (Boolean) -> Unit) = ExpertRestoreGate(
            read = { context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false) },
            persist = { enable ->
                // The dedicated file contains only this flag. Deleting it also revokes the backup,
                // without allocating another XML file on a full disk.
                if (enable) {
                    context.getSharedPreferences(FILE, Context.MODE_PRIVATE).commitSetting(KEY, true)
                } else {
                    context.deleteSharedPreferences(FILE)
                }
            },
            onClearResult = onClearResult,
        )
    }
}
