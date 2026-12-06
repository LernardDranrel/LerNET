package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.ExpertUptime
import app.lernet.engine.policy.PultStatus
import app.lernet.routing.policy.PolicyTarget
import kotlinx.coroutines.delay

data class ExpertConsoleSource(
    val target: PolicyTarget,
    val name: String,
    val label: String = when (target) {
        PolicyTarget.Direct -> "Трафик по умолчанию идёт напрямую"
        PolicyTarget.Block -> "Трафик по умолчанию блокируется"
        PolicyTarget.CurrentExit -> "Выход определяется схемой"
        is PolicyTarget.Profile -> "Выход по умолчанию"
        is PolicyTarget.Folder -> "Выбор из папки"
        is PolicyTarget.Channel -> "Общий выход"
    },
    val phase: ExitPhase? = null,
    val latencyMs: Long? = null,
)

@Composable
fun ExpertConnectionConsole(
    status: PultStatus,
    health: ExpertTunnelHealth,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    runningSinceEpochMs: Long?,
    source: ExpertConsoleSource,
    onOpenExits: () -> Unit,
    reducedMotion: Boolean,
    statusText: String = ExpertPult.headline(status),
    statusHint: String? = null,
) {
    val signal = when (status) {
        PultStatus.WORKING -> LightGuide.success
        PultStatus.OFF -> LightGuide.muted
        PultStatus.PROBLEM -> LightGuide.problem
        else -> LightGuide.warning
    }
    val uptime = runningSinceEpochMs?.takeIf { ExpertPult.showsUptime(status) }?.let { since ->
        val now by produceState(System.currentTimeMillis(), since) {
            while (true) {
                value = System.currentTimeMillis()
                delay(1_000)
            }
        }
        ExpertUptime.label(status, since, now)
    }
    ConnectionConsole(
        statusText, statusHint, signal, modifier = Modifier.testTag("expert_console"),
        power = {
            NetworkLever(
                checked, onCheckedChange, "Постоянный туннель: $statusText", ExpertPult.lever(status),
                lamp = when (health) {
                    ExpertTunnelHealth.OFF -> NetworkLeverLamp.OFF
                    ExpertTunnelHealth.PENDING -> NetworkLeverLamp.PENDING
                    ExpertTunnelHealth.HEALTHY -> NetworkLeverLamp.HEALTHY
                    ExpertTunnelHealth.ERROR -> NetworkLeverLamp.ERROR
                },
                lampDescription = ExpertPult.headline(status), enabled = enabled, reducedMotion = reducedMotion,
            )
        },
        source = { ExpertSourceBay(source, ExpertPult.running(status), reducedMotion, onOpenExits) },
        elapsed = uptime, controlLabel = "ТУННЕЛЬ", statusTag = "expert_pult_headline",
        sourceLabel = "ВЫХОД", sourceCaption = "ПО УМОЛЧАНИЮ",
    )
}

@Composable
private fun ExpertSourceBay(source: ExpertConsoleSource, running: Boolean, reducedMotion: Boolean, open: () -> Unit) {
    val cassette = when (source.target) {
        is PolicyTarget.Profile -> CassetteKind.PROFILE
        is PolicyTarget.Folder -> CassetteKind.FOLDER
        is PolicyTarget.Channel -> CassetteKind.CHANNEL
        else -> null
    }
    if (cassette != null) {
        ProfileSelector(
            name = source.name, subtitle = source.label, changeLabel = "Открыть выходы", onChoose = open,
            sourceId = source.target.toString(), latencyMs = source.latencyMs.takeIf { running },
            activeExit = if (running && source.phase == ExitPhase.READY) source.name else null,
            verified = running && source.phase == ExitPhase.READY, reducedMotion = reducedMotion,
            modifier = Modifier.testTag("expert_source"), labelKind = cassette, buttonTitle = "Выходы",
        )
    } else {
        Column(Modifier.widthIn(max = 530.dp).fillMaxWidth().testTag("expert_source"),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 98.dp).instrumentPlate(fasteners = true).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                val blocked = source.target == PolicyTarget.Block
                KeyIcon(KeyGlyph.Branch, Modifier.size(24.dp),
                    tint = if (blocked) LightGuide.problem else LightGuide.accent)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(source.name, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
                    Text(source.label, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                }
            }
            InstrumentKey(open, Modifier.align(Alignment.End)) { Text("Выходы") }
        }
    }
}
