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
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.motion.systemMotionReduced
import app.lernet.engine.policy.edgeLink
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.nav.ObserveVpnPermission
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.expert.*
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class QuickPanelActivity : ComponentActivity() {
    private var expertRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        expertRequested = intent.action == EXPERT_STATUS
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setLayout((resources.displayMetrics.widthPixels * .91f).toInt()
            .coerceAtMost((440 * resources.displayMetrics.density).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
        setFinishOnTouchOutside(true)
        setContent { Panel() }
    }

    @Composable
    internal fun Panel(home: HomeViewModel = hiltViewModel()) {
        LerNetTheme {
            val state by home.state.collectAsStateWithLifecycle()
            val expertSignal by ExpertNotificationFeed.status.collectAsStateWithLifecycle()
            val expertLink by ExpertNotificationFeed.link.collectAsStateWithLifecycle()
            val expert = expertRequested || (ExpertVpnSession.isOwned && expertSignal != ExpertNotificationStatus.STOPPED)
            val status = state.snapshot.vpnStatus
            val member = state.snapshot.activeProfileId ?: state.activeProfile?.id
            val folder = state.settings.selectedFolderId
            val sources = remember(state.groups, state.profiles, member, folder) {
                val groups = state.groups.flatMap { group -> group.profileIds.map { it to group.name } }.toMap()
                state.groups.filter { it.profileIds.isNotEmpty() }.map { QuickSource(it.id, it.name, folder = true, selected = it.id == folder) } +
                    state.profiles.map { QuickSource(it.id, it.name, group = groups[it.id].orEmpty(), selected = folder == null && it.id == member) }
            }
            ObserveVpnPermission(home)
            val feedback by home.quickSwitch.feedback.collectAsStateWithLifecycle()
            val systemReduced by remember { systemMotionReduced(this@QuickPanelActivity) }.collectAsStateWithLifecycle(false)
            InstrumentAppearance(state.settings.interfaceScale, state.settings.reduceMotion || systemReduced) {
                QuickConnectionPanel(if (expert) stringResource(ExpertVpnNotification.label(expertSignal)) else status.text,
                if (expert) null else state.snapshot.cause?.takeIf { status.needsAttention }?.titleRu()
                    ?: state.snapshot.serverTcpMs?.let { "До сервера · $it мс" },
                if (expert) null else state.profiles.firstOrNull { it.id == state.snapshot.activeProfileId }?.name ?: state.activeProfile?.name,
                sources, if (expert) expertLink else status.edgeLink,
                pick = { home.quickSelect(it.id, it.folder, it.name) }, close = ::finish,
                expertExits = if (expert) ({ startActivity(exitsIntent(this)); finish() }) else null, feedback = feedback)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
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
