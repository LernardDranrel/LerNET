package app.lernet.ui.home

import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.ui.controls.ConnectionConsole
import app.lernet.ui.controls.ConnectionPowerButton
import app.lernet.ui.controls.ConsolePower
import app.lernet.ui.controls.ConsoleReading
import app.lernet.ui.controls.ConsoleSource
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PowerReading
import app.lernet.ui.controls.sessionElapsed
import app.lernet.ui.motion.rememberReduceMotion

@Composable
internal fun ConnectionHero(
    reading: HeroReading,
    enabled: Boolean,
    onToggle: () -> Unit,
    showAction: Boolean = true,
    meter: (@Composable () -> Unit)? = null,
    sourceControl: (@Composable (Modifier) -> Unit)? = null,
    source: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val signal = reading.vpn.signal(reading.delayed)
    val action = when (reading.vpn.action) {
        VpnAction.CONNECT -> stringResource(R.string.connect)
        VpnAction.DISCONNECT -> stringResource(R.string.disconnect)
        VpnAction.WAIT -> reading.vpn.text
    }
    var lockedUntil by remember { mutableLongStateOf(0L) }
    val hint = reading.hint(enabled, showAction)
    ConnectionConsole(
        ConsoleReading(
            status = reading.status,
            hint = hint,
            signal = if (reading.vpn == VpnStatus.OFF) scheme.onSurface else signal,
            elapsed = sessionElapsed(reading.runningSinceEpochMs),
            link = reading.link,
        ),
        controls = ConsolePower(
            power = { diameter ->
                ConnectionPowerButton(
                    PowerReading(
                        action = action,
                        status = reading.status,
                        signal = signal,
                        lit = reading.vpn != VpnStatus.OFF,
                        pending = reading.vpn.isAwaitingResult,
                    ),
                    enabled = enabled,
                    diameter = diameter,
                    reducedMotion = rememberReduceMotion(),
                    onClick = {
                        val now = SystemClock.uptimeMillis()
                        if (now >= lockedUntil) {
                            lockedUntil = now + 320
                            onToggle()
                        }
                    },
                )
            },
            actionLabel = action.takeIf { enabled && showAction && reading.vpn.action != VpnAction.WAIT },
            meter = meter,
        ),
        slot = ConsoleSource(source = source, sourceControl = sourceControl),
    )
}

private fun VpnStatus.signal(delayed: Boolean) = if (delayed && this == VpnStatus.ONLINE) {
    LightGuide.hold
} else {
    when (tone) {
        VpnTone.OFF -> LightGuide.muted
        VpnTone.PROGRESS -> LightGuide.accent
        VpnTone.WARNING -> LightGuide.hold
        VpnTone.GOOD -> LightGuide.success
        VpnTone.BAD -> LightGuide.problem
    }
}

@Composable
private fun HeroReading.hint(enabled: Boolean, showAction: Boolean): String? = connectionHint ?: when {
    vpn == VpnStatus.WAITING_NETWORK -> "Ждём восстановления сети"
    vpn == VpnStatus.ONLINE -> "Туннель активен"
    vpn.action == VpnAction.WAIT || !showAction -> null
    !enabled -> stringResource(R.string.home_choose_before_connect)
    vpn == VpnStatus.OFF -> "Кассета установлена"
    else -> null
}
