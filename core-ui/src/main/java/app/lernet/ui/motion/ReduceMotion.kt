package app.lernet.ui.motion

import app.lernet.ui.controls.LocalInstrumentMotionReduced
import android.provider.Settings
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private fun Context.motionDisabled(): Boolean = listOf(Settings.Global.ANIMATOR_DURATION_SCALE,
    Settings.Global.TRANSITION_ANIMATION_SCALE).any { Settings.Global.getFloat(contentResolver, it, 1f) == 0f }

fun systemMotionReduced(context: Context) = callbackFlow {
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { trySend(context.motionDisabled()) }
    }
    for (setting in listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE))
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(setting), false, observer)
    trySend(context.motionDisabled())
    awaitClose { context.contentResolver.unregisterContentObserver(observer) }
}.distinctUntilChanged()

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return LocalInstrumentMotionReduced.current || remember(context) { context.motionDisabled() }
}

fun motionMs(reduceMotion: Boolean, millis: Int): Int = if (reduceMotion) 0 else millis

fun <T> motionTween(reduceMotion: Boolean, millis: Int) = tween<T>(motionMs(reduceMotion, millis))
