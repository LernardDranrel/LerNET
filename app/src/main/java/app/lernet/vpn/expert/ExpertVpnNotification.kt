package app.lernet.vpn.expert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.lernet.MainActivity
import app.lernet.R
import app.lernet.engine.text.StatusWords
import app.lernet.vpn.QuickPanelActivity
import app.lernet.vpn.lerNetLabel
import app.lernet.vpn.notificationColor

internal object ExpertVpnNotification {
    fun build(service: Context, channelId: String, status: ExpertNotificationStatus = ExpertNotificationStatus.STARTING): Notification {
        service.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channelId, service.lerNetLabel, NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            service,
            11,
            Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val message = label(status)
        val attention = expertNeedsAttention(status)
        return NotificationCompat.Builder(service, channelId)
            .setSmallIcon(if (attention) R.drawable.ic_status_l_alert else R.drawable.ic_status_l)
            .setColor(status.tone.notificationColor)
            .setContentTitle(service.getString(R.string.notification_title, service.lerNetLabel, StatusWords.EXPERT))
            .setContentText(service.getString(message))
            .setContentIntent(openApp)
            .addAction(
                R.drawable.ic_status_l,
                service.getString(R.string.expert_notification_status),
                QuickPanelActivity.pending(service, false, expert = true)
            )
            .addAction(
                R.drawable.ic_status_l,
                service.getString(R.string.expert_notification_exits),
                QuickPanelActivity.expertExits(service)
            )
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setShowWhen(false)
            .build()
    }

    fun label(status: ExpertNotificationStatus): Int = when (status) {
        ExpertNotificationStatus.CHECKING -> R.string.expert_notification_checking
        ExpertNotificationStatus.APPLYING -> R.string.expert_notification_applying
        ExpertNotificationStatus.ATTENTION -> R.string.expert_notification_attention
        ExpertNotificationStatus.ACTIVE -> R.string.expert_platform_notification_text
        ExpertNotificationStatus.OFFLINE -> R.string.expert_notification_waiting
        ExpertNotificationStatus.RECOVERING -> R.string.expert_notification_recovering
        ExpertNotificationStatus.STOPPING -> R.string.expert_notification_stopping
        ExpertNotificationStatus.FAILED -> R.string.expert_notification_failed
        ExpertNotificationStatus.STOPPED -> R.string.state_disconnected
        ExpertNotificationStatus.STARTING -> R.string.expert_platform_notification_starting
    }
}
