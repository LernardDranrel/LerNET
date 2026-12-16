package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.TransferMark
import app.lernet.engine.site.mark

/** No request. This is the exact host in the local journal, with each recorded port and transport. */
@Composable
internal fun SiteAddressHistory(
    host: SiteAddress,
    rows: List<SiteObservation>,
    selected: SiteObservation?,
    measuring: Boolean,
    choose: (SiteObservation) -> Unit,
) {
    var frozen by remember(host) { mutableStateOf<List<SiteObservation>?>(null) }
    val visible = rows.size > 1 || selected != null && rows.isNotEmpty() && rows.first() != selected
    if (!visible && frozen == null) return
    val summary = remember(rows) {
        val totals = rows.groupingBy { it.mark }.eachCount()
        listOf(
            TransferMark.RECEIVED to "С данными", TransferMark.OPEN to "Открыто", TransferMark.SILENT to "Без ответа",
            TransferMark.BLOCKED to "Запрещено", TransferMark.UNOBSERVED to "Итог неизвестен", TransferMark.EMPTY to "Без передачи",
        ).mapNotNull { (mark, label) -> totals[mark]?.let { "$label · $it" } }.joinToString("   ")
    }
    val update = selected?.let { previous -> rows.firstOrNull { it.updates(previous) } }
    if (visible) {
        InstrumentPlate {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Этот адрес в журнале · ${rows.size}", style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                }
                InstrumentAuxKey(
                    { frozen = rows.toList() },
                    Modifier.heightIn(min = 46.dp).testTag("site_history"), enabled = !measuring
                ) { Text("Выбрать") }
            }
            if (update != null && !measuring) {
                InstrumentAuxKey({ choose(update) }, Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag("site_refresh_observation")) {
                    Text("Обновить запись · ${siteObservedResponse(update)}")
                }
            }
        }
    }
    val snapshot = frozen ?: return
    InstrumentDialog(onDismissRequest = { frozen = null }, title = {
        Text(
            "Соединения с ${host.host}", maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }, text = {
        DialogList(
            Modifier.fillMaxWidth().heightIn(max = 410.dp).testTag("site_history_list"),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            item {
                Text(
                    "Снимок журнала. Выбор строки откроет её без запроса к сайту.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
            items(snapshot, key = SiteObservation::id) { row ->
                val clock = row.startedAtMs?.let(::siteTime) ?: "Без времени"
                val lane = siteRecordPath(row).takeUnless { row.mark == TransferMark.BLOCKED }
                val path = listOfNotNull(row.transport, row.port?.toString(), lane).joinToString(" · ")
                val answer = if (row.mark == TransferMark.SILENT) "Без ответа" else siteObservedResponse(row)
                InstrumentJackRow(
                    "$clock · $answer", path,
                    if (row == selected) "Выбрано" else "", {
                        frozen = null
                        choose(row)
                    },
                    Modifier.heightIn(min = 54.dp).testTag("site_history_${row.id}")
                )
            }
        }
    }, confirmButton = { InstrumentCommand({ frozen = null }) { Text("Закрыть") } })
}
