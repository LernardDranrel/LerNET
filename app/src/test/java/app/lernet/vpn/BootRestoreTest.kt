package app.lernet.vpn

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.lernet.ui.expert.ExpertRestoreGate
import app.lernet.vpn.expert.ExpertServiceRestorer
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowVpnService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class BootRestoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun decisionNeedsTheSettingAndVpnPermission() {
        assertThat(BootRestoreDecision.decide(enabled = false, permitted = true, expertWanted = true)).isEqualTo(BootRestoreDecision.OFF)
        assertThat(BootRestoreDecision.decide(enabled = true, permitted = false, expertWanted = false)).isEqualTo(
            BootRestoreDecision.NO_PERMISSION
        )
        assertThat(BootRestoreDecision.decide(enabled = true, permitted = true, expertWanted = true)).isEqualTo(BootRestoreDecision.EXPERT)
        assertThat(BootRestoreDecision.decide(enabled = true, permitted = true, expertWanted = false)).isEqualTo(BootRestoreDecision.SIMPLE)
    }

    @Test
    fun settingIsOnByDefaultAndRemembered() {
        assertThat(BootRestorePreference.enabled(context)).isTrue()
        BootRestorePreference.set(context, false)
        assertThat(BootRestorePreference.enabled(context)).isFalse()
        BootRestorePreference.set(context, true)
    }

    @Test
    fun bootRestoresQuietlyWithoutTheAlwaysOnOffer() {
        val calls = mutableListOf<Boolean>()
        SimpleServiceRestorer.register(restore = { calls += it }, clear = {}, clearForExpert = {})
        ShadowVpnService.setPrepareResult(null)
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        BootReceiver().onReceive(context, Intent("app.lernet.SOMETHING_ELSE"))
        assertThat(calls).containsExactly(false)
        BootRestorePreference.set(context, false)
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertThat(calls).containsExactly(false)
        BootRestorePreference.set(context, true)
        SimpleServiceRestorer.restore()
        assertThat(calls).containsExactly(false, true).inOrder()
        // Without VPN permission nothing starts.
        ShadowVpnService.setPrepareResult(Intent("android.net.vpn.SETUP_VPN"))
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertThat(calls).containsExactly(false, true).inOrder()
        ShadowVpnService.reset()
    }

    @Test
    fun aPreviousSystemRequestCannotBringAnExplicitlyStoppedExpertBack() {
        var wanted = true
        var starts = 0
        ExpertServiceRestorer.register({ wanted }, { starts++ }, { wanted = false })
        try {
            ExpertServiceRestorer.restore()
            assertThat(starts).isEqualTo(1)
            assertThat(ExpertServiceRestorer.shouldRestore()).isTrue()
            ExpertServiceRestorer.revoked()
            // The bootstrap service has finished releasing its handle and delivers the earlier request.
            ExpertServiceRestorer.restore()
            assertThat(starts).isEqualTo(1)
        } finally {
            ExpertServiceRestorer.register({ false }, {}, {})
        }
    }

    @Test
    fun legacyExpertChoiceCanBeRevokedAndArmedAgainAcrossNewCoordinators() {
        val prefs = context.getSharedPreferences("expert-session", Application.MODE_PRIVATE)
        assertThat(prefs.edit().putBoolean("desired", true).commit()).isTrue()
        fun load() = ExpertRestoreGate.open(context) { check(it) }
        val gate = load()
        assertThat(gate.wanted).isTrue()
        gate.finishStop(gate.stop())
        val next = load()
        assertThat(next.wanted).isFalse()
        next.runtimeReady()
        val approved = requireNotNull(next.approve(next.epoch))
        assertThat(next.arm(approved)).isTrue()
        next.finishStart(approved, running = true)
        assertThat(load().wanted).isTrue()
        next.finishStop(next.stop())
        assertThat(load().wanted).isFalse()
    }

    @Test
    fun receiverIsDeclaredForBootCompleted() {
        val receivers = context.packageManager.queryBroadcastReceivers(
            Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(context.packageName), 0,
        )
        assertThat(receivers.map { it.activityInfo.name }).contains(BootReceiver::class.java.name)
    }
}
