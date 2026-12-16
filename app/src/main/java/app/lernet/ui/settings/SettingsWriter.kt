package app.lernet.ui.settings

import android.content.Context
import androidx.annotation.MainThread
import app.lernet.LerNetApp
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.log.JournalCeiling
import app.lernet.settings.AppSettings
import app.lernet.settings.SettingsStore
import app.lernet.vpn.BootRestorePreference
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SettingsWrites(
    val issues: List<SettingIssue> = emptyList(),
    val boot: Boolean? = true,
    val bootBusy: Boolean = false,
    val pendingApps: SettingsIntent.SetBypassApps? = null,
)

/** Only confirmed edits cross the navigation boundary. Drafts and prompts remain local to the page. */
@Singleton
class SettingsWriter internal constructor(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val scope: CoroutineScope,
    private val applyCap: (Int) -> Unit,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        settingsStore: SettingsStore,
        scope: CoroutineScope,
    ) : this(context, settingsStore, scope, { size -> (context as LerNetApp).logStore.applyJournalCap(size) })

    private val writes = MutableStateFlow(SettingsWrites(boot = null, bootBusy = true))
    val status = writes.asStateFlow()

    private val journal = Mutex()
    private var capInstalled = false
    private val attempts = mutableMapOf<SettingField, Long>()
    private var submitted = 0L
    private var reported = 0L

    init {
        scope.launch {
            val value = withContext(Dispatchers.IO) { BootRestorePreference.read(context) }
            writes.update { it.copy(boot = value, bootBusy = false) }
        }
    }

    @MainThread
    internal fun acknowledge(issue: SettingIssue) {
        writes.update { it.copy(issues = it.issues - issue) }
    }

    @MainThread
    internal fun submit(edit: SettingsIntent.Edit) {
        if (edit is SettingsIntent.SetBootRestore) {
            if (writes.value.bootBusy) return
            writes.update { it.copy(bootBusy = true) }
        }
        val request = if (edit is SettingsIntent.SetBypassApps) {
            val patch = edit.after(writes.value.pendingApps)
            writes.update { it.copy(pendingApps = patch) }
            patch
        } else {
            edit
        }
        write(request.field) { persist(request) }
    }

    /** A service-only start has no HomeViewModel. An older read must never undo a confirmed change. */
    @MainThread
    internal fun restoreJournal(source: Flow<AppSettings>) {
        scope.launch {
            val first = source.first()
            journal.withLock {
                if (!capInstalled) installCap(first.journalMaxMb)
            }
        }
    }

    private suspend fun installCap(mb: Int) {
        withContext(Dispatchers.IO) { applyCap(JournalCeiling.bytes(mb)) }
        capInstalled = true
    }

    @MainThread
    internal fun confirmedLimit(mb: Int) {
        require(mb == JournalCeiling.mb(mb))
        write(SettingField.JOURNAL) {
            journal.withLock {
                settingsStore.setJournalMaxMb(mb)
                installCap(mb)
            }
        }
    }

    @MainThread
    private fun write(field: SettingField, persist: suspend () -> Unit) {
        val attempt = ++submitted
        attempts[field] = attempt
        // Enter the serial DataStore edit now, before a following connection request can overtake it.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val issue = try {
                persist()
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SettingIssue(field, ++reported)
            }
            if (attempts[field] == attempt) {
                writes.update { current ->
                    val rest = current.issues.filterNot { it.field == field }
                    current.copy(
                        issues = if (issue == null) rest else rest + issue,
                        bootBusy = current.bootBusy && field != SettingField.BOOT,
                        pendingApps = if (field == SettingField.APPS) null else current.pendingApps,
                    )
                }
            }
        }
    }

    private suspend fun persist(intent: SettingsIntent.Edit) {
        when (intent) {
            is SettingsIntent.SetMaxAttempts ->
                settingsStore.updateReconnect { it.copy(maxAttempts = intent.value) }
            is SettingsIntent.SetWatchdogSeconds ->
                settingsStore.updateReconnect { it.copy(watchdogTimeoutMs = intent.value * 1000L) }
            is SettingsIntent.SetBackoffCapSeconds ->
                settingsStore.updateReconnect { it.copy(backoffCapMs = intent.value * 1000L) }
            is SettingsIntent.SetHealthUrl -> check(settingsStore.setHealthUrl(intent.value))
            is SettingsIntent.SetLogLevel -> settingsStore.setLogLevel(intent.level)
            is SettingsIntent.SetMode -> settingsStore.setMode(intent.mode)
            is SettingsIntent.SetInterfaceScale -> settingsStore.setInterfaceScale(intent.percent)
            is SettingsIntent.SetReduceMotion -> settingsStore.setReduceMotion(intent.reduced)
            is SettingsIntent.SetEdgeAlert -> settingsStore.setEdgeAlert(intent.enabled)
            is SettingsIntent.SetTunMtu -> settingsStore.updateEngineDefaults {
                it.copy(tunMtu = intent.value.coerceIn(1280, 9000))
            }
            is SettingsIntent.SetXmuxSingleChannel -> settingsStore.updateEngineDefaults {
                it.copy(
                    xmuxChannels = if (intent.enabled) {
                        XhttpMode.SINGLE_CHANNEL
                    } else {
                        XhttpMode.DEFAULT_CHANNELS
                    },
                )
            }
            is SettingsIntent.SetTlsRecordFragment ->
                settingsStore.updateEngineDefaults { it.copy(tlsRecordFragment = intent.enabled) }
            is SettingsIntent.SetRealityKeyShare ->
                settingsStore.updateEngineDefaults { it.copy(realityKeyShare = intent.value.storage) }
            is SettingsIntent.SetDefaultDnsPolicy -> settingsStore.setDefaultDnsPolicy(intent.value)
            is SettingsIntent.SetBypassApps ->
                settingsStore.updateEngineDefaults { it.copy(bypassApps = intent.merge(it.bypassApps)) }
            is SettingsIntent.SetDirectDnsServer -> {
                require(EngineDefaults.validIpv4(intent.value))
                settingsStore.updateEngineDefaults { it.copy(directDnsServer = intent.value) }
            }
            is SettingsIntent.SetProxyCredentials -> {
                val clear = intent.username.isBlank() && intent.password.isEmpty()
                require(clear || (LocalProxyAccess.valid(intent.username.trim()) && LocalProxyAccess.valid(intent.password)))
                settingsStore.setProxyCredentials(intent.username, intent.password)
            }
            is SettingsIntent.SetBootRestore -> {
                val (saved, value) = withContext(Dispatchers.IO) {
                    BootRestorePreference.set(context, intent.enabled) to BootRestorePreference.read(context)
                }
                writes.update { it.copy(boot = value) }
                check(saved && value == intent.enabled)
            }
        }
    }
}
