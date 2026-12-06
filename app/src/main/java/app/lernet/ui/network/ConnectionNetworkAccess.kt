package app.lernet.ui.network

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.controls.LocalRequestConnectionNetworkAccess
import app.lernet.vpn.DefaultNetworkMonitor

@Composable
internal fun ComponentActivity.ConnectionNetworkAccess(content: @Composable () -> Unit) {
    val inventory by DefaultNetworkMonitor.inventory.collectAsStateWithLifecycle()
    var wifiRequested by rememberSaveable { mutableStateOf(false) }
    var phoneRequested by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        DefaultNetworkMonitor.refreshIdentityAccess()
    }
    fun request(transport: String) {
        val wifi = transport == "wifi"
        if (!wifi && transport != "cellular") return
        val permission = if (wifi) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.READ_PHONE_STATE
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            if (wifi) startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            return
        }
        val alreadyRequested = if (wifi) wifiRequested else phoneRequested
        if (alreadyRequested && !shouldShowRequestPermissionRationale(permission)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            if (wifi) wifiRequested = true else phoneRequested = true
            launcher.launch(if (wifi) arrayOf(permission, Manifest.permission.ACCESS_COARSE_LOCATION) else arrayOf(permission))
        }
    }
    CompositionLocalProvider(
        LocalConnectionNetworkInventory provides inventory, LocalRequestConnectionNetworkAccess provides ::request, content = content,
    )
}
