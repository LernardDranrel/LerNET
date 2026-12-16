package app.lernet.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.lernet.config.model.DnsPolicy
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.engine.FailoverSelection
import app.lernet.engine.RunMode
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.RealityKeyShare
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.log.JournalCeiling
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.redact.LerNetLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "lernet_settings")

class SettingsStore internal constructor(private val preferences: DataStore<Preferences>) {
    constructor(context: Context) : this(context.dataStore)

    val settings: Flow<AppSettings> = preferences.data.map { it.toSettings() }

    suspend fun setMode(mode: RunMode) = edit { it[MODE] = mode.name }
    suspend fun setEdgeAlert(enabled: Boolean) = edit { it[EDGE_ALERT] = enabled }

    suspend fun setInterfaceScale(percent: Int) = edit { it[INTERFACE_SCALE] = percent.coerceIn(85, 150) }
    suspend fun setReduceMotion(reduced: Boolean) = edit { it[REDUCE_MOTION] = reduced }

    suspend fun setActiveProfile(id: String?, folderId: String? = null) = edit {
        if (id == null) it.remove(ACTIVE_PROFILE) else it[ACTIVE_PROFILE] = id
        if (folderId == null) it.remove(SELECTED_FOLDER) else it[SELECTED_FOLDER] = folderId
    }

    /** A late edit or undo must not overwrite a different choice made in the quick panel. */
    suspend fun reconcileSelection(expectedProfile: String?, expectedFolder: String?, id: String?, folderId: String?): Boolean {
        var changed = false
        edit { values ->
            if (values[ACTIVE_PROFILE] == expectedProfile && values[SELECTED_FOLDER] == expectedFolder) {
                if (id == null) values.remove(ACTIVE_PROFILE) else values[ACTIVE_PROFILE] = id
                if (folderId == null) values.remove(SELECTED_FOLDER) else values[SELECTED_FOLDER] = folderId
                changed = true
            }
        }
        return changed
    }

    /** Consent granted to one source must not undo a later selection or a change of mode. */
    suspend fun selectIfCurrent(expected: AppSettings, id: String, folderId: String?, stillCurrent: () -> Boolean): Boolean {
        var selected = false
        edit { values ->
            if (values.matchesSelection(expected.activeProfileId, expected.selectedFolderId, expected.mode) &&
                expected.sameLaunch(values.toSettings()) &&
                stillCurrent()
            ) {
                values[ACTIVE_PROFILE] = id
                if (folderId == null) values.remove(SELECTED_FOLDER) else values[SELECTED_FOLDER] = folderId
                selected = true
            }
        }
        return selected
    }

    private fun Preferences.matchesSelection(profile: String?, folder: String?, mode: RunMode): Boolean {
        val selected = RunMode.entries.firstOrNull { it.name == this[MODE] } ?: RunMode.FULL_VPN
        return this[ACTIVE_PROFILE] == profile && this[SELECTED_FOLDER] == folder && selected == mode
    }

    /** Automatic recovery owns this write only until the user changes source, mode or session. */
    internal suspend fun setResolvedProfile(change: FailoverSelection) = edit { values ->
        if (values.matchesSelection(change.previousId, change.folderId, change.mode) && change.stillCurrent()) {
            values[ACTIVE_PROFILE] = change.profileId
        }
    }

    /** A refresh may finish after the user deliberately changed the mounted cassette. */
    suspend fun resolveRemovedProfiles(removed: Set<String>, next: String?) {
        if (removed.isEmpty()) return
        edit {
            if (it[ACTIVE_PROFILE] in removed) {
                if (next != null) {
                    it[ACTIVE_PROFILE] = next
                } else {
                    it.remove(ACTIVE_PROFILE)
                    it.remove(SELECTED_FOLDER)
                }
            }
        }
    }

    suspend fun setHealthUrl(value: String): Boolean {
        val endpoint = HealthEndpoint.saved(value) ?: return false
        edit { it[HEALTH_URL] = endpoint.url }
        return true
    }

    private fun Preferences.reconnect() = ReconnectSettings(
        maxAttempts = (this[MAX_ATTEMPTS] ?: 5).coerceIn(1, 20),
        initialBackoffMs = (this[BACKOFF_INITIAL] ?: 1_000L).coerceIn(1_000L, 120_000L),
        backoffCapMs = (this[BACKOFF_CAP] ?: 30_000L).coerceIn(5_000L, 120_000L),
        watchdogTimeoutMs = (this[WATCHDOG] ?: 20_000L).coerceIn(5_000L, 120_000L),
    )

    /** Use the latest committed siblings, even when two controls are operated in the same frame. */
    suspend fun updateReconnect(change: (ReconnectSettings) -> ReconnectSettings) = edit {
        val settings = change(it.reconnect())
        it[MAX_ATTEMPTS] = settings.maxAttempts.coerceIn(1, 20)
        it[BACKOFF_INITIAL] = settings.initialBackoffMs
        it[BACKOFF_CAP] = settings.backoffCapMs.coerceIn(5_000L, 120_000L)
        it[WATCHDOG] = settings.watchdogTimeoutMs.coerceIn(5_000L, 120_000L)
    }

    suspend fun setFailover(enabled: Boolean, groupId: String?) = edit {
        it[FAILOVER] = enabled
        if (groupId == null) it.remove(FAILOVER_GROUP) else it[FAILOVER_GROUP] = groupId
    }

    suspend fun setLogLevel(level: String) = edit { it[LOG_LEVEL] = level }

    suspend fun setEngineDefaults(defaults: EngineDefaults) = updateEngineDefaults { defaults }

    suspend fun updateEngineDefaults(change: (EngineDefaults) -> EngineDefaults) = edit {
        val defaults = change(it.toSettings().engineDefaults)
        it[TUN_MTU] = defaults.tunMtu.coerceIn(1280, 9000)
        it[XMUX_CHANNELS] = defaults.xmuxChannels.coerceIn(1, 2)
        it[DIRECT_DNS_SERVER] = defaults.directDnsServer
        it[TLS_RECORD_FRAGMENT] = defaults.tlsRecordFragment
        it[REALITY_KEY_SHARE] = RealityKeyShare.fromStorage(defaults.realityKeyShare).storage
        it[BYPASS_APPS] = defaults.bypassApps.map(String::trim).filter(String::isNotEmpty).toSet()
    }

    suspend fun setDefaultDnsPolicy(policy: DnsPolicy) = edit { it[DEFAULT_DNS_POLICY] = policy.name }

    suspend fun setJournalMaxMb(mb: Int) = edit { it[JOURNAL_MB] = JournalCeiling.mb(mb) }

    suspend fun dismissLockdownHint() = edit { it[LOCKDOWN_HINT_DISMISSED] = true }

    suspend fun markNotificationsAsked() = edit { it[NOTIFICATIONS_ASKED] = true }

    suspend fun dismissNotificationHint() = edit { it[NOTIFICATION_HINT_DISMISSED] = true }

    suspend fun setProxyCredentials(username: String, password: String) = edit {
        if (username.isBlank() || password.isEmpty()) {
            it.remove(PROXY_USERNAME)
            it.remove(PROXY_PASSWORD)
        } else {
            it[PROXY_USERNAME] = username.trim()
            it[PROXY_PASSWORD] = password
        }
    }.also {
        val cleared = username.isBlank() || password.isEmpty()
        LerNetLog.i(
            "proxy",
            DiagnosticJournal.wire(
                DiagEvent.PROXY_CRED,
                DiagKind.EDGE,
                "outcome" to if (cleared) "cleared" else "set",
            ),
        )
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        preferences.edit {
            // Previous versions remembered a pair of display names across all future switches.
            it.remove(LEGACY_BANNER)
            block(it)
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val modeRaw = this[MODE]
        val mode = RunMode.entries.firstOrNull { it.name == modeRaw } ?: RunMode.FULL_VPN
        return AppSettings(
            mode = mode,
            activeProfileId = this[ACTIVE_PROFILE],
            selectedFolderId = this[SELECTED_FOLDER],
            reconnect = reconnect(),
            healthUrl = this[HEALTH_URL]?.let(HealthEndpoint::saved)?.url ?: HealthEndpoint.DEFAULT,
            failoverEnabled = this[FAILOVER] ?: false,
            failoverGroupId = this[FAILOVER_GROUP],
            logLevel = DiagnosticLevels.apply(this[LOG_LEVEL] ?: "warn").let { this[LOG_LEVEL] ?: "warn" },
            journalMaxMb = JournalCeiling.mb(this[JOURNAL_MB] ?: JournalCeiling.DEFAULT_MB),
            engineDefaults = EngineDefaults(
                tunMtu = (this[TUN_MTU] ?: 1500).coerceIn(1280, 9000),
                // The old «потоков на соединение» value (xmux_concurrency) is not carried over: the pool is now
                // bounded by connections, 2 by default, 1 with «Один канал».
                xmuxChannels = (this[XMUX_CHANNELS] ?: XhttpMode.DEFAULT_CHANNELS).coerceIn(1, 2),
                directDnsServer = this[DIRECT_DNS_SERVER]?.takeIf { EngineDefaults.validIpv4(it) } ?: "1.1.1.1",
                tlsRecordFragment = this[TLS_RECORD_FRAGMENT] ?: false,
                realityKeyShare = RealityKeyShare.fromStorage(this[REALITY_KEY_SHARE]).storage,
                bypassApps = this[BYPASS_APPS].orEmpty().sorted(),
            ),
            defaultDnsPolicy = DnsPolicy.fromStorage(this[DEFAULT_DNS_POLICY] ?: DnsPolicy.DEFAULT.name),
            lockdownHintDismissed = this[LOCKDOWN_HINT_DISMISSED] ?: false,
            notificationsAsked = this[NOTIFICATIONS_ASKED] ?: false,
            edgeAlert = this[EDGE_ALERT] ?: false,
            interfaceScale = (this[INTERFACE_SCALE] ?: 100).coerceIn(85, 150),
            reduceMotion = this[REDUCE_MOTION] ?: false,
            notificationHintDismissed = this[NOTIFICATION_HINT_DISMISSED] ?: false,
            proxyUsername = this[PROXY_USERNAME].orEmpty(),
            proxyPassword = this[PROXY_PASSWORD].orEmpty(),
        )
    }

    private companion object {
        val MODE = stringPreferencesKey("mode")
        val ACTIVE_PROFILE = stringPreferencesKey("active_profile")
        val SELECTED_FOLDER = stringPreferencesKey("selected_folder")
        val HEALTH_URL = stringPreferencesKey("health_url")
        val MAX_ATTEMPTS = intPreferencesKey("max_attempts")
        val BACKOFF_INITIAL = longPreferencesKey("backoff_initial")
        val BACKOFF_CAP = longPreferencesKey("backoff_cap")
        val WATCHDOG = longPreferencesKey("watchdog")
        val FAILOVER = booleanPreferencesKey("failover")
        val FAILOVER_GROUP = stringPreferencesKey("failover_group")
        val LOG_LEVEL = stringPreferencesKey("log_level")
        val LEGACY_BANNER = stringPreferencesKey("banner")
        val JOURNAL_MB = intPreferencesKey("journal_mb")
        val TUN_MTU = intPreferencesKey("tun_mtu")
        val XMUX_CHANNELS = intPreferencesKey("xmux_channels")
        val DEFAULT_DNS_POLICY = stringPreferencesKey("default_dns_policy")
        val DIRECT_DNS_SERVER = stringPreferencesKey("direct_dns_server")
        val TLS_RECORD_FRAGMENT = booleanPreferencesKey("tls_record_fragment")
        val REALITY_KEY_SHARE = stringPreferencesKey("reality_key_share")
        val BYPASS_APPS = stringSetPreferencesKey("bypass_apps")
        val LOCKDOWN_HINT_DISMISSED = booleanPreferencesKey("lockdown_hint_dismissed")
        val PROXY_USERNAME = stringPreferencesKey("proxy_username")
        val NOTIFICATIONS_ASKED = booleanPreferencesKey("notifications_asked")
        val INTERFACE_SCALE = intPreferencesKey("interface_scale")
        private val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        private val EDGE_ALERT = booleanPreferencesKey("edge_alert")
        val NOTIFICATION_HINT_DISMISSED = booleanPreferencesKey("notification_hint_dismissed")
        val PROXY_PASSWORD = stringPreferencesKey("proxy_password")
    }
}
