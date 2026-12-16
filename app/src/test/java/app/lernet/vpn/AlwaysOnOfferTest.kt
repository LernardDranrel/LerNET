package app.lernet.vpn

import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import app.lernet.MainActivity
import app.lernet.R
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class AlwaysOnOfferTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @After fun reset() {
        AlwaysOnOffer.consume()
    }

    @Test
    fun offerOpensLerNetWithConnectAction() {
        shadowOf(manager).setNotificationsEnabled(true)
        AlwaysOnOffer.show(context)
        val posted = shadowOf(manager).allNotifications.single()
        assertThat(shadowOf(posted).contentTitle.toString()).isEqualTo(context.getString(R.string.always_on_offer_title))
        val intent = shadowOf(posted.contentIntent).savedIntent
        assertThat(intent.action).isEqualTo(AlwaysOnOffer.ACTION_CONNECT_LAST)
        val target = context.packageManager.getActivityInfo(requireNotNull(intent.component), 0)
        assertThat(target.exported).isFalse()
        assertThat(target.targetActivity ?: target.name).isEqualTo("app.lernet.MainActivity")
    }

    @Test fun onlyThePrivateOneShotEntryCanRequestConnection() {
        shadowOf(manager).setNotificationsEnabled(true)
        AlwaysOnOffer.show(context)
        val posted = shadowOf(manager).allNotifications.single()
        val tap = shadowOf(posted.contentIntent).savedIntent
        val publicLaunch = Intent(tap).setClass(context, MainActivity::class.java)
        assertThat(AlwaysOnOffer.takeTap(context, publicLaunch)).isFalse()
        val history = Intent(tap).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertThat(AlwaysOnOffer.takeTap(context, history)).isFalse()
        assertThat(AlwaysOnOffer.connectRequested.value).isFalse()
        assertThat(AlwaysOnOffer.takeTap(context, tap)).isTrue()
        assertThat(AlwaysOnOffer.consume()).isTrue()
        assertThat(AlwaysOnOffer.takeTap(context, tap)).isFalse()
        assertThat(AlwaysOnOffer.consume()).isFalse()
    }

    @Test
    fun tapIsTakenExactlyOnceAndRemovesTheOffer() {
        shadowOf(manager).setNotificationsEnabled(true)
        AlwaysOnOffer.show(context)
        AlwaysOnOffer.onTapped(context)
        assertThat(shadowOf(manager).allNotifications).isEmpty()
        assertThat(AlwaysOnOffer.connectRequested.value).isTrue()
        assertThat(AlwaysOnOffer.consume()).isTrue()
        assertThat(AlwaysOnOffer.consume()).isFalse()
    }

    @Test fun cancelAlsoDisarmsAnUndeliveredTapAndRevokesTheNotificationAction() {
        shadowOf(manager).setNotificationsEnabled(true)
        AlwaysOnOffer.show(context)
        val tap = shadowOf(manager).allNotifications.single().contentIntent
        AlwaysOnOffer.cancel(context)
        Assert.assertThrows(PendingIntent.CanceledException::class.java) { tap.send() }
        AlwaysOnOffer.onTapped(context)
        AlwaysOnOffer.cancel(context)
        assertThat(AlwaysOnOffer.consume()).isFalse()
    }

    @Test
    fun nothingPostedWhenNotificationsAreOff() {
        shadowOf(manager).setNotificationsEnabled(false)
        AlwaysOnOffer.show(context)
        assertThat(shadowOf(manager).allNotifications).isEmpty()
    }
}
