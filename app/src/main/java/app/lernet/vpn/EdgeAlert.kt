package app.lernet.vpn

import android.app.Activity
import android.app.AppOpsManager
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import androidx.core.graphics.withTranslation
import app.lernet.LibraryMonitor
import app.lernet.engine.ConnectionController
import app.lernet.engine.policy.EdgeLight
import app.lernet.engine.policy.edgeLights
import app.lernet.engine.policy.edgeLink
import app.lernet.engine.redact.LerNetLog
import app.lernet.ui.controls.EdgeGlass
import app.lernet.ui.motion.systemMotionReduced
import app.lernet.vpn.expert.ExpertNotificationFeed
import app.lernet.vpn.expert.ExpertVpnNotification
import app.lernet.vpn.expert.ExpertVpnSession
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** One small, non-focusable touch target. It owns no network commands or session state. */
@Singleton
class EdgeAlert @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val monitor: LibraryMonitor,
    private val controller: ConnectionController
) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private var marker: EdgeMarkerSurface? = null
    private var current = ""
    private var light = EdgeLight.Hidden
    private var session: Job? = null
    private var foreground = 0

    fun observe(scope: CoroutineScope) {
        if (session != null) return
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                foreground++
                refresh()
            }
            override fun onActivityStopped(activity: Activity) {
                foreground = (foreground - 1).coerceAtLeast(0)
                refresh()
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        session = scope.launch(Dispatchers.Main.immediate) {
            monitor.preferences.map { it.current?.edgeAlert == true }.distinctUntilChanged().collectLatest { enabled ->
                if (!enabled) return@collectLatest
                val ops = context.getSystemService(AppOpsManager::class.java)
                val permission = AppOpsManager.OnOpChangedListener { _, _ ->
                    launch(Dispatchers.Main.immediate) { refresh() }
                }
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) = refresh()
                }
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
                try {
                    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                } catch (denied: RuntimeException) {
                    // Without lock / screen events an overlay cannot be shown safely.
                    LerNetLog.w("LerNet.Edge", "screen observer unavailable", denied)
                    return@collectLatest
                }
                val watchingPermission = try {
                    ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, permission)
                    true
                } catch (denied: RuntimeException) {
                    LerNetLog.w("LerNet.Edge", "overlay permission observer unavailable", denied)
                    false
                }
                try {
                    val links = combine(
                        controller.snapshot,
                        ExpertNotificationFeed.status,
                        ExpertVpnSession.ownership
                    ) { simple, expert, owned ->
                        if (owned) {
                            context.getString(ExpertVpnNotification.label(expert)) to expert.link
                        } else {
                            simple.vpnStatus.text to simple.vpnStatus.edgeLink
                        }
                    }.distinctUntilChanged().onEach { (text, _) ->
                        current = text
                        refresh()
                    }.map { it.second }
                    val reduced = combine(
                        monitor.savedSettings.map { it.reduceMotion },
                        systemMotionReduced(context)
                    ) { app, system -> app || system }
                    edgeLights(links, reduced, SystemClock::elapsedRealtime).collect { frame ->
                        val visibilityChanged = light.visible != frame.visible
                        light = frame
                        if (visibilityChanged) refresh() else marker?.show(light, current)
                    }
                } finally {
                    light = EdgeLight.Hidden
                    remove()
                    if (watchingPermission) {
                        runCatching { ops.stopWatchingMode(permission) }
                            .onFailure { LerNetLog.w("LerNet.Edge", "overlay permission observer cleanup", it) }
                    }
                    runCatching { context.unregisterReceiver(receiver) }
                        .onFailure { LerNetLog.w("LerNet.Edge", "screen observer cleanup", it) }
                }
            }
        }
    }

    private fun remove() {
        marker?.let { view -> runCatching { manager.removeViewImmediate(view) } }
        marker = null
    }

    private fun refresh() {
        val allowed = light.visible &&
            foreground == 0 &&
            runCatching {
                Settings.canDrawOverlays(context) &&
                    !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
                    context.getSystemService(PowerManager::class.java).isInteractive
            }.getOrDefault(false)
        if (!allowed) {
            remove()
            return
        }
        marker?.let {
            it.show(light, current)
            return
        }
        val dp = context.resources.displayMetrics.density
        val view = EdgeMarkerSurface(context).apply { show(light, current) }
        val params = WindowManager.LayoutParams(
            (48 * dp).toInt(), (58 * dp).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        runCatching {
            manager.addView(view, params)
            marker = view
        }
            .onFailure { LerNetLog.w("LerNet.Edge", "overlay unavailable", it) }
    }
}

private fun openEdgePanel(context: Context) {
    runCatching { context.startActivity(QuickPanelActivity.intent(context, true)) }
        .onFailure { LerNetLog.w("LerNet.Edge", "quick panel unavailable", it) }
}

internal class EdgeMarkerSurface @JvmOverloads constructor(
    context: Context,
    onOpen: () -> Unit = { openEdgePanel(context) },
) : FrameLayout(context) {
    private val lens = edgeMarker(context, "", onOpen)
    init {
        addView(lens, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun show(light: EdgeLight, status: String) = with(lens) {
        alpha = light.brightness
        val label = if (light.recovering) "Связь восстановлена" else status
        val glyph = if (light.recovering) "✓" else "!"
        if (contentDescription != "LerNET · $label") contentDescription = "LerNET · $label"
        if (text.toString() != glyph) {
            text = glyph
            setTextColor(if (light.recovering) Color.rgb(166, 230, 202) else Color.rgb(255, 215, 164))
        }
    }
}

internal fun edgeMarker(context: Context, status: String, onOpen: () -> Unit): TextView =
    TextView(context).apply {
        text = "!"
        textSize = 23f
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(Color.rgb(255, 215, 164))
        contentDescription = "LerNET · $status"
        background = EdgeLensDrawable()
        setOnClickListener { onOpen() }
    }

private class EdgeLensDrawable : Drawable() {
    private val rim = PathParser.createPathFromPathData(EdgeGlass.body)
    private val body = Path(rim).apply { close() }
    private val upper = PathParser.createPathFromPathData(EdgeGlass.highlight)
    private val lower = PathParser.createPathFromPathData(EdgeGlass.inner)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(1f, 4f, 43f, 52f, EdgeGlass.colors, null, Shader.TileMode.CLAMP)
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    override fun onLayoutDirectionChanged(layoutDirection: Int): Boolean = true

    override fun draw(canvas: Canvas) {
        canvas.withTranslation(bounds.left.toFloat(), bounds.top.toFloat()) {
            // Keep the glass flush with the start edge. The TextView draws the glyph independently.
            if (layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                translate(bounds.width().toFloat(), 0f)
                scale(-1f, 1f)
            }
            scale(bounds.width() / 48f, bounds.height() / 58f)
            drawPath(body, fill)
            border.strokeWidth = 1.15f
            border.color = 0xCDB1C9C1.toInt()
            drawPath(rim, border)
            border.color = 0xA6FFFFFF.toInt()
            drawPath(upper, border)
            border.strokeWidth = .9f
            border.color = 0x519DDACF
            drawPath(lower, border)
        }
    }
    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        invalidateSelf()
    }
    override fun setColorFilter(filter: ColorFilter?) {
        fill.colorFilter = filter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
