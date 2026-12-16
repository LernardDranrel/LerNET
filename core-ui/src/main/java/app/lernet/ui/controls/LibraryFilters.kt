package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.LibraryFilter
import app.lernet.config.model.LibraryIndex
import app.lernet.config.model.LibraryItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LibraryResults(val ids: Set<String>, val preparing: Boolean, val filtered: Boolean, val folders: Set<String>) {
    fun showEmptyFolder(id: String, expanded: Boolean): Boolean =
        if (filtered) !preparing && folders.singleOrNull() == id else expanded
}

/** Names are available on the first frame. JSON decoding and repeat detection never run on the UI thread. */
@Composable
fun rememberLibraryResults(
    items: List<LibraryItem>,
    query: String,
    filter: LibraryFilter,
    failed: Set<String>,
    searching: Boolean,
    folders: Map<String, String>,
): LibraryResults {
    val basic = remember(items) { LibraryIndex.create(items, detailed = false) }
    val filtered = filter != LibraryFilter.ALL || query.isNotBlank()
    val needed = searching || filtered
    var index by remember(items) { mutableStateOf<LibraryIndex?>(null) }
    LaunchedEffect(items, needed) {
        if (needed && index == null) index = withContext(Dispatchers.Default) { LibraryIndex.create(items, detailed = true) }
    }
    val matchingFolders = remember(folders, query, filter) {
        val words = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        when {
            filter != LibraryFilter.ALL -> emptySet()
            words.isEmpty() -> folders.keys
            else -> folders.filterValues { title -> words.all { title.contains(it, ignoreCase = true) } }.keys
        }
    }
    return remember(basic, index, query, filter, failed, matchingFolders) {
        LibraryResults(
            (index ?: basic).find(query, filter, failed),
            index == null && (query.isNotBlank() || filter == LibraryFilter.REPEATED), filtered, matchingFolders
        )
    }
}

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
