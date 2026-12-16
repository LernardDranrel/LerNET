package app.lernet.ui.network

import android.Manifest
import android.app.Activity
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

private fun Activity.actionFor(wifi: Boolean, access: String, asked: Boolean): NetworkAccessAction {
    val granted = checkSelfPermission(access) == PackageManager.PERMISSION_GRANTED
    val location = if (wifi && granted) locationForWifi(this) else null
    return networkAccessAction(wifi, granted, location, asked, !asked || granted || shouldShowRequestPermissionRationale(access))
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
        val action = activity.actionFor(wifi, access, if (wifi) wifiRequested else phoneRequested)
        val launched = activity.launchAccess(
            action, { complete() }, { settings.launch(it) },
        ) {
            permission.launch(if (wifi) arrayOf(access, Manifest.permission.ACCESS_COARSE_LOCATION) else arrayOf(access))
            if (wifi) wifiRequested = true else phoneRequested = true
        }
        if (!launched) complete(failed = true)
    }
}

private fun Activity.launchAccess(
    action: NetworkAccessAction,
    refresh: () -> Unit,
    open: (Intent) -> Unit,
    request: () -> Unit,
): Boolean = when (action) {
    NetworkAccessAction.REFRESH -> {
        refresh()
        true
    }
    NetworkAccessAction.UNAVAILABLE -> false
    NetworkAccessAction.LOCATION_SETTINGS -> launchSystemActivity { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
    NetworkAccessAction.APP_SETTINGS -> launchSystemActivity {
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
    NetworkAccessAction.PERMISSION -> launchSystemActivity { request() }
}

@Composable
internal fun ComponentActivity.ConnectionNetworkAccess(content: @Composable () -> Unit) {
    val inventory by DefaultNetworkMonitor.inventory.collectAsStateWithLifecycle()
    val request = rememberNetworkAccess()
    CompositionLocalProvider(
        LocalConnectionNetworkInventory provides inventory, LocalRequestConnectionNetworkAccess provides request, content = content,
    )
}
