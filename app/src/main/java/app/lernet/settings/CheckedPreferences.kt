package app.lernet.settings

import android.content.SharedPreferences
import app.lernet.engine.redact.LerNetLog

/**
 * A failed commit may already have changed the process-local map. An unrelated later
 * write to the same file would then persist a setting the UI said was rejected.
 * Call on IO under the file owner's lock. Keep the distinction between absent and false.
 */
internal fun SharedPreferences.commitSetting(key: String, value: Boolean): Boolean =
    writeSetting(key, { getBoolean(key, false) }, value) { putBoolean(key, it) }

internal fun SharedPreferences.commitSetting(key: String, value: Long): Boolean =
    writeSetting(key, { getLong(key, 0) }, value) { putLong(key, it) }

private inline fun <T : Any> SharedPreferences.writeSetting(
    key: String,
    read: () -> T,
    value: T,
    put: SharedPreferences.Editor.(T) -> Unit,
): Boolean {
    val previous = if (contains(key)) read() else null
    val written = runCatching { edit().apply { put(value) }.commit() }.getOrDefault(false)
    if (written) return true
    val restored = runCatching {
        val restore = edit()
        if (previous == null) restore.remove(key) else restore.put(previous)
        restore.commit()
    }.getOrDefault(false)
    if (!restored) LerNetLog.w("LerNet.Storage", "Could not confirm settings rollback")
    return false
}
