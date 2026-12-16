package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.unit.dp

data class RouteChannelSource(
    val id: String,
    val path: String,
    val tokens: List<String>,
    val inactive: String? = null,
)

/** Use a lazy list even inside the scrolling desktop inspector. */
@Composable
fun RouteChannelSources(
    rows: List<RouteChannelSource>,
    open: (String) -> Unit,
    modifier: Modifier = Modifier,
    emptyMessage: String = "К этому каналу пока не ведёт ни одно правило.",
    searchLabel: String = "Правило или условие",
) {
    var query by remember { mutableStateOf("") }
    val term = query.trim()
    val choices = remember(rows, term) {
        rows.filter { row -> row.path.contains(term, true) || row.tokens.any { it.contains(term, true) } }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    Column(modifier.heightIn(max = 428.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (rows.size > 4 || term.isNotEmpty()) {
            InstrumentSearch(
                query, { query = it }, searchLabel,
                Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("channel_source_query")
            )
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).testTag("channel_source_list"),
            state = list, verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (choices.isEmpty()) {
                item {
                    Text(
                        if (rows.isEmpty()) emptyMessage else "Подходящих правил нет",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            itemsIndexed(choices, key = { _, row -> row.id }) { index, row ->
                InstrumentKey(
                    { open(row.id) },
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .testTag("channel_source:" + row.id)
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Text((index + 1).toString() + ". " + row.path, style = MaterialTheme.typography.bodyMedium)
                        val token = row.tokens.firstOrNull { it.contains(term, true) } ?: row.tokens.firstOrNull()
                        if (token != null && !row.path.contains(token, true)) {
                            Text(token, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                        }
                        row.inactive?.let { Text(it, color = LightGuide.warning, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}
