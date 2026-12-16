package app.lernet.ui

import android.app.Application
import android.graphics.drawable.AdaptiveIconDrawable
import app.lernet.R
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 35], application = Application::class)
class LauncherIconTest {
    @Test fun bothNormalAndThemedLaunchersHaveAnIcon() {
        val app = RuntimeEnvironment.getApplication()
        assertThat(app.applicationInfo.icon).isEqualTo(R.mipmap.ic_lernet)
        val icon = app.getDrawable(R.mipmap.ic_lernet) as AdaptiveIconDrawable
        assertThat(icon.background).isNotNull()
        assertThat(icon.foreground).isNotNull()
        assertThat(icon.monochrome).isNotNull()
    }
}
