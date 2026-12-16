package app.lernet.ui.network

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.R
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.controls.LocalRequestConnectionNetworkAccess
import app.lernet.ui.launchSystemActivity
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.locationForWifi

internal enum class NetworkAccessAction { PERMISSION, APP_SETTINGS, LOCATION_SETTINGS, REFRESH, UNAVAILABLE }

internal fun networkAccessAction(
    wifi: Boolean,
    granted: Boolean,
    location: Boolean?,
    previouslyAsked: Boolean,
    canAskAgain: Boolean,
): NetworkAccessAction = when {
    !granted && previouslyAsked && !canAskAgain -> NetworkAccessAction.APP_SETTINGS
    !granted -> NetworkAccessAction.PERMISSION
    !wifi || location == true -> NetworkAccessAction.REFRESH
    location == false -> NetworkAccessAction.LOCATION_SETTINGS
    else -> NetworkAccessAction.UNAVAILABLE
}

/** Return exactly once through the launcher that opened Android, including after recreation.
 * An unrelated resume, such as dismissing the lock screen, is not a permission result. */
@Composable
internal fun rememberNetworkAccess(onResult: (String) -> Unit = {}): (String) -> Unit {
    val activity = LocalActivity.current
    val context = LocalContext.current
    var wifiRequested by rememberSaveable { mutableStateOf(false) }
    var phoneRequested by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    fun complete(failed: Boolean = false) {
        val requested = pending ?: return
        pending = null
        if (failed) Toast.makeText(context, R.string.network_access_missing, Toast.LENGTH_LONG).show()
        DefaultNetworkMonitor.refreshIdentityAccess()
        onResult(requested)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { complete() }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { complete() }
    return request@{ transport ->
        val wifi = transport == "wifi"
        if (pending != null || (!wifi && transport != "cellular")) return@request
        pending = transport
        if (activity == null) {
            complete(failed = true)
            return@request
        }
        val access = if (wifi) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.READ_PHONE_STATE
        val granted = activity.checkSelfPermission(access) == PackageManager.PERMISSION_GRANTED
        val asked = if (wifi) wifiRequested else phoneRequested
        val action = networkAccessAction(
            wifi, granted, if (wifi && granted) locationForWifi(activity) else null,
            asked, !asked || granted || activity.shouldShowRequestPermissionRationale(access)
        )
        val launched = when (action) {
            NetworkAccessAction.REFRESH -> {
                complete()
                true
            }
            NetworkAccessAction.UNAVAILABLE -> false
            NetworkAccessAction.LOCATION_SETTINGS -> launchSystemActivity {
                settings.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            NetworkAccessAction.APP_SETTINGS -> launchSystemActivity {
                settings.launch(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.packageName, null)
                    )
                )
            }
            NetworkAccessAction.PERMISSION -> launchSystemActivity {
                permission.launch(if (wifi) arrayOf(access, Manifest.permission.ACCESS_COARSE_LOCATION) else arrayOf(access))
                if (wifi) wifiRequested = true else phoneRequested = true
            }
        }
        if (!launched) complete(failed = true)
    }
}

@Composable
internal fun ComponentActivity.ConnectionNetworkAccess(content: @Composable () -> Unit) {
    val inventory by DefaultNetworkMonitor.inventory.collectAsStateWithLifecycle()
    val request = rememberNetworkAccess()
    CompositionLocalProvider(
        LocalConnectionNetworkInventory provides inventory, LocalRequestConnectionNetworkAccess provides request, content = content,
    )
}
