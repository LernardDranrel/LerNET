package app.lernet.ui.home

import app.lernet.ui.controls.ConnectionConsole
import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.ui.controls.ConnectionPowerButton
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.motion.rememberReduceMotion

@Composable
internal fun ConnectionHero(
    vpn: VpnStatus,
    status: String,
    enabled: Boolean,
    onToggle: () -> Unit,
    // Holding and failure already offer the action next to their explanation.
    showAction: Boolean = true,
    source: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val signal = when (vpn.tone) {
        VpnTone.OFF -> LightGuide.muted
        VpnTone.PROGRESS -> LightGuide.accent
        VpnTone.WARNING -> LightGuide.hold
        VpnTone.GOOD -> LightGuide.success
        VpnTone.BAD -> LightGuide.problem
    }
    val action = when (vpn.action) {
        VpnAction.CONNECT -> stringResource(R.string.connect)
        VpnAction.DISCONNECT -> stringResource(R.string.disconnect)
        VpnAction.WAIT -> vpn.text
    }
    val compact = rememberCompactMetrics().compact
    var lockedUntil by remember { mutableLongStateOf(0L) }
    val hint = when {
        vpn.action == VpnAction.WAIT -> null
        !enabled -> R.string.home_choose_before_connect
        !showAction -> null
        vpn.action == VpnAction.DISCONNECT -> R.string.home_tap_disconnect
        else -> R.string.home_tap_connect
    }
    ConnectionConsole(status, hint?.let { stringResource(it) },
        if (vpn == VpnStatus.OFF) scheme.onSurface else signal, source = source, power = {
        ConnectionPowerButton(
            action = action,
            status = status,
            signal = signal,
            lit = vpn != VpnStatus.OFF,
            pending = vpn.isAwaitingResult,
            enabled = enabled,
            diameter = if (compact) 166.dp else 190.dp,
            reducedMotion = rememberReduceMotion(),
            onClick = {
                val now = SystemClock.uptimeMillis()
                if (now >= lockedUntil) {
                    lockedUntil = now + 320
                    onToggle()
                }
            },
        )
    })
}
