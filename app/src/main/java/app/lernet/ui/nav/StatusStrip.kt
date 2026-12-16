package app.lernet.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.StatusWords

internal enum class StripTone { OK, WAIT, BAD, OFF }

internal data class StripStatus(val text: String, val tone: StripTone)

/**
 * Audit G1 (mockup m5): one line «● Подключено · Нидерланды · DNS работает» on every secondary screen,
 * so the user always sees whether the VPN is on. Expert, when its own scheme is running, wins.
 */
@Composable
internal fun stripStatus(
    snapshot: ConnectionSnapshot,
    profileName: String?,
    expert: ExpertRuntimeState?,
    reserved: Boolean = false,
): StripStatus {
    when (ExpertPult.controlStatus(expert, reserved)) {
        PultStatus.WORKING -> {
            val count = expert?.connections.orEmpty().count { it.active == true }
            return StripStatus(
                stringResource(
                    R.string.status_expert_running,
                    pluralStringResource(R.plurals.connections_count, count, count)
                ),
                StripTone.OK
            )
        }
        PultStatus.HOLDING -> return StripStatus(StatusWords.EXPERT_FAULT, StripTone.BAD)
        PultStatus.CHECKING -> return StripStatus(
            if (expert?.networkRecovering == true && expert.networkReason != null) {
                StatusWords.EXPERT_WAIT
            } else {
                StatusWords.EXPERT_CHECK
            },
            StripTone.WAIT
        )
        PultStatus.APPLYING -> return StripStatus(StatusWords.EXPERT_APPLY, StripTone.WAIT)
        PultStatus.STARTING -> return StripStatus(stringResource(R.string.status_expert_starting), StripTone.WAIT)
        PultStatus.STOPPING -> return StripStatus(stringResource(R.string.status_expert_stopping), StripTone.WAIT)
        PultStatus.PROBLEM -> return StripStatus(stringResource(R.string.status_expert_failed), StripTone.BAD)
        PultStatus.OFF, null -> Unit
    }
    val vpn = snapshot.vpnStatus
    val text = if (vpn == VpnStatus.ONLINE) StatusWords.connected(profileName, snapshot.dnsOk) else vpn.text
    return StripStatus(
        text,
        when (vpn.tone) {
            VpnTone.WARNING, VpnTone.PROGRESS -> StripTone.WAIT
            VpnTone.GOOD -> StripTone.OK
            VpnTone.BAD -> StripTone.BAD
            VpnTone.OFF -> StripTone.OFF
        }
    )
}

/** Draws under the system status bar; the screen below must not pad for the status bar again. */
@Composable
internal fun StatusStrip(status: StripStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (dot, background) = when (status.tone) {
        StripTone.OK -> Color(0xFF3DDC84) to Color(0xFF3DDC84).copy(alpha = .14f)
        StripTone.WAIT -> scheme.tertiary to scheme.tertiary.copy(alpha = .14f)
        StripTone.BAD -> scheme.error to scheme.error.copy(alpha = .14f)
        StripTone.OFF -> scheme.onSurfaceVariant to scheme.surfaceVariant
    }
    Box(modifier.fillMaxWidth().background(background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.status_open), onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .testTag("status_strip"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Text(
                status.text, style = MaterialTheme.typography.labelMedium, color = scheme.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
    }
}
