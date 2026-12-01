package app.lernet.vpn

import android.app.AppOpsManager
import android.app.Application
import android.app.Activity
import android.os.Bundle
import android.app.KeyguardManager
import android.content.*
import android.graphics.*
import android.graphics.drawable.Drawable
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
                val watchingPermission = try {
                    ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, permission)
                    true
                } catch (denied: SecurityException) {
                    LerNetLog.w("LerNet.Edge", "overlay permission observer unavailable", denied)
                    false
                }
                try {
                    combine(controller.snapshot, ExpertNotificationFeed.status) { simple, expert ->
                        if (ExpertVpnSession.isOwned) {
                            if (expertNeedsAttention(expert)) context.getString(ExpertVpnNotification.label(expert)) else null
                        } else simple.vpnStatus.takeIf { it.needsAttention }?.text
                    }.distinctUntilChanged().collect { current = it; refresh() }
                } finally {
                    current = null
                    remove()
                    if (watchingPermission) runCatching { ops.stopWatchingMode(permission) }
                        .onFailure { LerNetLog.w("LerNet.Edge", "overlay permission observer cleanup", it) }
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
        text = "!"; textSize = 23f; gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(Color.rgb(255, 215, 164))
        contentDescription = "LerNET · $status"
        background = EdgeLensDrawable()
        setOnClickListener { onOpen() }
    }

private class EdgeLensDrawable : Drawable() {
    private val rim = androidx.core.graphics.PathParser.createPathFromPathData(app.lernet.ui.controls.EdgeGlass.body)!!
    private val body = Path(rim).apply { close() }
    private val upper = androidx.core.graphics.PathParser.createPathFromPathData(app.lernet.ui.controls.EdgeGlass.highlight)!!
    private val lower = androidx.core.graphics.PathParser.createPathFromPathData(app.lernet.ui.controls.EdgeGlass.inner)!!
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(1f, 4f, 43f, 52f, app.lernet.ui.controls.EdgeGlass.colors, null, Shader.TileMode.CLAMP)
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    override fun draw(canvas: Canvas) {
        val saved = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 48f, bounds.height() / 58f)
        canvas.drawPath(body, fill)
        border.strokeWidth = 1.15f; border.color = 0xCDB1C9C1.toInt(); canvas.drawPath(rim, border)
        border.color = 0xA6FFFFFF.toInt(); canvas.drawPath(upper, border)
        border.strokeWidth = .9f; border.color = 0x519DDACF; canvas.drawPath(lower, border)
        canvas.restoreToCount(saved)
    }
    override fun setAlpha(alpha: Int) { fill.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { fill.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
