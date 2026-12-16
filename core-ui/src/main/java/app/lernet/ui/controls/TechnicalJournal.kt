package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
fun TechnicalJournal(
    entries: List<String>,
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
) {
    val visible = entries.asReversed()
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        InstrumentSearch(query, onQuery, "Найти запись", Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("technical_search"))
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize().instrumentPlate().padding(10.dp)) {
                if (visible.isEmpty()) {
                    item {
                        Text(
                            when {
                                loading -> "Чтение журнала…"
                                query.isBlank() -> "В журнале сеанса пока нет записей"
                                else -> "Совпадений нет"
                            },
                            color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                items(visible) { entry ->
                    Text(
                        entry, Modifier.fillMaxWidth().padding(vertical = 5.dp), color = LightGuide.ink,
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall
                    )
                    HorizontalDivider(color = LightGuide.rim)
                }
            }
        }
    }
}

/** Choosing a short list must never include a background recording or the other applications hidden by a filter. */
@Composable
fun JournalCopyOptions(
    matching: Int,
    total: Int,
    recorded: Boolean,
    dismiss: () -> Unit,
    selection: () -> Unit,
    combined: () -> Unit,
) {
    InstrumentDialog(dismiss, title = { Text("Что скопировать?") }, scroll = rememberScrollState(), text = {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "В тексте могут остаться адреса сайтов и названия приложений. Проверьте его перед отправкой.",
                style = MaterialTheme.typography.bodyMedium
            )
            InstrumentCommand(selection, Modifier.fillMaxWidth().testTag("journal_copy_selection"), enabled = matching > 0) {
                Text(if (matching == total) "Запросы · $matching" else "Запросы по фильтру · $matching")
            }
            Text(
                when {
                    matching == 0 -> "Подходящих запросов нет."
                    matching < total -> "Скрытые строки и технический журнал останутся в приложении."
                    else -> "Только список запросов."
                },
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
            InstrumentAuxKey(combined, Modifier.fillMaxWidth().testTag("journal_copy_full")) { Text("Сводный отчёт") }
            Text(
                if (recorded) {
                    "Все запросы, живая запись и технический журнал."
                } else {
                    "Все запросы и технический журнал."
                },
                color = LightGuide.muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }, confirmButton = {
        InstrumentAuxKey(dismiss, Modifier.testTag("journal_copy_cancel")) { Text("Отмена") }
    })
}
