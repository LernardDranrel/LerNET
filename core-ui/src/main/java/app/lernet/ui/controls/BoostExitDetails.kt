package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostProbeDetail
import app.lernet.engine.boost.BoostProbeRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun BoostExitDetails(rows: List<BoostProbeRow>, back: () -> Unit) {
    var search by remember { mutableStateOf("") }
    val shown = remember(search, rows) {
        rows.filter { it.counts.attempts > 0 && it.label.contains(search.trim(), true) }
    }
    val list = rememberLazyListState()
    LaunchedEffect(search) { list.scrollToItem(0) }
    InstrumentDialog(back, title = { Text("Проверки по выходам") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            InstrumentSearch(
                search, { search = it }, "Название кассеты", Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("boost_report_search")
            )
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("boost_report_list"),
                state = list, verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (shown.isEmpty()) item { Text("Совпадений нет", color = LightGuide.muted) }
                items(shown) { row ->
                    InstrumentPlate { BoostExitDetailsRow(row) }
                }
            }
        }
    }, confirmButton = { InstrumentCommand(back, Modifier.testTag("boost_report_back")) { Text("Назад") } })
}

@Composable
internal fun BoostExitDetailsRow(row: BoostProbeRow) {
    val count = row.counts
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(row.label, style = MaterialTheme.typography.titleSmall)
        if (count.attempts == 0) {
            Text("Нет замеров", color = LightGuide.muted)
        } else {
            Text(
                "Ответы · ${count.replies} из ${count.attempts}", style = MaterialTheme.typography.bodyMedium,
                color = if (count.replies == 0) LightGuide.problem else LightGuide.accent
            )
            count.medianMs?.let { Text("Отклик · $it мс", style = MaterialTheme.typography.bodySmall) }
            Text(
                "Таймауты · ${count.timeouts}   Ошибки · ${count.attempts - count.replies - count.timeouts}",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
            BoostLastFailure(row)
            if (count.attempts < 5) Text("Мало данных", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
        }
    }
}

/** Keep the last reading separate from the totals (which include earlier attempts). */
@Composable
internal fun BoostLastFailure(row: BoostProbeRow) {
    val latest = row.latest ?: return
    if (latest.outcome == BoostOutcome.REPLY) return
    val time = remember(latest.atMs) {
        SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(latest.atMs))
    }
    Text("$time · ${latest.resultText()}", style = MaterialTheme.typography.bodySmall, color = LightGuide.warning)
}

internal fun BoostProbeDetail.resultText(): String = when (outcome) {
    BoostOutcome.TIMEOUT -> "Истекло время ожидания"
    BoostOutcome.REPLY -> delayMs?.let { "$it мс" } ?: "Ответ"
    BoostOutcome.ERROR -> when (issue) {
        BoostIssue.CERTIFICATE -> "Сертификат не прошёл проверку"
        BoostIssue.TLS -> "Не удалось установить защищённое соединение"
        BoostIssue.DNS -> "DNS не вернул адрес"
        BoostIssue.CONNECTION -> "Не удалось подключиться"
        BoostIssue.INTERRUPTED -> "Соединение прервалось"
        BoostIssue.UNREACHABLE -> "Сеть недоступна"
        null -> "Ошибка проверки"
    }
}
