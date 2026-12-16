package app.lernet.ui.diag

import app.lernet.config.net.AppTraffic
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.SimplePathOrigin
import app.lernet.engine.live.LiveConn
import app.lernet.engine.pathOrigin
import app.lernet.engine.site.RequestEndpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Keeps the observed endpoint separate from the site and never retains payloads. */
data class JournalIdentity(
    val id: String,
    val startedAt: Long,
    val endpoint: RequestEndpoint,
    val domain: String?,
    val uid: Int?,
    val process: String,
)

internal fun LiveConn.journalIdentity() = JournalIdentity(
    id, createdAt, RequestEndpoint(destHost, destPort), domain, uid, app,
)

/** Only the lifetime token enters UI state. Listener credentials stay behind AppTraffic. */
data class JournalPath(val origin: SimplePathOrigin, val channel: Channel, val lifetime: Any) {
    enum class Channel { DIRECT, LISTENER, POLICY }
    val confirm: Boolean get() = channel != Channel.LISTENER
}

internal fun ConnectionSnapshot.journalPath(epoch: Long, binding: AppTraffic.Binding): JournalPath? {
    val origin = pathOrigin(epoch)
    if (!binding.current || origin.waiting) return null
    return when {
        origin.live && binding.route is AppTraffic.Route.Through ->
            JournalPath(origin, JournalPath.Channel.LISTENER, binding.lifetime)
        origin.session.idle && binding.route is AppTraffic.Route.Policy ->
            JournalPath(origin, JournalPath.Channel.POLICY, binding.lifetime)
        origin.session.idle && binding.route == AppTraffic.Route.Direct ->
            JournalPath(origin, JournalPath.Channel.DIRECT, binding.lifetime)
        else -> null
    }
}

data class JournalProbe(val owner: JournalIdentity, val path: JournalPath)

enum class JournalPingStage { CHECKING, ACCEPTED, FAILED, CHANGED }

data class JournalPing(val probe: JournalProbe, val stage: JournalPingStage, val elapsedMs: Long? = null)

/** The exact intent, connection attempt and network must still own the result after the blocking call. */
internal class JournalPings(
    private val scope: CoroutineScope,
    private val current: () -> JournalPath?,
    private val measure: suspend (JournalProbe) -> Long?,
) {
    private val status = MutableStateFlow<JournalPing?>(null)
    val reading: StateFlow<JournalPing?> = status
    private var running: Job? = null

    fun clear() {
        running?.cancel()
        status.value = null
    }

    fun start(probe: JournalProbe) {
        running?.cancel()
        val changed = JournalPing(probe, JournalPingStage.CHANGED)
        if (probe.path != current()) {
            status.value = changed
            return
        }
        status.value = JournalPing(probe, JournalPingStage.CHECKING)
        running = scope.launch {
            val elapsed = if (current() == probe.path) measure(probe) else null
            if (isActive) {
                status.value = when {
                    current() != probe.path -> changed
                    elapsed != null -> JournalPing(probe, JournalPingStage.ACCEPTED, elapsed)
                    else -> JournalPing(probe, JournalPingStage.FAILED)
                }
            }
        }
    }
}
