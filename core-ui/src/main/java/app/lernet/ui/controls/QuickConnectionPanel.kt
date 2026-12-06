package app.lernet.ui.controls

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.QuickFeedback
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.EdgeLink

data class QuickSource(val id: String, val name: String, val folder: Boolean = false, val group: String = "",
    val selected: Boolean = false)

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun QuickConnectionPanel(status: String, detail: String?, active: String?, sources: List<QuickSource>, link: EdgeLink,
    pick: (QuickSource) -> Unit, close: () -> Unit, expertExits: (() -> Unit)? = null, feedback: QuickFeedback? = null,
    modifier: Modifier = Modifier) {
    val expert = expertExits != null
    var query by rememberSaveable(expert) { mutableStateOf("") }
    var searching by rememberSaveable(expert) { mutableStateOf(false) }
    var requestEntry by remember { mutableStateOf(false) }
    val entry = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun finishSearch() {
        focus.clearFocus()
        keyboard?.hide()
        requestEntry = false
        searching = false
        query = ""
    }
    val rows = remember(sources, query) {
        val filter = query.trim()
        sources.filter { it.name.contains(filter, true) || it.group.contains(filter, true) }
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(query) { if (query.isNotEmpty()) scroll.scrollToItem(0) }
    Column(modifier.fillMaxWidth().heightIn(max = 600.dp).clip(InstrumentShapes.large).instrumentDesk()
        .testTag("quick_panel").padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (expertExits == null) "Конфиги VPN" else "Выходы Эксперта", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
            if (!expert && sources.isNotEmpty()) InstrumentIconKey({
                if (searching) finishSearch() else { searching = true; requestEntry = true }
            }, Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).testTag("quick_search_open")) {
                KeyIcon(KeyGlyph.Search, description = if (searching) "Закрыть поиск" else "Найти конфиг или папку")
            }
            InstrumentAuxKey({ finishSearch(); close() }, Modifier.heightIn(min = 44.dp)) { Text("Закрыть") }
        }
        if (searching && !expert) {
            InstrumentSearch(query, { query = it }, "Конфиг или папка", Modifier.fillMaxWidth().focusRequester(entry))
            LaunchedEffect(requestEntry) {
                if (requestEntry) { entry.requestFocus(); keyboard?.show(); requestEntry = false }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            val pinStatus = maxHeight >= (280f * LocalDensity.current.fontScale).dp
            val header: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth().background(LightGuide.background), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    QuickReadout(status, detail, active, link, feedback.takeIf { expertExits == null })
                }
            }
            LazyColumn(Modifier.fillMaxWidth(), state = scroll, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (pinStatus) stickyHeader(key = "status") { header() } else item(key = "status") { header() }
                if (expertExits != null) {
                    item { LightGuideKey("Открыть выходы схемы", expertExits, Modifier.fillMaxWidth()) }
                    return@LazyColumn
                }
                if (rows.isEmpty()) item {
                    Text(if (sources.isEmpty()) "В библиотеке пока нет конфигов" else "Совпадений нет",
                        Modifier.padding(8.dp), color = LightGuide.muted)
                }
                items(rows, key = { (if (it.folder) "g:" else "p:") + it.id }) { row ->
                    val available = !row.selected && feedback?.pending != true
                    Row(Modifier.fillMaxWidth().libraryObjectSurface(row.selected)
                        .semantics { selected = row.selected }
                        .clickable(enabled = available, role = Role.Button) { finishSearch(); pick(row) }
                        .heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(35.dp), contentAlignment = Alignment.Center) { LibraryMediaGlyph(row.folder) }
                        Column(Modifier.weight(1f)) {
                            Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis, color = LightGuide.ink,
                                style = MaterialTheme.typography.titleSmall)
                            val caption = listOfNotNull(row.group.takeIf { it.isNotBlank() }, "Выбрано".takeIf { row.selected }).joinToString(" · ")
                            if (caption.isNotEmpty()) Text(caption, color = if (row.selected) LightGuide.phosphor else LightGuide.muted,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        InstrumentLamp(if (row.selected) LightGuide.warning else LightGuide.rim)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickReadout(status: String, detail: String?, active: String?, link: EdgeLink, feedback: QuickFeedback?) {
    val reduced = LocalInstrumentMotionReduced.current
    val signal by animateColorAsState(when (link) {
        EdgeLink.HEALTHY -> LightGuide.phosphor
        EdgeLink.INACTIVE -> LightGuide.muted
        EdgeLink.CHECKING -> LightGuide.warning
        EdgeLink.LOST -> LightGuide.problem
    }, tween(if (reduced) 0 else 180), label = "quick signal")
    Column(Modifier.fillMaxWidth().instrumentGlass().animateContentSize(tween(if (reduced) 0 else 160))
        .padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            InstrumentLamp(signal)
            Text(status, style = MaterialTheme.typography.titleSmall, color = signal)
        }
        val notice = feedback?.takeIf { it.result != QuickResult.Connected || link == EdgeLink.HEALTHY }
        if (notice == null) {
            active?.let { Text(it, color = LightGuide.ink, style = MaterialTheme.typography.bodyMedium) }
            detail?.takeIf { it.isNotBlank() && it != status }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
            }
        } else {
            val refusal = notice.result as? QuickResult.Refused
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                if (refusal == null) {
                    Text(notice.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, color = if (notice.pending) LightGuide.warning else LightGuide.ink)
                } else {
                    Text("Переход на «${notice.name}»", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium, color = LightGuide.muted)
                    Text(refusal.reason, style = MaterialTheme.typography.bodyMedium, color = LightGuide.problem)
                }
            }
        }
    }
}
