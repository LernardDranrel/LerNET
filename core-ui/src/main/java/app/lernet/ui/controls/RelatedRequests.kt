package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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

@Composable
fun <T> RelatedRequestsKey(
    row: T,
    rows: List<T>,
    fields: (T) -> List<JournalRelation>,
    choose: (JournalRelation) -> Unit,
) {
    // Count once, on explicit request. A new burst cannot move a key under the finger.
    var options by remember { mutableStateOf<List<Pair<JournalRelation, Int>>?>(null) }
    val keys = fields(row)
    if (keys.isEmpty() && options == null) return
    InstrumentAuxKey({
        val sample = rows.map(fields)
        options = keys.map { it to sample.count(it::matches) }
    }, Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag("journal_related")) {
        KeyIcon(KeyGlyph.Filter, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Связанные запросы")
    }
    val choices = options ?: return
    fun close() {
        options = null
    }
    InstrumentDialog(onDismissRequest = ::close, title = { Text("Связанные запросы") }, scroll = rememberScrollState(), text = {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "Числа показывают совпадения во всём журнале на момент открытия. Выбор заменит текущие фильтры.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
            for ((filter, count) in choices) {
                InstrumentKey(
                    {
                        close()
                        choose(filter)
                    },
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .testTag("related_" + filter.tag)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(filter.label, style = MaterialTheme.typography.labelMedium, color = LightGuide.muted)
                        Text(filter.value, style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(count.toString(), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }, confirmButton = {
        InstrumentAuxKey(::close, Modifier.fillMaxWidth().testTag("related_cancel")) { Text("Назад") }
    })
}

@Composable
fun JournalRelationBar(relation: JournalRelation, count: Int, clear: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("related_filter").padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "${relation.label} · $count", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                relation.value, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        InstrumentIconKey(clear, Modifier.size(48.dp).testTag("related_clear")) {
            KeyIcon(KeyGlyph.Close, Modifier.size(18.dp), description = "Снять фильтр связанных запросов")
        }
    }
}
