package app.lernet.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.MainActivity
import app.lernet.ui.controls.QuickConnectionPanel
import app.lernet.ui.controls.QuickSource
import app.lernet.ui.home.HomeIntent
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.home.SwitchConfirmSheet
import app.lernet.ui.nav.ObserveVpnPermission
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.expert.*
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class QuickPanelActivity : ComponentActivity() {
    private var choose by mutableStateOf(false)
    private var expertRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        choose = intent.action == PICK
        expertRequested = intent.action == EXPERT_STATUS
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setLayout((resources.displayMetrics.widthPixels * .91f).toInt()
            .coerceAtMost((440 * resources.displayMetrics.density).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
        setFinishOnTouchOutside(true)
        setContent {
            LerNetTheme {
                val home: HomeViewModel = hiltViewModel()
                val state by home.state.collectAsStateWithLifecycle()
                val expertSignal by ExpertNotificationFeed.status.collectAsStateWithLifecycle()
                val expert = expertRequested || (ExpertVpnSession.isOwned && expertSignal != ExpertNotificationStatus.STOPPED)
                val status = state.snapshot.vpnStatus
                val sources = remember(state.groups, state.profiles) {
                    val groups = state.groups.flatMap { group -> group.profileIds.map { it to group.name } }.toMap()
                    state.groups.filter { it.profileIds.isNotEmpty() }.map { QuickSource(it.id, it.name, folder = true) } +
                        state.profiles.map { QuickSource(it.id, it.name, group = groups[it.id].orEmpty()) }
                }
                ObserveVpnPermission(home)
                QuickConnectionPanel(if (expert) stringResource(ExpertVpnNotification.label(expertSignal)) else status.text,
                    if (expert) null else state.snapshot.cause?.takeIf { status.needsAttention }?.titleRu()
                        ?: state.snapshot.serverTcpMs?.let { "До сервера · $it мс" },
                    if (expert) null else state.profiles.firstOrNull { it.id == state.snapshot.activeProfileId }?.name ?: state.activeProfile?.name,
                    sources, if (expert) expertNeedsAttention(expertSignal) else status.needsAttention, choose,
                    pick = { home.onIntent(if (it.folder) HomeIntent.SelectFolder(it.id) else HomeIntent.SelectProfile(it.id)) },
                    close = ::finish, expertExits = if (expert) ({ startActivity(exitsIntent(this)); finish() }) else null)
                state.nextSourceName?.let { SwitchConfirmSheet(it, home::onIntent, state.currentSourceName) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        choose = intent.action == PICK
        expertRequested = intent.action == EXPERT_STATUS
    }

    companion object {
        private const val PICK = "app.lernet.quick.CHOOSE"
        private const val STATUS = "app.lernet.quick.STATUS"
        private const val EXPERT_STATUS = "app.lernet.quick.EXPERT_STATUS"
        fun intent(context: Context, choose: Boolean, expert: Boolean = false) = Intent(context, QuickPanelActivity::class.java)
            .setAction(if (expert) EXPERT_STATUS else if (choose) PICK else STATUS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        private fun exitsIntent(context: Context) = Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_EXPERT_EXITS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        fun pending(context: Context, choose: Boolean, expert: Boolean = false): PendingIntent = PendingIntent.getActivity(context,
            if (expert) 1323 else if (choose) 1321 else 1320, intent(context, choose, expert),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun expertExits(context: Context): PendingIntent = PendingIntent.getActivity(context, 1322, exitsIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
