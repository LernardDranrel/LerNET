package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
fun TechnicalJournal(entries: List<String>, modifier: Modifier = Modifier, loading: Boolean = false) {
    var query by rememberSaveable { mutableStateOf("") }
    val visible = remember(entries, query) {
        entries.asReversed().let { rows -> if (query.isBlank()) rows else rows.filter { it.contains(query.trim(), ignoreCase = true) } }
    }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        InstrumentSearch(query, { query = it }, "Найти запись", Modifier.fillMaxWidth().testTag("technical_search"))
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize().instrumentPlate().padding(10.dp)) {
                if (visible.isEmpty()) item {
                    Text(when {
                        loading -> "Чтение журнала…"
                        entries.isEmpty() -> "В журнале сеанса пока нет записей"
                        else -> "Совпадений нет"
                    }, color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
                }
                items(visible) { entry ->
                    Text(entry, Modifier.fillMaxWidth().padding(vertical = 5.dp), color = LightGuide.ink,
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(color = LightGuide.rim)
                }
            }
        }
    }
}
