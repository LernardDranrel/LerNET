package app.lernet.ui.nav

import android.Manifest
import android.app.Activity
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import app.lernet.engine.log.CrashTrail
import app.lernet.ui.home.HomeEvent
import app.lernet.ui.home.HomeViewModel
import kotlinx.coroutines.launch

@Composable
internal fun ObserveVpnPermission(homeViewModel: HomeViewModel) {
    val context = LocalContext.current
    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        homeViewModel.onVpnPermissionResult(result.resultCode == Activity.RESULT_OK)
    }
    val quickVpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        homeViewModel.onQuickVpnPermissionResult(it.resultCode == Activity.RESULT_OK)
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> homeViewModel.onNotificationPermissionResult(granted) }
    LaunchedEffect(homeViewModel) {
        homeViewModel.events.collect { event ->
            when (event) {
                HomeEvent.RequestVpnPermission, HomeEvent.RequestQuickVpnPermission -> {
                    val quick = event == HomeEvent.RequestQuickVpnPermission
                    val deliver = if (quick) homeViewModel::onQuickVpnPermissionResult else homeViewModel::onVpnPermissionResult
                    try {
                        val prepare = VpnService.prepare(context)
                        CrashTrail.mark("ui vpn permission needed=${prepare != null}")
                        if (prepare == null) {
                            deliver(true)
                        } else if (quick) {
                            quickVpnLauncher.launch(prepare)
                        } else {
                            vpnLauncher.launch(prepare)
                        }
                    } catch (_: RuntimeException) {
                        deliver(false)
                    }
                }
                HomeEvent.RequestNotificationPermission -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        try {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } catch (_: RuntimeException) {
                            homeViewModel.onNotificationPermissionResult(false)
                        }
                    } else {
                        homeViewModel.onNotificationPermissionResult(true)
                    }
                }
            }
        }
    }
}
