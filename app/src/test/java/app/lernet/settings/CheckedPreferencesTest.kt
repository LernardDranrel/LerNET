package app.lernet.settings

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.lernet.vpn.BootRestorePreference
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class CheckedPreferencesTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    /** Model a persistence error *after* the new value becomes visible in the process. */
    private class FailingPreferences(private val storage: SharedPreferences) : SharedPreferences by storage {
        var failNext = false
        var throwNext = false

        override fun edit(): SharedPreferences.Editor {
            val actual = storage.edit()
            return object : SharedPreferences.Editor by actual {
                override fun commit(): Boolean {
                    check(actual.commit())
                    if (throwNext) {
                        throwNext = false
                        throw IOException("Storage unavailable")
                    }
                    if (!failNext) return true
                    failNext = false
                    return false
                }
            }
        }
    }

    @Test fun anUnrelatedCheckCannotPublishARejectedPreferenceEvenWhenTheKeyWasAbsent() {
        val prefs = FailingPreferences(context.getSharedPreferences("updates-test", Context.MODE_PRIVATE))
        prefs.failNext = true
        assertThat(prefs.commitSetting("automatic", true)).isFalse()
        assertThat(prefs.contains("automatic")).isFalse()
        assertThat(prefs.commitSetting("lastCheck", 123L)).isTrue()
        assertThat(prefs.contains("automatic")).isFalse()
        assertThat(prefs.commitSetting("automatic", false)).isTrue()
        prefs.throwNext = true
        assertThat(prefs.commitSetting("lastCheck", 456L)).isFalse()
        assertThat(prefs.getLong("lastCheck", 0L)).isEqualTo(123L)
        prefs.failNext = true
        assertThat(prefs.commitSetting("automatic", true)).isFalse()
        assertThat(prefs.getBoolean("automatic", true)).isFalse()
        assertThat(prefs.commitSetting("lastCheck", 789L)).isTrue()
        assertThat(prefs.getBoolean("automatic", true)).isFalse()
    }

    @Test fun bootApprovalRequiresAConfirmedWriteAndPreservesAnExplicitRefusalAfterAnException() {
        val prefs = FailingPreferences(context.getSharedPreferences("boot-test", Context.MODE_PRIVATE))
        val wrapper = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        assertThat(BootRestorePreference.set(wrapper, false)).isTrue()
        prefs.throwNext = true
        assertThat(BootRestorePreference.set(wrapper, true)).isFalse()
        assertThat(BootRestorePreference.enabled(wrapper)).isFalse()
        assertThat(BootRestorePreference.set(wrapper, true)).isTrue()
        assertThat(BootRestorePreference.enabled(wrapper)).isTrue()
    }
}
