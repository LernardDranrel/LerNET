package app.lernet.desktop

import app.lernet.config.model.DnsPolicy
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.engine.compile.RealityKeyShare
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.routing.RoutePatterns
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.update

internal class DesktopSettings(
    private val shelf: DesktopShelf,
    private val tunnel: WindowsBoxProcess,
    private val signInSync: (Boolean) -> WindowsAutostart.Outcome,
) {
    private val mutable = shelf.mutable
    private val state = shelf.state

    fun setHealthUrl(url: String): Boolean {
        val next = HealthEndpoint.saved(url) ?: return false
        return shelf.change { it.copy(healthUrl = next.url) }
    }
    fun setQuickAttempts(attempts: Int) = shelf.change { it.copy(quickAttempts = attempts.coerceIn(1, 20)) }
    fun setBackoffCap(seconds: Int) = shelf.change { it.copy(backoffCapSeconds = seconds.coerceIn(5, 120)) }
    fun setStrictRoute(enabled: Boolean) = shelf.change { it.copy(strictRoute = enabled) }

    /** Empty pair returns to random credentials; applies on the next connection. */
    fun setProxyCredentials(username: String, password: String): Boolean {
        val user = username.trim()
        val cleared = user.isEmpty() && password.isEmpty()
        if (!cleared && (!LocalProxyAccess.valid(user) || !LocalProxyAccess.valid(password))) return false
        val ok = shelf.change {
            it.copy(proxyUsername = if (cleared) "" else user, proxyPassword = if (cleared) "" else password)
        }
        if (ok) {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(DiagEvent.PROXY_CRED, DiagKind.EDGE, "outcome" to if (cleared) "cleared" else "set")
            )
        }
        return ok
    }
    fun setCrashGuard(enabled: Boolean) = shelf.change { it.copy(crashGuard = enabled) }

    /** Persist the user's intent before asking Windows to apply it. */
    fun setAutostart(enabled: Boolean) = synchronized(shelf) {
        if (shelf.change { it.copy(autostart = enabled) }) syncAutostart()
    }
    fun setInterfaceScale(percent: Int) {
        shelf.change { it.copy(interfaceScale = percent.coerceIn(85, 150)) }
    }
    fun setReduceMotion(reduced: Boolean) {
        shelf.change { it.copy(reduceMotion = reduced) }
    }
    fun setEdgeAlert(enabled: Boolean) {
        shelf.change { it.copy(edgeAlert = enabled) }
    }

    private val startupOrder = AtomicLong()
    private val startupLock = Any()

    /** Serialise system writes. The preference is intent, the result is reported separately. */
    fun syncAutostart(sync: (Boolean) -> WindowsAutostart.Outcome = signInSync): Unit = synchronized(shelf) {
        if (!shelf.readable) return
        val enabled = state.value.saved.autostart
        val order = startupOrder.incrementAndGet()
        mutable.update { ui ->
            val previousError = (ui.startup?.outcome as? WindowsAutostart.Outcome.Failed)?.message
            ui.copy(
                startup = WindowsAutostart.Feedback(enabled),
                message = if (ui.message == previousError) "" else ui.message
            )
        }
        thread(name = "lernet-windows-autostart", isDaemon = true) {
            synchronized(startupLock) {
                if (order != startupOrder.get()) return@synchronized
                val result = runCatching { sync(enabled) }.getOrElse {
                    WindowsAutostart.Outcome.Failed("Не удалось проверить запуск при входе. Повторите попытку.")
                }
                mutable.update { ui ->
                    if (order != startupOrder.get() || enabled != ui.saved.autostart) {
                        ui
                    } else {
                        ui.copy(
                            startup = WindowsAutostart.Feedback(enabled, result),
                            message = (result as? WindowsAutostart.Outcome.Failed)?.message ?: ui.message
                        )
                    }
                }
            }
        }
    }
    fun setDefaultDnsPolicy(policy: DnsPolicy) = shelf.change { it.copy(defaultDnsPolicy = policy.name) }
    fun setTlsRecordFragment(enabled: Boolean) = shelf.change { it.copy(tlsRecordFragment = enabled) }
    fun setRealityKeyShare(value: RealityKeyShare) = shelf.change { it.copy(realityKeyShare = value.storage) }

    /** The kernel looks up the literal file name. Preserve case and allow removal of legacy invalid entries. */
    fun setBypassApps(names: Collection<String>, expected: List<String> = state.value.saved.bypassApps): Boolean = synchronized(shelf) {
        if (expected != state.value.saved.bypassApps) {
            shelf.showMessage("Список программ уже изменился. Проверьте исключения заново.")
            return false
        }
        if (names.any { it !in expected && !RoutePatterns.processFileName(it) }) {
            shelf.showMessage("Проверьте имя файла программы. Путь и шаблоны здесь не подходят.")
            return false
        }
        val ordered = names.distinct().sortedWith(compareBy<String> { it.lowercase() }.thenBy { it })
        return ordered == expected || shelf.change { it.copy(bypassApps = ordered) }
    }
    fun setJournalMaxMb(value: Int): Boolean {
        if (!shelf.change { it.copy(journalMaxMb = value.coerceIn(1, 500)) }) return false
        tunnel.setJournalLimit(state.value.saved.journalMaxMb)
        return true
    }
    fun setTunMtu(value: Int) = shelf.change { it.copy(tunMtu = value.coerceIn(1280, 9000)) }
    fun setDirectDnsServer(value: String) = shelf.change { it.copy(directDnsServer = value.trim()) }
    fun setLogLevel(level: String) = shelf.change { it.copy(logLevel = level) }

    /** «Один канал»: XHTTP carries everything over one connection instead of two. */
    fun setXmuxSingleChannel(enabled: Boolean) = shelf.change {
        it.copy(xmuxChannels = if (enabled) XhttpMode.SINGLE_CHANNEL else XhttpMode.DEFAULT_CHANNELS)
    }
}
