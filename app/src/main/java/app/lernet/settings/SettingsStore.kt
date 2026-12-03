package app.lernet.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.lernet.config.model.DnsPolicy
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.engine.RunMode
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.log.JournalCeiling
import app.lernet.engine.policy.ReconnectSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "lernet_settings")

class SettingsStore(private val context: Context) {
    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun setMode(mode: RunMode) = edit { it[MODE] = mode.name }
    suspend fun setEdgeAlert(enabled: Boolean) = edit { it[EDGE_ALERT] = enabled }

    suspend fun setInterfaceScale(percent: Int) = edit { it[INTERFACE_SCALE] = percent.coerceIn(85, 150) }
    suspend fun setReduceMotion(reduced: Boolean) = edit { it[REDUCE_MOTION] = reduced }

    suspend fun setActiveProfile(id: String?, folderId: String? = null) = edit {
        if (id == null) it.remove(ACTIVE_PROFILE) else it[ACTIVE_PROFILE] = id
        if (folderId == null) it.remove(SELECTED_FOLDER) else it[SELECTED_FOLDER] = folderId
    }

    suspend fun setResolvedProfile(id: String) = edit { it[ACTIVE_PROFILE] = id }

    suspend fun setReconnect(settings: ReconnectSettings) = edit {
        it[MAX_ATTEMPTS] = settings.maxAttempts
        it[BACKOFF_INITIAL] = settings.initialBackoffMs
        it[BACKOFF_CAP] = settings.backoffCapMs
        it[WATCHDOG] = settings.watchdogTimeoutMs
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
        it[REALITY_KEY_SHARE] = app.lernet.engine.compile.RealityKeyShare.fromStorage(defaults.realityKeyShare).storage
        it[BYPASS_APPS] = defaults.bypassApps.map(String::trim).filter(String::isNotEmpty).toSet()
    }

    suspend fun setDefaultDnsPolicy(policy: DnsPolicy) = edit { it[DEFAULT_DNS_POLICY] = policy.name }

    suspend fun setJournalMaxMb(mb: Int) = edit { it[JOURNAL_MB] = JournalCeiling.mb(mb) }

    suspend fun dismissBanner(key: String) = edit { it[BANNER] = key }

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
        app.lernet.engine.redact.LerNetLog.i(
            "proxy",
            app.lernet.config.redact.DiagnosticJournal.wire(
                app.lernet.config.redact.DiagEvent.PROXY_CRED,
                app.lernet.config.redact.DiagKind.EDGE,
                "outcome" to if (cleared) "cleared" else "set",
            ),
        )
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    private fun Preferences.toSettings(): AppSettings {
        val modeRaw = this[MODE]
        val mode = RunMode.entries.firstOrNull { it.name == modeRaw } ?: RunMode.FULL_VPN
        return AppSettings(
            mode = mode,
            activeProfileId = this[ACTIVE_PROFILE],
            selectedFolderId = this[SELECTED_FOLDER],
            reconnect = ReconnectSettings(
                maxAttempts = this[MAX_ATTEMPTS] ?: 5,
                initialBackoffMs = this[BACKOFF_INITIAL] ?: 1_000L,
                backoffCapMs = this[BACKOFF_CAP] ?: 30_000L,
                watchdogTimeoutMs = this[WATCHDOG] ?: 20_000L,
            ),
            failoverEnabled = this[FAILOVER] ?: false,
            failoverGroupId = this[FAILOVER_GROUP],
            logLevel = DiagnosticLevels.apply(this[LOG_LEVEL] ?: "warn").let { this[LOG_LEVEL] ?: "warn" },
            dismissedBannerKey = this[BANNER],
            journalMaxMb = JournalCeiling.mb(this[JOURNAL_MB] ?: JournalCeiling.DEFAULT_MB),
            engineDefaults = EngineDefaults(
                tunMtu = (this[TUN_MTU] ?: 1500).coerceIn(1280, 9000),
                // The old «потоков на соединение» value (xmux_concurrency) is not carried over: the pool is now
                // bounded by connections, 2 by default, 1 with «Один канал».
                xmuxChannels = (this[XMUX_CHANNELS] ?: app.lernet.engine.compile.XhttpMode.DEFAULT_CHANNELS).coerceIn(1, 2),
                directDnsServer = this[DIRECT_DNS_SERVER]?.takeIf { EngineDefaults.validIpv4(it) } ?: "1.1.1.1",
                tlsRecordFragment = this[TLS_RECORD_FRAGMENT] ?: false,
                realityKeyShare = app.lernet.engine.compile.RealityKeyShare.fromStorage(this[REALITY_KEY_SHARE]).storage,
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
        val MAX_ATTEMPTS = intPreferencesKey("max_attempts")
        val BACKOFF_INITIAL = longPreferencesKey("backoff_initial")
        val BACKOFF_CAP = longPreferencesKey("backoff_cap")
        val WATCHDOG = longPreferencesKey("watchdog")
        val FAILOVER = booleanPreferencesKey("failover")
        val FAILOVER_GROUP = stringPreferencesKey("failover_group")
        val LOG_LEVEL = stringPreferencesKey("log_level")
        val BANNER = stringPreferencesKey("banner")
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
