package app.lernet.vpn

import android.app.AppOpsManager
import android.app.Application
import android.app.Activity
import android.os.Bundle
import android.app.KeyguardManager
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.PowerManager
import android.provider.Settings
import android.view.*
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.lernet.engine.ConnectionController
import app.lernet.engine.redact.LerNetLog
import app.lernet.settings.SettingsStore
import app.lernet.vpn.expert.*
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** One small, non-focusable touch target. It owns no network commands or session state. */
@Singleton
class EdgeAlert @Inject constructor(@ApplicationContext private val context: Context,
    private val settings: SettingsStore, private val controller: ConnectionController) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private var marker: TextView? = null
    private var current: String? = null
    private var session: Job? = null
    private var foreground = 0

    fun observe(scope: CoroutineScope) {
        if (session != null) return
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { foreground++; refresh() }
            override fun onActivityStopped(activity: Activity) { foreground = (foreground - 1).coerceAtLeast(0); refresh() }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        session = scope.launch(Dispatchers.Main.immediate) {
            settings.settings.map { it.edgeAlert }.distinctUntilChanged().collectLatest { enabled ->
                if (!enabled) return@collectLatest
                val ops = context.getSystemService(AppOpsManager::class.java)
                val permission = AppOpsManager.OnOpChangedListener { _, _ ->
                    launch(Dispatchers.Main.immediate) { refresh() }
                }
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) = refresh()
                }
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
                }
                ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                try {
                    ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, permission)
                    combine(controller.snapshot, ExpertNotificationFeed.status) { simple, expert ->
                        if (ExpertVpnSession.isOwned) {
                            if (expertNeedsAttention(expert)) context.getString(ExpertVpnNotification.label(expert)) else null
                        } else simple.vpnStatus.takeIf { it.needsAttention }?.text
                    }.distinctUntilChanged().collect { current = it; refresh() }
                } finally {
                    current = null
                    remove()
                    ops.stopWatchingMode(permission)
                    context.unregisterReceiver(receiver)
                }
            }
        }
    }

    private fun remove() {
        marker?.let { view -> runCatching { manager.removeViewImmediate(view) } }
        marker = null
    }

    private fun refresh() {
        val status = current
        if (status == null || foreground > 0 || !Settings.canDrawOverlays(context) ||
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !context.getSystemService(PowerManager::class.java).isInteractive) { remove(); return }
        marker?.let { it.contentDescription = "LerNET · $status"; return }
        val dp = context.resources.displayMetrics.density
        val view = edgeMarker(context, status) {
            runCatching { context.startActivity(QuickPanelActivity.intent(context, false)) }
                .onFailure { LerNetLog.w("LerNet.Edge", "quick panel unavailable", it) }
        }
        val params = WindowManager.LayoutParams((48*dp).toInt(), (58*dp).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
        }
        runCatching { manager.addView(view, params); marker = view }
            .onFailure { LerNetLog.w("LerNet.Edge", "overlay unavailable", it) }
    }
}

internal fun edgeMarker(context: Context, status: String, onOpen: () -> Unit): TextView =
    TextView(context).apply {
            val dp = context.resources.displayMetrics.density
            val radius = 22 * dp
            text = "!"; textSize = 23f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.rgb(255, 215, 164))
            contentDescription = "LerNET · $status"
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xE66B7C7A.toInt(), 0xEB263A3B.toInt(), 0xE8132227.toInt())).apply {
                cornerRadii = floatArrayOf(0f,0f,radius,radius,radius,radius,0f,0f)
                setStroke(dp.toInt().coerceAtLeast(1), 0xC0C7DED6.toInt())
            }
            setOnClickListener { onOpen() }
    }
