package app.lernet.vpn.expert

import android.app.Application
import android.app.Notification
import android.graphics.Color
import app.lernet.MainActivity
import app.lernet.vpn.QuickPanelActivity
import app.lernet.vpn.lerNetLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class ExpertNotificationBuildTest {
    @Test fun progressFailureAndPhysicalLossHaveDifferentShadesAndActionableSystemNotifications() {
        val app: Application = RuntimeEnvironment.getApplication()
        if (app.packageName == "app.lernet.preview.studio") assertEquals("LerNET Студия", app.lerNetLabel)
        val words = setOf("Статус", "Выходы схемы")
        val messages = mutableSetOf<String>()
        val green = Color.rgb(35, 153, 137)
        val amber = Color.rgb(225, 158, 55)
        val red = Color.rgb(211, 47, 47)
        for (status in ExpertNotificationStatus.entries) {
            val notice = ExpertVpnNotification.build(app, "review", status)
            assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
            assertEquals("${app.lerNetLabel} · Эксперт", notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            val detail = requireNotNull(notice.extras.getCharSequence(Notification.EXTRA_TEXT)).toString()
            assertTrue(detail, detail.isNotBlank() && messages.add(detail))
            val expected = when (status) {
                ExpertNotificationStatus.ACTIVE -> green
                ExpertNotificationStatus.FAILED, ExpertNotificationStatus.ATTENTION -> red
                ExpertNotificationStatus.STOPPED -> Color.GRAY
                else -> amber
            }
            assertEquals(status.name, expected, notice.color)
            assertEquals(words, notice.actions.map { it.title.toString() }.toSet())
            val quick = shadowOf(notice.actions[0].actionIntent).savedIntent
            val exits = shadowOf(notice.actions[1].actionIntent).savedIntent
            assertEquals(QuickPanelActivity::class.java.name, quick.component?.className)
            assertEquals(MainActivity::class.java.name, exits.component?.className)
            assertEquals(MainActivity.OPEN_EXPERT_EXITS, exits.action)
        }
    }
}
