package app.lernet.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import androidx.core.app.NotificationCompat
import app.lernet.LibraryMonitor
import app.lernet.MainActivity
import app.lernet.R
import app.lernet.config.model.Profile
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.TrafficDisplay
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.redact.LerNetLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/** Keeps the existing foreground notification in sync with the connection state. */
internal class ConnectionNotification(
    private val service: Service,
    private val channelId: String,
    private val notificationId: Int,
    private val mode: RunMode,
    private val controller: ConnectionController,
    private val monitor: LibraryMonitor,
) {
    private val manager = service.getSystemService(NotificationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var latest: NotificationContent? = null
    private var updateFailureLogged = false

    fun initial(): Notification {
        manager.createNotificationChannel(
            NotificationChannel(channelId, service.lerNetLabel, NotificationManager.IMPORTANCE_LOW),
        )
        return build(latest ?: content(controller.snapshot.value, null), starting = true)
    }

    @OptIn(FlowPreview::class)
    fun observe() {
        if (job != null) return
        job = scope.launch {
            val boost = controller.boostRuntime?.activity ?: flowOf(null)
            combine(controller.snapshot, monitor.inventory, boost) { snapshot, library, runtime ->
                content(snapshot, library.current?.profiles?.firstOrNull { it.id == snapshot.activeProfileId }, runtime?.summary())
            }.distinctUntilChanged()
                .sample(1_000L)
                .collect { next ->
                    latest = next
                    runCatching { manager.notify(notificationId, build(next)) }
                        .onSuccess { updateFailureLogged = false }
                        .onFailure {
                            if (!updateFailureLogged) LerNetLog.w(TAG, "notification update failed: ${it.message}", it)
                            updateFailureLogged = true
                        }
                }
        }
    }

    fun close() {
        job?.cancel()
        job = null
        scope.cancel()
    }

    private fun content(snapshot: ConnectionSnapshot, profile: Profile?, boost: String? = null): NotificationContent {
        val state = notificationState(snapshot, mode)
        val traffic = TrafficDisplay.format(
            snapshot.uplinkBps,
            snapshot.downlinkBps,
            snapshot.uplinkTotal,
            snapshot.downlinkTotal,
            snapshot.dnsOk,
        )
        return NotificationContent(
            status = state,
            profileName = profile?.name ?: service.getString(R.string.no_profile),
            tcpMs = if (state.state == ConnectionState.CONNECTED) snapshot.serverTcpMs else null,
            pathMs = snapshot.tunnelLatencyMs?.takeIf { state.vpn == VpnStatus.ONLINE },
            boost = boost?.takeIf { state.state == ConnectionState.CONNECTED },
            restoring = snapshot.restoringCounters,
            upRate = traffic.uplinkRate,
            downRate = traffic.downlinkRate,
            upTotal = traffic.uplinkTotal,
            downTotal = traffic.downlinkTotal,
        )
    }

    private fun build(content: NotificationContent, starting: Boolean = false): Notification {
        val status = statusText(content.status, starting)
        val title = service.getString(R.string.notification_title, service.lerNetLabel, status)
        val ping = content.tcpMs?.let { service.getString(R.string.home_tcp_ping, it) }
            ?: service.getString(R.string.notification_tcp_unknown)
        val rates = service.getString(R.string.traffic_rates, content.upRate, content.downRate)
        val totals = service.getString(R.string.traffic_totals, content.upTotal, content.downTotal)
        val shortPing = content.tcpMs?.let { service.getString(R.string.notification_tcp_short, it) }
            ?: service.getString(R.string.notification_tcp_short_unknown)
        val restoring = service.getString(R.string.counters_restoring)
        val summary = if (content.restoring) {
            "${content.profileName} · $restoring"
        } else {
            content.pathMs?.let {
                service.getString(R.string.notification_path_summary, content.profileName, it, content.upRate, content.downRate)
            } ?: service.getString(R.string.notification_summary, content.profileName, shortPing, content.upRate, content.downRate)
        }
        val details = listOfNotNull(
            service.getString(R.string.notification_profile, content.profileName),
            listOfNotNull(ping, content.pathMs?.let { service.getString(R.string.notification_path_ping, it) }).joinToString(" · "),
            content.boost,
            if (content.restoring) restoring else rates,
            totals.takeUnless { content.restoring },
        ).joinToString("\n")
        val openApp = PendingIntent.getActivity(
            service,
            0,
            Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(service, channelId)
            .setSmallIcon(if (content.status.needsAttention) R.drawable.ic_status_l_alert else R.drawable.ic_status_l)
            .setColor(content.status.vpn.tone.notificationColor)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setContentIntent(openApp)
            .addAction(R.drawable.ic_status_l, service.getString(R.string.notification_quick), QuickPanelActivity.pending(service, true))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setShowWhen(false)
            .build()
    }

    private fun statusText(status: ConnectionNotificationState, starting: Boolean): String =
        if (starting && status.vpn == VpnStatus.OFF) {
            service.getString(if (mode == RunMode.FULL_VPN) R.string.vpn_starting else R.string.notification_proxy_starting)
        } else {
            status.vpn.text
        }

    private data class NotificationContent(
        val status: ConnectionNotificationState,
        val profileName: String,
        val tcpMs: Long?,
        val pathMs: Long?,
        val boost: String?,
        val restoring: Boolean,
        val upRate: String,
        val downRate: String,
        val upTotal: String,
        val downTotal: String,
    )

    companion object {
        private const val TAG = "LerNet.Notification"
    }
}

/** The isolated build must be distinguishable from the regular VPN in system surfaces. */
internal val Context.lerNetLabel: String
    get() = applicationInfo.nonLocalizedLabel?.toString()?.takeIf(String::isNotBlank) ?: getString(R.string.app_name)

internal val VpnTone.notificationColor: Int
    get() = when (this) {
        VpnTone.BAD -> Color.rgb(211, 47, 47)
        VpnTone.WARNING, VpnTone.PROGRESS -> Color.rgb(225, 158, 55)
        VpnTone.OFF -> Color.GRAY
        VpnTone.GOOD -> Color.rgb(35, 153, 137)
    }
