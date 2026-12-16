package app.lernet.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.lernet.R
import app.lernet.engine.redact.LerNetLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android started LerNET as the always-on VPN, but there is no saved connection to restore
 * (for example after an update or after the user pressed Stop). Instead of silently doing
 * nothing, offer to connect. A tap may start only the currently mounted VPN source.
 */
object AlwaysOnOffer {
    const val ACTION_CONNECT_LAST = "app.lernet.action.CONNECT_LAST"
    private const val CHANNEL_ID = "lernet_connect_offer"
    private const val NOTIFICATION_ID = 7_301
    private const val ENTRY = "app.lernet.vpn.ConnectLast"

    private val pending = MutableStateFlow(false)

    /** True while a tap on the offer waits for the home screen to connect. */
    val connectRequested: StateFlow<Boolean> = pending.asStateFlow()

    fun show(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) {
            LerNetLog.w(TAG, "always-on offer not shown: notifications are off")
            return
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.always_on_offer_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val tap = newTap(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_status_l_alert)
            .setContentTitle(context.getString(R.string.always_on_offer_title))
            .setContentText(context.getString(R.string.always_on_offer_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.always_on_offer_body)))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            LerNetLog.w(TAG, "always-on offer not shown: notification permission denied")
        } catch (failure: RuntimeException) {
            LerNetLog.w(TAG, "always-on offer failed: ${failure.javaClass.simpleName}")
        }
    }

    internal fun newTap(context: Context): PendingIntent = PendingIntent.getActivity(
        context, NOTIFICATION_ID, entry(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT,
    )

    private fun entry(context: Context) = Intent(ACTION_CONNECT_LAST)
        .setComponent(ComponentName(context, ENTRY))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** The public launcher also receives intents from other apps. Only the private alias may change the network. */
    internal fun takeTap(context: Context, intent: Intent?): Boolean {
        if (intent?.action != ACTION_CONNECT_LAST || intent.component != ComponentName(context, ENTRY)) return false
        intent.action = Intent.ACTION_MAIN
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        onTapped(context)
        return true
    }

    fun cancel(context: Context) {
        pending.value = false
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
        runCatching {
            PendingIntent.getActivity(
                context, NOTIFICATION_ID, entry(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_NO_CREATE
            )?.cancel()
        }
    }

    /** Called by the activity for a tap on the offer. */
    internal fun onTapped(context: Context) {
        cancel(context)
        pending.value = true
    }

    /** The home screen takes the request once; returns false if there was none. */
    fun consume(): Boolean = pending.compareAndSet(true, false)

    private const val TAG = "LerNET.AlwaysOn"
}
