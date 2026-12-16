package app.lernet.ui.motion

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private val motionSettings = listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE)

private fun Context.motionDisabled(): Boolean = motionSettings.any { key ->
    runCatching { Settings.Global.getFloat(contentResolver, key, 1f) == 0f }.getOrDefault(false)
}

fun systemMotionReduced(context: Context) = callbackFlow {
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            trySend(context.motionDisabled())
        }
    }
    // A vendor may restrict individual settings. Keep all readable ones live.
    motionSettings.forEach { key ->
        runCatching { context.contentResolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer) }
    }
    trySend(context.motionDisabled())
    awaitClose { runCatching { context.contentResolver.unregisterContentObserver(observer) } }
}.distinctUntilChanged()

/** Observe once per window and re-read on resume, including when the window was in the background. */
@Composable
fun rememberSystemMotionReduced(): Boolean {
    val context = LocalContext.current
    val initial = remember(context) { context.motionDisabled() }
    return remember(context) { systemMotionReduced(context) }.collectAsStateWithLifecycle(initial).value
}

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return LocalInstrumentMotionReduced.current || remember(context) { context.motionDisabled() }
}

fun motionMs(reduceMotion: Boolean, millis: Int): Int = if (reduceMotion) 0 else millis

fun <T> motionTween(reduceMotion: Boolean, millis: Int) = tween<T>(motionMs(reduceMotion, millis))
