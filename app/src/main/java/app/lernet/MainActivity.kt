package app.lernet

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import app.lernet.engine.log.CrashTrail
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.nav.LerNetAppRoot
import app.lernet.ui.network.ConnectionNetworkAccess
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.AlwaysOnOffer
import app.lernet.vpn.DefaultNetworkMonitor
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val home by viewModels<HomeViewModel>()
    private val openExits = mutableStateOf(false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashTrail.mark("MainActivity.onCreate")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        // Start observing before Compose measures the first frame. The root then owns the live subscription.
        lifecycleScope.launch { home.state.first { !it.loading || it.libraryIssue != null } }
        CrashTrail.mark("MainActivity.setContent")
        setContent {
            LerNetTheme {
                ConnectionNetworkAccess {
                    LerNetAppRoot(openExits.value) { openExits.value = false }
                }
            }
        }
        CrashTrail.mark("MainActivity.onCreate done")
        if (savedInstanceState == null) handleLaunchAction(intent)
    }

    override fun onResume() {
        super.onResume()
        DefaultNetworkMonitor.refreshIdentityAccess()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchAction(intent)
    }

    private fun handleLaunchAction(intent: Intent?) {
        if (intent?.action == OPEN_EXPERT_EXITS) {
            intent.action = Intent.ACTION_MAIN
            openExits.value = true
        }
        AlwaysOnOffer.takeTap(this, intent)
    }

    companion object {
        const val OPEN_EXPERT_EXITS = "app.lernet.action.VIEW_EXPERT_EXITS"
    }
}
