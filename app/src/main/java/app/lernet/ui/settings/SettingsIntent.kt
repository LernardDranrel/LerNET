package app.lernet.ui.settings

import androidx.annotation.StringRes
import app.lernet.R
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.RunMode
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.RealityKeyShare
import app.lernet.engine.compile.XhttpMode
import app.lernet.ui.controls.SettingPanel

enum class SettingField(val panel: SettingPanel, @param:StringRes val title: Int) {
    ATTEMPTS(SettingPanel.RECOVERY, R.string.max_attempts),
    WATCHDOG(SettingPanel.RECOVERY, R.string.watchdog_seconds),
    BACKOFF(SettingPanel.RECOVERY, R.string.backoff_cap_seconds),
    HEALTH(SettingPanel.RECOVERY, R.string.settings_write_health),
    LOG_LEVEL(SettingPanel.LOGGING, R.string.log_level),
    MTU(SettingPanel.DEFAULTS, R.string.cfg_tun_mtu),
    TLS_FRAGMENT(SettingPanel.DEFAULTS, R.string.settings_write_fragment),
    KEY_SHARE(SettingPanel.DEFAULTS, R.string.settings_write_share),
    XMUX(SettingPanel.DEFAULTS, R.string.cfg_xmux),
    DNS_POLICY(SettingPanel.DEFAULTS, R.string.settings_write_policy),
    DNS_SERVER(SettingPanel.DEFAULTS, R.string.settings_write_dns),
    APPS(SettingPanel.APPS, R.string.apps_title),
    PROXY(SettingPanel.PROXY, R.string.settings_write_proxy),
    MODE(SettingPanel.RUNTIME, R.string.settings_mode_row),
    SCALE(SettingPanel.APPEARANCE, R.string.settings_write_scale),
    MOTION(SettingPanel.APPEARANCE, R.string.settings_write_motion),
    ALERT(SettingPanel.INTEGRATION, R.string.settings_alert_title),
    BOOT(SettingPanel.INTEGRATION, R.string.settings_boot_row),
    JOURNAL(SettingPanel.LOGGING, R.string.settings_journal_limit),
}

/** Never retain the rejected value or the exception text. */
data class SettingIssue(val field: SettingField, val attempt: Long)

sealed class SettingsIntent {
    sealed class Edit(val field: SettingField) : SettingsIntent() {
        // Generated descriptions would include credentials, URL paths and the installed apps.
        final override fun toString(): String = "SettingsEdit($field)"
    }

    data class SetBootRestore(val enabled: Boolean) : Edit(SettingField.BOOT)

    data class SetMaxAttempts(val value: Int) : Edit(SettingField.ATTEMPTS)

    data class SetWatchdogSeconds(val value: Int) : Edit(SettingField.WATCHDOG)

    data class SetBackoffCapSeconds(val value: Int) : Edit(SettingField.BACKOFF)

    data class SetHealthUrl(val value: String) : Edit(SettingField.HEALTH)

    data class SetLogLevel(val level: String) : Edit(SettingField.LOG_LEVEL)

    /** Apply each control to the latest committed record, including edits from other surfaces. */
    sealed class EngineEdit(field: SettingField) : Edit(field) {
        internal fun applyTo(current: EngineDefaults): EngineDefaults = when (this) {
            is SetTunMtu -> current.copy(tunMtu = value.coerceIn(1280, 9000))
            is SetTlsRecordFragment -> current.copy(tlsRecordFragment = enabled)
            is SetRealityKeyShare -> current.copy(realityKeyShare = value.storage)
            is SetXmuxSingleChannel -> current.copy(
                xmuxChannels = if (enabled) XhttpMode.SINGLE_CHANNEL else XhttpMode.DEFAULT_CHANNELS,
            )
            is SetBypassApps -> current.copy(bypassApps = merge(current.bypassApps))
            is SetDirectDnsServer -> {
                require(EngineDefaults.validIpv4(value))
                current.copy(directDnsServer = value)
            }
        }
    }

    data class SetTunMtu(val value: Int) : EngineEdit(SettingField.MTU)
    data class SetTlsRecordFragment(val enabled: Boolean) : EngineEdit(SettingField.TLS_FRAGMENT)
    data class SetRealityKeyShare(val value: RealityKeyShare) : EngineEdit(SettingField.KEY_SHARE)

    data class SetXmuxSingleChannel(val enabled: Boolean) : EngineEdit(SettingField.XMUX)

    data class SetDefaultDnsPolicy(val value: DnsPolicy) : Edit(SettingField.DNS_POLICY)

    data class SetDirectDnsServer(val value: String) : EngineEdit(SettingField.DNS_SERVER)

    /** Apply only the checkboxes that changed, even when two clicks saw the same frame. */
    data class SetBypassApps(val previous: Set<String>, val packages: Set<String>) : EngineEdit(SettingField.APPS) {
        /** Keep only explicit choices. A later click overrides the earlier one even if the first edit fails. */
        internal fun after(pending: SetBypassApps?): SetBypassApps {
            val add = packages - previous
            val remove = previous - packages
            return SetBypassApps(
                previous = (pending?.previous.orEmpty() - add) + remove,
                packages = (pending?.packages.orEmpty() - remove) + add,
            )
        }

        fun merge(current: List<String>): List<String> =
            ((current.toSet() - (previous - packages)) + (packages - previous)).sorted()
    }

    data class SetProxyCredentials(val username: String, val password: String) : Edit(SettingField.PROXY)

    data class SetMode(val mode: RunMode) : Edit(SettingField.MODE)
    data class SetInterfaceScale(val percent: Int) : Edit(SettingField.SCALE)
    data class SetReduceMotion(val reduced: Boolean) : Edit(SettingField.MOTION)
    data class SetEdgeAlert(val enabled: Boolean) : Edit(SettingField.ALERT)

    data class ProposeJournal(val mb: Int) : SettingsIntent()

    data class ConfirmJournal(val mb: Int) : SettingsIntent()

    data object DismissJournal : SettingsIntent()

    data class Acknowledge(val issue: SettingIssue) : SettingsIntent()
}
