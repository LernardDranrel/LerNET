package app.lernet.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.core.graphics.drawable.toDrawable
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.MainActivity
import app.lernet.config.model.LibraryLabels
import app.lernet.engine.policy.edgeLink
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.QuickConnectionPanel
import app.lernet.ui.controls.QuickPanelActions
import app.lernet.ui.controls.QuickPanelReading
import app.lernet.ui.controls.QuickSource
import app.lernet.ui.controls.rememberQuickModeGate
import app.lernet.ui.controls.rememberQuickSearch
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.home.LibraryOpening
import app.lernet.ui.home.rememberLibraryLabels
import app.lernet.ui.motion.rememberSystemMotionReduced
import app.lernet.ui.nav.ObserveVpnPermission
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.expert.ExpertNotificationFeed
import app.lernet.vpn.expert.ExpertVpnNotification
import app.lernet.vpn.expert.ExpertVpnSession
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class QuickPanelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        window.setLayout(
            (resources.displayMetrics.widthPixels * .91f).toInt()
                .coerceAtMost((440 * resources.displayMetrics.density).toInt()),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
        setFinishOnTouchOutside(true)
        setContent { Panel() }
    }

    @Composable
    internal fun Panel(home: HomeViewModel = hiltViewModel()) {
        LerNetTheme {
            val state by home.state.collectAsStateWithLifecycle()
            ObserveVpnPermission(home)
            if (state.loading || state.libraryIssue != null) {
                InstrumentAppearance(state.settings.interfaceScale, true) {
                    LibraryOpening(state.libraryIssue, home::retryLibrary, compact = true)
                }
                return@LerNetTheme
            }
            ConnectedPanel(home, state)
        }
    }

    @Composable
    private fun ConnectedPanel(home: HomeViewModel, shown: HomeUiState) {
        val expertSignal by ExpertNotificationFeed.status.collectAsStateWithLifecycle()
        // A notification can outlive a failed handover. Follow the VPN lease while this panel is open.
        val expert by ExpertVpnSession.ownership.collectAsStateWithLifecycle()
        val status = shown.snapshot.vpnStatus
        val member = shown.snapshot.activeProfileId ?: shown.activeProfile?.id
        val folder = shown.settings.selectedFolderId
        val labels = rememberLibraryLabels(shown.profiles, shown.groups)
        val sources = remember(labels, member, folder) { labels.sources(shown, member, folder) }
        val feedback by home.quick.progress.feedback.collectAsStateWithLifecycle()
        val path by home.diagnostics.pathReading.collectAsStateWithLifecycle()
        val activity = home.diagnostics.boostRuntime?.activity?.collectAsStateWithLifecycle()?.value
        val boost = BoostSession(folder, status, expert).quickSummary(activity)
        val systemReduced = rememberSystemMotionReduced()
        InstrumentAppearance(shown.settings.interfaceScale, shown.settings.reduceMotion || systemReduced) {
            val review = rememberQuickModeGate(home.quick.progress, expert)
            val search = rememberQuickSearch(expert)
            BackHandler(enabled = search.visible && !expert, onBack = search::finish)
            val details = shown.snapshot.cause?.takeIf { status.needsAttention }?.titleRu()
                ?: shown.snapshot.serverTcpMs?.let { "До сервера · $it мс" }
            val panel = QuickPanelReading(
                status = if (expert) stringResource(ExpertVpnNotification.label(expertSignal)) else status.text,
                detail = details.takeUnless { expert },
                active = if (expert) null else labels.standaloneProfiles[member] ?: shown.activeProfile?.name,
                link = if (expert) expertSignal.link else status.edgeLink,
                feedback = feedback,
                path = path,
                boostSummary = boost,
            )
            QuickConnectionPanel(
                panel,
                sources,
                QuickPanelActions(
                    pick = { home.quick.choose(it.id, it.folder, it.standalone(labels), review, shown) },
                    close = ::finish,
                    expertExits = if (expert) ::openExits else null,
                    checkPath = home.diagnostics::checkPathNow,
                ),
                // After the IME has had its turn, Back must return to the shelf. Otherwise the
                // focus system can take the key just to unfocus the field, leaving the filter up.
                modifier = Modifier.onPreviewKeyEvent { event ->
                    if (!search.visible || event.key != Key.Back) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) search.finish()
                    true
                },
                search = search,
            )
        }
    }

    private fun openExits() {
        startActivity(exitsIntent(this))
        finish()
    }

    private fun LibraryLabels.sources(shown: HomeUiState, member: String?, folder: String?): List<QuickSource> =
        shown.groups.filter { it.profileIds.isNotEmpty() }.map {
            QuickSource(it.id, folders.getValue(it.id), folder = true, selected = it.id == folder)
        } + shown.profiles.map {
            QuickSource(
                it.id, profiles.getValue(it.id), group = owner(it.id).orEmpty(),
                selected = folder == null && it.id == member
            )
        }

    companion object {
        private const val PICK = "app.lernet.quick.CHOOSE"
        private const val STATUS = "app.lernet.quick.STATUS"
        private const val EXPERT_STATUS = "app.lernet.quick.EXPERT_STATUS"
        fun intent(context: Context, choose: Boolean, expert: Boolean = false) = Intent(context, QuickPanelActivity::class.java)
            .setAction(
                if (expert) {
                    EXPERT_STATUS
                } else if (choose) {
                    PICK
                } else {
                    STATUS
                }
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        private fun exitsIntent(context: Context) = Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_EXPERT_EXITS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        fun pending(context: Context, choose: Boolean, expert: Boolean = false): PendingIntent = PendingIntent.getActivity(
            context,
            if (expert) {
                1323
            } else if (choose) {
                1321
            } else {
                1320
            },
            intent(context, choose, expert),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        fun expertExits(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 1322, exitsIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
