package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
