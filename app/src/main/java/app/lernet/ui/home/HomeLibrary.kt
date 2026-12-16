package app.lernet.ui.home

import app.lernet.LibraryMonitor
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.text.UserText
import app.lernet.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serialize source changes with archive imports and subscription refreshes, including across activities. */
internal class HomeLibrary(
    val repository: ConfigRepository,
    val settingsStore: SettingsStore,
    val monitor: LibraryMonitor,
    val writes: Mutex,
    private val notices: SendChannel<String>,
    private val writeFailed: String,
) {
    suspend fun write(action: suspend () -> Unit) {
        try {
            writes.withLock { action() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            notices.send(UserText.of(failure, writeFailed))
        }
    }

    suspend fun migrateLegacyFailover() {
        val legacy = monitor.savedSettings.first()
        val group = legacy.failoverGroupId ?: return
        if (!legacy.failoverEnabled) return
        try {
            monitor.inventory.first { it.current != null }
            writes.withLock {
                repository.folders.setAutoFailover(group, true)
                settingsStore.setFailover(false, null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            LerNetLog.w("LerNet.Library", "cannot migrate failover (${failure.javaClass.simpleName})")
        }
    }
}
