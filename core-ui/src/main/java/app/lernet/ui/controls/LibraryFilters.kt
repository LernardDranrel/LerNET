package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.unit.dp
import app.lernet.config.model.LibraryFilter

private val LibraryFilter.label: String get() = when (this) {
    LibraryFilter.ALL -> "Все кассеты"
    LibraryFilter.LOCAL -> "Свои кассеты"
    LibraryFilter.SUBSCRIPTIONS -> "Из подписок"
    LibraryFilter.UNGROUPED -> "Без папки"
    LibraryFilter.REPEATED -> "Одинаковые выходы"
    LibraryFilter.FAILED -> "Без ответа"
}

@Composable
fun LibraryFilterKey(filter: LibraryFilter, choose: (LibraryFilter) -> Unit, activate: () -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    Box {
        InstrumentIconKey({
            activate()
            open = true
        }, Modifier.testTag("library_filter")) {
            KeyIcon(
                KeyGlyph.Filter, description = "Фильтр кассет",
                tint = if (filter == LibraryFilter.ALL) LightGuide.ink else LightGuide.accent
            )
        }
        InstrumentMenu(open, { open = false }) {
            LibraryFilter.entries.forEach { option ->
                InstrumentMenuItem(text = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        InstrumentLamp(if (option == filter) LightGuide.accent else LightGuide.rim)
                        Text(option.label)
                    }
                }, onClick = {
                    open = false
                    choose(option)
                })
            }
        }
    }
}

@Composable
fun LibraryMatches(found: LibraryResults, filter: LibraryFilter, reset: () -> Unit) {
    if (!found.filtered) return
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        val text = when {
            found.preparing -> "Сверяем выходы…"
            found.ids.isEmpty() && found.folders.isNotEmpty() -> "Папок · ${found.folders.size}"
            filter == LibraryFilter.ALL -> "Найдено · ${found.ids.size}"
            else -> "${filter.label} · ${found.ids.size}"
        }
        Text(text, Modifier.weight(1f).testTag("library_found"), style = MaterialTheme.typography.bodySmall, color = LightGuide.phosphor)
        if (filter != LibraryFilter.ALL) {
            InstrumentAuxKey(reset, Modifier.testTag("library_filter_reset")) { Text("Сбросить") }
        }
    }
}
