package app.lernet.ui.network

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import app.lernet.R
import app.lernet.vpn.legacyLocationForWifi
import app.lernet.vpn.locationForWifi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class NetworkAccessTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun noSilentRequestAndResultSurvivesRecreationWithoutDependingOnResume() {
        val app = ui.activity.application
        val access = Manifest.permission.READ_PHONE_STATE
        shadowOf(app).denyPermissions(access)
        val results = mutableListOf<String>()
        val inputs = mutableListOf<Any?>()
        var pending = -1
        var denySettings = false
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
                inputs.add(input)
                pending = requestCode
                if (denySettings) throw SecurityException()
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        lateinit var request: (String) -> Unit
        val restore = StateRestorationTester(ui)
        restore.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                request = rememberNetworkAccess { results.add(it) }
            }
        }
        ui.runOnIdle {
            request("ethernet")
            assertTrue(inputs.isEmpty())
            request("cellular")
            request("wifi")
            assertEquals(listOf(access), (inputs.single() as Array<*>).toList())
            assertTrue(results.isEmpty())
        }
        restore.emulateSavedInstanceStateRestore()
        ui.runOnIdle {
            assertTrue(results.isEmpty())
            assertTrue(registry.dispatchResult(pending, mapOf(access to false)))
            assertEquals(listOf("cellular"), results)
            request("cellular")
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, (inputs.last() as Intent).action)
            assertEquals("package:" + app.packageName, (inputs.last() as Intent).dataString)
            assertTrue(registry.dispatchResult(pending, ActivityResult(Activity.RESULT_CANCELED, null)))
            assertEquals(2, results.size)
            denySettings = true
            request("cellular")
            assertEquals(3, results.size)
            assertEquals(app.getString(R.string.network_access_missing), ShadowToast.getTextOfLatestToast())
            shadowOf(app).grantPermissions(access)
            request("cellular")
            assertEquals(4, results.size)
            assertEquals(3, inputs.size)
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun wifiRequiresBothPermissionAndTheSystemSwitch() {
        val app = ui.activity.application
        val system = Settings.Secure.LOCATION_MODE
        val resolver = app.contentResolver
        Settings.Secure.putInt(resolver, system, Settings.Secure.LOCATION_MODE_OFF)
        assertEquals(false, locationForWifi(app))
        assertEquals(false, legacyLocationForWifi(app))
        assertEquals(NetworkAccessAction.PERMISSION, networkAccessAction(true, false, false, false, false))
        assertEquals(NetworkAccessAction.LOCATION_SETTINGS, networkAccessAction(true, true, false, true, false))
        assertEquals(NetworkAccessAction.APP_SETTINGS, networkAccessAction(true, false, false, true, false))
        assertEquals(NetworkAccessAction.PERMISSION, networkAccessAction(true, false, false, true, true))
        assertEquals(NetworkAccessAction.UNAVAILABLE, networkAccessAction(true, true, null, false, false))
        Settings.Secure.putInt(resolver, system, Settings.Secure.LOCATION_MODE_HIGH_ACCURACY)
        assertEquals(true, locationForWifi(app))
        assertEquals(true, legacyLocationForWifi(app))
        assertEquals(NetworkAccessAction.REFRESH, networkAccessAction(true, true, true, true, false))
        val hidden = AndroidRadioText.source(AndroidRadio(true, ssid = "prior", locationGranted = true, locationOn = null), 1)
        assertEquals(AndroidRadioText.NAME_LOCATION_UNKNOWN, hidden.rows.single().fields["Имя сети"])
        assertFalse(hidden.complete)
    }
}
