package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.engine.text.ShelfCheck
import app.lernet.ui.controls.EndpointObservation

internal fun DesktopUiState.inspectorEndpoint(runningMember: String?): EndpointObservation? {
    if (waitingForNetwork) return null
    val member = runningMember ?: saved.selectedProfileId ?: return null
    return probes[member]?.endpointObservation()
}

internal fun ProbeResult.endpointObservation(): EndpointObservation? {
    if (latencyIsEndToEnd || directCheckUnavailable || diagnostic) return null
    return when {
        checking || budgetWaitMs != null -> EndpointObservation.Checking
        latencyMs != null -> EndpointObservation.Answer(latencyMs)
        noResponse -> EndpointObservation.NoAnswer(message.lineSequence().first().trim().ifBlank { "Сервер не отвечает" })
        else -> null
    }
}

internal fun configCheckLine(probe: ProbeResult?): ConfigCheckWords.Line? = probe?.let {
    if (it.shelfCheck() == ShelfCheck.UNMEASURED) {
        return@let ConfigCheckWords.Line(
            it.tunnelMessage.takeIf { reason -> it.latencyIsEndToEnd && reason.isNotBlank() } ?: it.message.ifBlank { "Без замера" },
            ConfigCheckWords.Tone.NEUTRAL, "Без замера"
        )
    }
    ConfigCheckWords.line(
        checking = it.checking, budgetWaitMs = it.budgetWaitMs, serverOk = it.latencyMs != null, serverMs = it.latencyMs,
        serverChecked = it.noResponse, tunnelMs = it.tunnelLatencyMs, tunnelFailed = it.tunnelFailed,
    )
}

@Composable
internal fun ProbeMiniMetric(
    label: String,
    status: String,
    value: String,
    healthy: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = muted, fontSize = 12.sp, maxLines = 1)
        Text(
            status,
            color = if (healthy) {
                green
            } else if (status == "Нет ответа" || status == "Не работает") {
                desktopColors.error
            } else {
                muted
            },
            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            value, color = if (healthy) green else muted,
            fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}
