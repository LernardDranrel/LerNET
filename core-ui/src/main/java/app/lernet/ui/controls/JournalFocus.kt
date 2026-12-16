package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Exclude undated rows, even if they happen to sit next to a match in the retained buffer. */
data class JournalMoment(val atMs: Long) {
    fun includes(start: Long) = start > 0L && start - atMs in -30_000L..30_000L
}

@Composable
fun JournalFocus(moment: JournalMoment, reset: () -> Unit) {
    val clock = remember(moment) { SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT).format(Date(moment.atMs)) }
    Row(
        Modifier.fillMaxWidth().phosphorDisplay().testTag("journal_moment").padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("Начало соединений", style = MaterialTheme.typography.labelLarge, color = LightGuide.phosphor)
            Text("$clock ± 30 с", style = MaterialTheme.typography.bodyMedium, color = LightGuide.accent)
        }
        InstrumentAuxKey(reset, Modifier.testTag("journal_moment_reset")) { Text("Всё время") }
    }
}

private data class ClearScope(val hidden: Boolean = false, val recording: Boolean = false)

/** Freeze the actual rows, not their indices, while the journal continues to receive traffic. */
@Composable
fun <T> ClearRequestHistory(
    rows: List<T>,
    visible: List<T>,
    closed: (T) -> Boolean,
    recorded: Int = 0,
    dismiss: () -> Unit,
    confirm: (Set<T>, Boolean) -> Unit,
) {
    val all = remember { rows.filterTo(linkedSetOf(), closed) }
    val shown = remember { visible.filterTo(linkedSetOf()) { it in all } }
    val hidden = all.size - shown.size
    val decision = rememberDialogOptions(ClearScope())
    val shownOptions = decision.options
    val (includeHidden, recording) = shownOptions
    val cancel = decision.once(dismiss)
    val requests = if (includeHidden) all else shown
    InstrumentDialog(cancel, title = { Text("Очистить запросы?") }, scroll = rememberScrollState(), text = {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "Записей к удалению · " + requests.size, Modifier.testTag("journal_clear_count"),
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                "Открытые соединения и новые записи сохранятся. График и технический журнал останутся.",
                style = MaterialTheme.typography.bodyMedium
            )
            if (hidden > 0) {
                InstrumentToggleRow(
                    includeHidden, {
                        val current = decision.options
                        decision.update(current, current.copy(hidden = it))
                    },
                    Modifier.fillMaxWidth().testTag("journal_clear_hidden"),
                    role = Role.Checkbox, padding = PaddingValues(vertical = 6.dp)
                ) {
                    Text("Включить скрытые фильтром · $hidden", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                }
            }
            if (recorded > 0) {
                InstrumentToggleRow(
                    recording, {
                        val current = decision.options
                        decision.update(current, current.copy(recording = it))
                    }, Modifier.fillMaxWidth().testTag("journal_clear_recording"),
                    role = Role.Checkbox, padding = PaddingValues(vertical = 6.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Удалить живую запись · $recorded", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "Все строки до открытия этого окна, независимо от фильтра.",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    }
                }
            }
        }
    }, dismissButton = {
        InstrumentAuxKey(cancel, Modifier.testTag("journal_clear_cancel")) { Text("Отмена") }
    }, confirmButton = {
        key(shownOptions) {
            InstrumentCommand(
                {
                    if ((requests.isNotEmpty() || recording) &&
                        decision.accept(shownOptions)
                    ) {
                        confirm(requests, recording)
                    }
                }, Modifier.testTag("journal_clear_yes"),
                enabled = requests.isNotEmpty() || recording
            ) {
                Text(
                    when {
                        !recording -> "Очистить"
                        requests.isEmpty() -> "Удалить запись"
                        else -> "Удалить и запись"
                    }
                )
            }
        }
    })
}
