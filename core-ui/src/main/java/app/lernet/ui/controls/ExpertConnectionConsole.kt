package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.ExpertUptime
import app.lernet.routing.policy.PolicyTarget
import kotlinx.coroutines.delay

@Composable
fun ExpertConnectionConsole(
    state: ExpertConsoleState,
    onCheckedChange: (Boolean) -> Unit,
    source: ExpertConsoleSource,
    onOpenExits: () -> Unit,
    reducedMotion: Boolean,
) {
    val status = state.status
    val statusText = state.statusText
    val signal = status.signal()
    val uptime = state.runningSinceEpochMs?.takeIf { ExpertPult.showsUptime(status) }?.let { since ->
        val now by produceState(System.currentTimeMillis(), since) {
            while (true) {
                value = System.currentTimeMillis()
                delay(1_000)
            }
        }
        ExpertUptime.label(status, since, now)
    }
    ConnectionConsole(
        ConsoleReading(
            status = statusText,
            hint = state.statusHint,
            signal = signal,
            elapsed = uptime,
            statusTag = "expert_pult_headline",
        ),
        controls = ConsolePower(
            power = {
                NetworkLever(
                    state.checked,
                    onCheckedChange,
                    LeverReading(
                        accessibleName = "Постоянный туннель: $statusText",
                        stateLabel = ExpertPult.lever(status),
                        lamp = when (state.health) {
                            ExpertTunnelHealth.OFF -> NetworkLeverLamp.OFF
                            ExpertTunnelHealth.PENDING -> NetworkLeverLamp.PENDING
                            ExpertTunnelHealth.HEALTHY -> NetworkLeverLamp.HEALTHY
                            ExpertTunnelHealth.ERROR -> NetworkLeverLamp.ERROR
                        },
                        lampDescription = statusText,
                    ),
                    enabled = state.enabled,
                    reducedMotion = reducedMotion,
                )
            },
            controlLabel = "ТУННЕЛЬ",
        ),
        slot = ConsoleSource(
            source = { ExpertSourceBay(source, ExpertPult.running(status), reducedMotion, onOpenExits) },
            sourceLabel = "ВЫХОД",
            sourceCaption = "ПО УМОЛЧАНИЮ",
            compactSource = source.target == PolicyTarget.Direct || source.target == PolicyTarget.Block,
        ),
        modifier = Modifier.testTag("expert_console"),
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
            CassetteSource(
                source.name,
                subtitle = source.label,
                sourceId = source.target.toString(),
                labelKind = cassette,
            ),
            CassetteControls("Открыть выходы", onChoose = open, buttonTitle = "Выходы"),
            reading = CassetteReading(
                latencyMs = source.latencyMs.takeIf { running },
                activeExit = if (running) source.activeExit() else null,
                verified = running && source.phase == ExitPhase.READY && (source.latencyMs ?: 0) > 0,
                latencyLabel = "HTTPS",
            ),
            reducedMotion = reducedMotion,
            modifier = Modifier.testTag("expert_source"),
        )
    } else {
        DirectSourceKey(source, open)
    }
    if (running && source.coveredFailures > 0) {
        Text(
            "Выбранный выход отвечает. Сбоев в резерве · ${source.coveredFailures}",
            Modifier.testTag("expert_backup_notice"), color = LightGuide.hold, style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun ExpertConsoleSource.activeExit() = when (phase) {
    ExitPhase.READY -> physicalName
    ExitPhase.SLEEPING -> "Спит"
    ExitPhase.STARTING -> "Пуск…"
    ExitPhase.DRAINING -> "Завершение…"
    ExitPhase.DEGRADED, ExitPhase.FAILED -> "Сбой"
    null -> null
}

@Composable
private fun DirectSourceKey(source: ExpertConsoleSource, open: () -> Unit) {
    InstrumentKey(open, Modifier.widthIn(max = 530.dp).fillMaxWidth().testTag("expert_source")) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 243.dp * LocalDensity.current.fontScale
            val accent = if (source.target == PolicyTarget.Block) LightGuide.hold else LightGuide.accent
            val glyph: @Composable () -> Unit = { KeyIcon(KeyGlyph.Branch, Modifier.size(24.dp), tint = accent) }
            val title: @Composable () -> Unit = {
                Text(source.name, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
                Text(source.label, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
            }
            if (compact) {
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 142.dp).padding(horizontal = 3.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)
                ) {
                    glyph()
                    title()
                    Text("Выходы ›", style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 112.dp).padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    glyph()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { title() }
                    Text("Выходы ›", style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
                }
            }
        }
    }
}
