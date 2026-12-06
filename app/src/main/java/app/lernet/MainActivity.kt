package app.lernet

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import app.lernet.engine.log.CrashTrail
import app.lernet.ui.nav.LerNetAppRoot
import app.lernet.ui.network.ConnectionNetworkAccess
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.AlwaysOnOffer
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val openExits = androidx.compose.runtime.mutableStateOf(false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashTrail.mark("MainActivity.onCreate")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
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
        app.lernet.vpn.DefaultNetworkMonitor.refreshIdentityAccess()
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
        if (intent?.action == AlwaysOnOffer.ACTION_CONNECT_LAST) {
            intent.action = Intent.ACTION_MAIN
            AlwaysOnOffer.onTapped(this)
        }
    }

    companion object { const val OPEN_EXPERT_EXITS = "app.lernet.action.VIEW_EXPERT_EXITS" }
}
