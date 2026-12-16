package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.TrafficBoundary
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** An accepted change is visible immediately. Only the running route's own reply turns it green. */
@Composable
fun FailoverNotice(
    fromName: String,
    toName: String,
    groupName: String,
    verified: Boolean,
    writeWarning: String? = null,
    onDismiss: () -> Unit,
) {
    InstrumentPlate(Modifier.testTag("home_failover")) {
        Text(
            if (verified) "Резерв отвечает" else "Смена конфига",
            color = if (verified) LightGuide.success else LightGuide.ink, style = MaterialTheme.typography.titleSmall
        )
        Text("Папка «$groupName» · $fromName → $toName", style = MaterialTheme.typography.bodyLarge)
        if (writeWarning != null) {
            Text(
                writeWarning, Modifier.testTag("home_backup_write_failed"),
                style = MaterialTheme.typography.bodyMedium, color = LightGuide.warning
            )
        }
        InstrumentAuxKey(onDismiss, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_failover_dismiss")) {
            Text("Скрыть")
        }
    }
}

/** The fact that no candidate replied is independent of the platform's leak guard. */
@Composable
fun FailoverPanel(
    report: FailoverReport,
    boundary: TrafficBoundary,
    modifier: Modifier = Modifier,
    actions: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val clock = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val attempts = report.attempts.asReversed()
    var expanded by rememberSaveable(report.groupId, report.groupName) { mutableStateOf(false) }
    val limit = 3
    InstrumentPlate(modifier.testTag("failover_report")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            InstrumentLamp(LightGuide.warning)
            Text(
                report.groupName?.let { "В папке «$it» пока нет замены" } ?: "Пока нет проверенной замены",
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium
            )
        }
        report.nextRetry?.let {
            Text("Интервал до повтора · $it", color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        }
        Column(
            Modifier.fillMaxWidth().phosphorDisplay().padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val shown = if (expanded) attempts else attempts.take(limit)
            shown.forEach { attempt ->
                Column {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(attempt.name, Modifier.weight(1f), color = LightGuide.ink, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            Instant.ofEpochMilli(attempt.atMs).atZone(ZoneId.systemDefault()).format(clock),
                            color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Text(attempt.reason, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                }
            }
            if (attempts.isEmpty()) Text("Ждём проверки выходов", style = MaterialTheme.typography.bodySmall)
        }
        if (attempts.size > limit) {
            InstrumentAuxKey(
                { expanded = !expanded },
                Modifier.fillMaxWidth().testTag("failover_history")
            ) {
                Text(if (expanded) "Свернуть" else "Ещё попытки · ${attempts.size - limit}")
            }
        }
        Text(
            boundary.description, Modifier.testTag("failover_boundary"), style = MaterialTheme.typography.bodySmall,
            color = if (boundary.attention) LightGuide.warning else LightGuide.ink
        )
        actions?.invoke(this)
    }
}
