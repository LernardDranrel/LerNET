package app.lernet.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.BuildConfig
import app.lernet.LibraryMonitor
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.log.JournalCeiling
import app.lernet.settings.AppSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val engineVersion: String = "",
    val appVersion: String = BuildConfig.VERSION_NAME,
    val pendingJournalMb: Int? = null,
    /** Address, login and password of the running local proxy; null while it is not running. */
    val liveProxy: LocalProxyAccess? = null,
    /** True while a session runs: a new mode applies from the next connection. */
    val sessionActive: Boolean = false,
    val runningHealthUrl: String? = null,
    val writes: SettingsWrites = SettingsWrites(),
) {
    override fun toString(): String = "SettingsUiState(sessionActive=$sessionActive, issues=${writes.issues.size})"
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val writer: SettingsWriter,
    private val controller: ConnectionController,
    monitor: LibraryMonitor,
) : ViewModel() {
    private val pendingJournal = MutableStateFlow<Int?>(null)

    val state: StateFlow<SettingsUiState> = combine(
        monitor.savedSettings,
        pendingJournal,
        controller.snapshot,
        writer.status,
        ::present,
    ).stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        present(monitor.preferences.value.latest ?: AppSettings(), null, controller.snapshot.value, writer.status.value),
    )

    private fun present(
        settings: AppSettings,
        pending: Int?,
        snapshot: ConnectionSnapshot,
        writes: SettingsWrites,
    ): SettingsUiState {
        val running = snapshot.state == ConnectionState.CONNECTED
        return SettingsUiState(
            settings, controller.engineVersion, pendingJournalMb = pending,
            writes = writes, runningHealthUrl = controller.sessionHealthUrl.takeIf { running },
            liveProxy = if (running && snapshot.mode == RunMode.PROXY) LocalListeners.userProxy(snapshot.compiledJson) else null,
            sessionActive = snapshot.state != ConnectionState.DISCONNECTED && snapshot.state != ConnectionState.FAILED,
        )
    }

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.Edit -> writer.submit(intent)
            is SettingsIntent.Acknowledge -> writer.acknowledge(intent.issue)
            is SettingsIntent.ProposeJournal -> pendingJournal.value = intent.mb.takeIf { it == JournalCeiling.mb(it) }
            is SettingsIntent.ConfirmJournal -> {
                if (pendingJournal.compareAndSet(intent.mb, null)) writer.confirmedLimit(intent.mb)
            }
            SettingsIntent.DismissJournal -> pendingJournal.value = null
        }
    }
}
