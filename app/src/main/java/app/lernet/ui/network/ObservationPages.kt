package app.lernet.ui.network

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.ui.controls.ReportPage

/** One return point retains the search and scroll position of the page that opened the evidence. */
internal class ObservationPages(
    val choices: List<ReportPage>,
    val shown: String,
    val listState: LazyListState,
    val query: String,
    val updateQuery: (String) -> Unit,
    val select: (String) -> Unit,
    val back: () -> Unit,
) {
    fun openSource(id: String) = select("source-$id")
}

private fun pageIndex(sources: List<ObservationSource>): List<ReportPage> {
    val pathIds = setOf("adapters", "routes", "dns", "wlan", "radio", "wifi", "filters")
    val (path, device) = sources.distinctBy { it.id }.partition { it.id in pathIds }
    return buildList {
        add(ReportPage("findings", "Выводы", "Выводы"))
        path.forEach { add(ReportPage("source-" + it.id, it.title, "Путь")) }
        device.forEach { add(ReportPage("source-" + it.id, it.title, "Устройство")) }
        add(ReportPage("history", "История", "История"))
        if (sources.isNotEmpty()) add(ReportPage("sources", "Источники снимка", "История"))
    }
}

@Composable
internal fun rememberObservationPages(sources: List<ObservationSource>, onBack: () -> Unit): ObservationPages {
    var page by rememberSaveable { mutableStateOf("findings") }
    var origin by rememberSaveable { mutableStateOf<String?>(null) }
    var originIndex by rememberSaveable { mutableIntStateOf(0) }
    var originOffset by rememberSaveable { mutableIntStateOf(0) }
    var originQuery by rememberSaveable { mutableStateOf("") }
    var pageStartIndex by rememberSaveable { mutableIntStateOf(0) }
    var pageStartOffset by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val pages = remember(sources) { pageIndex(sources) }
    val shown = pages.firstOrNull { it.id == page }?.id ?: "findings"
    val listState = key(shown) {
        rememberLazyListState(if (shown == page) pageStartIndex else 0, if (shown == page) pageStartOffset else 0)
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun selectPage(id: String) {
        if (id == shown || pages.none { it.id == id }) return
        focus.clearFocus(force = true)
        keyboard?.hide()
        origin = shown
        originIndex = listState.firstVisibleItemIndex
        originOffset = listState.firstVisibleItemScrollOffset
        originQuery = query
        query = ""
        pageStartIndex = 0
        pageStartOffset = 0
        page = id
    }
    fun back() {
        focus.clearFocus(force = true)
        keyboard?.hide()
        val from = origin
        if (from != null && pages.any { it.id == from }) {
            query = originQuery
            pageStartIndex = originIndex
            pageStartOffset = originOffset
            page = from
            origin = null
        } else {
            onBack()
        }
    }
    BackHandler(origin != null) { back() }
    LaunchedEffect(shown, page) {
        if (shown != page) {
            page = shown
            origin = null
            query = ""
            pageStartIndex = 0
            pageStartOffset = 0
        }
    }

    return ObservationPages(pages, shown, listState, query, { query = it }, ::selectPage, ::back)
}
