package app.lernet.ui.controls

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.LibraryLabels
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.QuickFeedback
import app.lernet.engine.policy.QuickResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

data class QuickSource(
    val id: String,
    val name: String,
    val folder: Boolean = false,
    val group: String = "",
    val selected: Boolean = false,
) {
    fun standalone(labels: LibraryLabels): String = if (folder) name else labels.standaloneProfiles.getValue(id)
}

@Composable
private fun QuickHeader(
    expert: Boolean,
    canSearch: Boolean,
    searching: Boolean,
    toggleSearch: () -> Unit,
    close: () -> Unit,
    searchField: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 296.dp || LocalDensity.current.fontScale > 1.22f
        val showClose = !searching || maxWidth >= 228.dp
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!searching) {
                val title = when {
                    compact -> if (expert) "Эксперт" else "Связь"
                    expert -> "Выходы Эксперта"
                    else -> "Конфиги"
                }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
            }
            if (canSearch) {
                InstrumentIconKey(
                    toggleSearch,
                    Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).testTag("quick_search_open"),
                ) {
                    if (searching) {
                        KeyIcon(KeyGlyph.Next, Modifier.rotate(180f), description = "Закрыть поиск")
                    } else {
                        KeyIcon(KeyGlyph.Search, description = "Найти конфиг или папку")
                    }
                }
            }
            if (searching) searchField(Modifier.weight(1f))
            if (!showClose) return@Row
            val exit = Modifier.testTag("quick_close")
            if (compact || searching) {
                InstrumentIconKey(close, exit.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                    KeyIcon(KeyGlyph.Eject, description = "Закрыть")
                }
            } else {
                InstrumentAuxKey(close, exit.heightIn(min = 44.dp)) { Text("Закрыть") }
            }
        }
    }
}

@Composable
private fun QuickSourceRow(row: QuickSource, pending: Boolean, pick: (QuickSource) -> Unit) {
    val tag = (if (row.folder) "quick_folder_" else "quick_profile_") + row.id
    Row(
        Modifier.fillMaxWidth().libraryObjectSurface(row.selected)
            .testTag(tag)
            .semantics { selected = row.selected }
            .clickable(enabled = !row.selected && !pending, role = Role.Button) { pick(row) }
            .heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(35.dp), contentAlignment = Alignment.Center) { LibraryMediaGlyph(row.folder) }
        Column(Modifier.weight(1f)) {
            // Generated numbers follow the name. The last line may be the only difference between siblings.
            Text(row.name, color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
            val caption = listOfNotNull(row.group.takeIf { it.isNotBlank() }, "Выбрано".takeIf { row.selected }).joinToString(" · ")
            if (caption.isNotEmpty()) {
                Text(
                    caption,
                    color = if (row.selected) LightGuide.phosphor else LightGuide.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        InstrumentLamp(if (row.selected) LightGuide.warning else LightGuide.rim)
    }
}

private class QuickListing(val matches: List<QuickSource>, private val selected: QuickSource?) {
    fun accepts(feedback: QuickFeedback, link: EdgeLink): Boolean {
        if (feedback.result == QuickResult.Connected && link != EdgeLink.HEALTHY) return false
        return feedback.visibleFor(selected?.id, selected?.folder == true)
    }
}

/** A save may reach the library one frame after its receipt. Retire a confirmation once its source leaves. */
private class QuickReceipt(private val event: QuickFeedback?) {
    private var appeared = false
    private var hidden by mutableStateOf(false)

    fun observe(available: Boolean) {
        if (available) {
            appeared = true
        } else if (appeared) {
            dismiss()
        }
    }

    fun dismiss() {
        if (event == null || event.pending || hidden) return
        hidden = true
        event.dismiss()
    }

    fun visible(available: Boolean) = event?.takeIf { available && !hidden }
}

data class QuickPanelReading(
    val status: String,
    val detail: String?,
    val active: String?,
    val link: EdgeLink,
    val feedback: QuickFeedback? = null,
    val path: PathReading? = null,
    val boostSummary: String? = null,
)

/** The system back gesture, Escape and the return key in the panel dismiss the same filter. */
@Stable
class QuickSearch internal constructor(
    open: MutableState<Boolean>,
    text: MutableState<String>,
    private val releaseFocus: () -> Unit,
) {
    var visible by open
        private set
    internal var query by text
    internal var requestEntry by mutableStateOf(false)

    internal fun start() {
        visible = true
        requestEntry = true
    }

    fun finish() {
        if (visible) releaseFocus()
        requestEntry = false
        visible = false
        query = ""
    }

    internal fun matches(sources: List<QuickSource>): List<QuickSource> {
        if (query.isBlank()) return sources
        val words = query.trim().split(Regex("\\s+"))
        return sources.filter { source ->
            words.all { word -> source.name.contains(word, true) || source.group.contains(word, true) }
        }
    }

    internal fun handle(key: KeyEvent, canSearch: Boolean, close: () -> Unit): Boolean {
        if (key.type != KeyEventType.KeyDown) return false
        when {
            key.key == Key.Escape -> if (visible) finish() else close()
            key.isCtrlPressed && key.key == Key.F && canSearch -> start()
            else -> return false
        }
        return true
    }
}

@Composable
fun rememberQuickSearch(expert: Boolean): QuickSearch {
    val open = rememberSaveable(expert) { mutableStateOf(false) }
    val text = rememberSaveable(expert) { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return remember(open, text, focus, keyboard) {
        QuickSearch(open, text) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }
}

@Composable
private fun QuickSearchInput(
    search: QuickSearch,
    only: QuickSource?,
    choose: (QuickSource) -> Unit,
    modifier: Modifier,
) {
    val entry = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    InstrumentSearch(
        search.query, { search.query = it.take(128) }, "Конфиг или папка", modifier, wellHeight = 46.dp,
        inputModifier = Modifier.testTag("quick_search").focusRequester(entry).onPreviewKeyEvent { key ->
            val accept = key.type == KeyEventType.KeyDown && key.key == Key.Enter && search.query.isNotBlank()
            if (accept && only?.selected == false) {
                choose(only)
                true
            } else {
                false
            }
        },
    )
    LaunchedEffect(search.requestEntry) {
        if (search.requestEntry) {
            entry.requestFocus()
            keyboard?.show()
            search.requestEntry = false
        }
    }
}

@Composable
fun QuickConnectionPanel(
    reading: QuickPanelReading,
    sources: List<QuickSource>,
    actions: QuickPanelActions,
    modifier: Modifier = Modifier,
    search: QuickSearch = rememberQuickSearch(actions.expertExits != null),
) {
    val expert = actions.expertExits != null
    val canSearch = !expert && sources.isNotEmpty()
    val library = rememberLazyListState()
    val list = remember(sources, search.query) {
        QuickListing(search.matches(sources), sources.firstOrNull(QuickSource::selected))
    }
    // A freshly opened desktop window has no focused child to receive Ctrl+F or Escape.
    val shortcuts = remember { FocusRequester() }
    LaunchedEffect(search.visible) {
        if (!search.visible) shortcuts.requestFocus()
    }
    LaunchedEffect(canSearch) {
        if (!canSearch && search.visible) search.finish()
    }
    // A reference to a local function compares equal across recompositions. An unchanged row still
    // needs the callback for the session the user now sees, including when Enter accepts a search.
    val choose: (QuickSource) -> Unit = { source ->
        search.finish()
        library.requestScrollToItem(0)
        actions.pick(source)
    }
    Column(
        modifier.fillMaxWidth().heightIn(max = 600.dp).clip(InstrumentShapes.large).instrumentDesk()
            .testTag("quick_panel")
            .onPreviewKeyEvent { search.handle(it, canSearch, actions.close) }
            .focusRequester(shortcuts).focusTarget()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        QuickHeader(
            expert, canSearch, search.visible && canSearch,
            toggleSearch = { if (search.visible) search.finish() else search.start() },
            close = {
                search.finish()
                actions.close()
            },
        ) { field ->
            val only = list.matches.singleOrNull()?.takeUnless { reading.feedback?.pending == true }
            QuickSearchInput(search, only, choose, field)
        }
        QuickChoices(
            reading, list, search, library, actions, choose,
            Modifier.fillMaxWidth().weight(1f, fill = false),
        )
    }
}

/** Keep the status in view when the keyboard leaves enough room for both it and the list. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun QuickChoices(
    reading: QuickPanelReading,
    list: QuickListing,
    search: QuickSearch,
    library: LazyListState,
    actions: QuickPanelActions,
    choose: (QuickSource) -> Unit,
    modifier: Modifier,
) {
    val matches = rememberLazyListState()
    val expert = actions.expertExits != null
    val searching = search.visible && !expert
    var headerHeight by remember { mutableIntStateOf(0) }
    val feedback = reading.feedback
    val available = !expert && feedback != null && list.accepts(feedback, reading.link)
    val receipt = rememberReceipt(feedback, available, library, expert)
    LaunchedEffect(search.query, searching) {
        if (searching) matches.requestScrollToItem(0)
    }
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val room = with(density) { maxHeight - headerHeight.toDp() }
        val pinStatus = headerHeight > 0 && room >= 148.dp * density.fontScale.coerceAtLeast(1f)
        val header: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxWidth().background(LightGuide.background).onSizeChanged { headerHeight = it.height }
                    .testTag("quick_status"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QuickReadout(reading, receipt.visible(available), expert, receipt::dismiss)
            }
        }
        // Keep the search result's first visible key out of the original library viewport.
        key(searching) {
            LazyColumn(
                Modifier.fillMaxWidth().testTag("quick_sources"),
                state = if (searching) matches else library,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!searching) {
                    if (pinStatus) stickyHeader(key = "status") { header() } else item(key = "status") { header() }
                }
                quickActions(actions, reading, list, searching, choose)
            }
        }
    }
}

@Composable
private fun rememberReceipt(
    feedback: QuickFeedback?,
    available: Boolean,
    library: LazyListState,
    expert: Boolean,
): QuickReceipt {
    val receipt = remember(feedback) { QuickReceipt(feedback) }
    LaunchedEffect(receipt, available) { receipt.observe(available) }
    LaunchedEffect(receipt, expert) {
        if (feedback != null && !expert) {
            library.requestScrollToItem(0)
            if (!feedback.pending && feedback.result !is QuickResult.Refused) {
                delay(6_000)
                receipt.dismiss()
            }
        }
    }
    return receipt
}

private fun LazyListScope.quickActions(
    actions: QuickPanelActions,
    reading: QuickPanelReading,
    list: QuickListing,
    searching: Boolean,
    choose: (QuickSource) -> Unit,
) {
    val expertExits = actions.expertExits
    val checkPath = actions.checkPath
    val path = reading.path
    if (expertExits != null) {
        item { LightGuideKey("Открыть выходы схемы", expertExits, Modifier.fillMaxWidth().testTag("quick_expert_exits")) }
        return
    }
    val enabled = reading.feedback?.pending != true
    if (!searching && path != null && checkPath != null) {
        item(key = "path") {
            QuickPathKey(path, enabled, checkPath)
        }
    }
    quickRows(list.matches, searching, enabled, choose)
}

private fun LazyListScope.quickRows(rows: List<QuickSource>, searching: Boolean, enabled: Boolean, choose: (QuickSource) -> Unit) {
    if (rows.isEmpty()) {
        item {
            Text(
                if (searching) "Совпадений нет" else "В библиотеке пока нет конфигов",
                Modifier.padding(8.dp), color = LightGuide.muted,
            )
        }
    }
    items(rows, key = { (if (it.folder) "g:" else "p:") + it.id }) { row ->
        QuickSourceRow(row, !enabled, choose)
    }
}

@Composable
private fun QuickReadout(
    reading: QuickPanelReading,
    notice: QuickFeedback?,
    expert: Boolean,
    dismiss: () -> Unit,
) {
    val link = reading.link
    val reduced = LocalInstrumentMotionReduced.current
    val signal by animateColorAsState(
        when (link) {
            EdgeLink.HEALTHY -> LightGuide.phosphor
            EdgeLink.INACTIVE -> LightGuide.muted
            EdgeLink.CHECKING -> LightGuide.warning
            EdgeLink.LOST -> LightGuide.problem
        },
        tween(if (reduced) 0 else 180), label = "quick signal"
    )
    Column(
        Modifier.fillMaxWidth().instrumentGlass().animateContentSize(tween(if (reduced) 0 else 160))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val refused = notice?.result is QuickResult.Refused
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            InstrumentLamp(signal)
            Column(Modifier.weight(1f)) {
                Text(reading.status, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall, color = signal)
                if (refused && link == EdgeLink.HEALTHY && !reading.active.isNullOrBlank()) {
                    Text(
                        "Сейчас · ${reading.active}", Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink,
                    )
                }
            }
            if (refused) {
                InstrumentIconKey(
                    dismiss, Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).testTag("quick_hide_notice"),
                ) { KeyIcon(KeyGlyph.Close, description = "Скрыть сообщение о переходе") }
            }
        }
        if (notice == null) {
            QuickCurrent(reading, expert)
        } else {
            QuickNotice(notice, !expert && reading.path is PathReading.Waiting)
        }
    }
}

@Composable
private fun QuickCurrent(reading: QuickPanelReading, expert: Boolean) {
    reading.active?.let {
        Text(it, Modifier.fillMaxWidth(), color = LightGuide.ink, style = MaterialTheme.typography.bodyMedium)
    }
    reading.detail?.takeIf { it.isNotBlank() && it != reading.status }?.let {
        Text(it, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
    }
    if (!expert && reading.boostSummary != null) {
        Text(
            reading.boostSummary, style = MaterialTheme.typography.bodySmall, color = LightGuide.accent,
            modifier = Modifier.fillMaxWidth().testTag("quick_boost"),
        )
    }
}

@Composable
private fun QuickNotice(notice: QuickFeedback, deferred: Boolean) {
    val refusal = notice.result as? QuickResult.Refused
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        if (refusal == null) {
            Text(
                if (notice.pending && deferred) "Ждём проверку · ${notice.name}" else notice.text, Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium, color = if (notice.pending) LightGuide.warning else LightGuide.ink,
            )
        } else {
            Text(
                "Переход на «${notice.name}»", Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelMedium, color = LightGuide.muted,
            )
            Text(refusal.reason, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = LightGuide.problem)
        }
    }
}

@Composable
private fun QuickPathKey(path: PathReading, enabled: Boolean, check: () -> Unit) {
    val caption = when (path) {
        PathReading.Ready -> "Проверить связь"
        PathReading.Checking -> "Проверяем путь…"
        is PathReading.Waiting -> "Проверим через ${path.seconds} с"
        is PathReading.Result -> "Проверить ещё раз"
    }
    InstrumentAuxKey(
        check,
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_check")
            .semantics { liveRegion = LiveRegionMode.Polite },
        enabled = enabled && !path.busy
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyIcon(KeyGlyph.Pulse, tint = LightGuide.accent)
            Column(Modifier.weight(1f)) {
                Text(caption)
                if (path is PathReading.Result) QuickPathResult(path)
            }
        }
    }
}

@Composable
private fun QuickPathResult(path: PathReading.Result) {
    val time = remember(path.atMs) {
        Instant.ofEpochMilli(path.atMs).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm:ss"))
    }
    val text = when {
        path.routeConflict -> "Конфликт маршрутов"
        path.latencyMs == null -> "Без ответа"
        path.httpStatus != null && path.httpStatus !in 200..299 ->
            "Путь работает · ${path.latencyMs} мс · сайт вернул HTTP ${path.httpStatus}"
        else -> "Через выход · ${path.latencyMs} мс"
    }
    Text(
        "$text · $time",
        color = when {
            path.latencyMs == null -> LightGuide.warning
            (path.httpStatus ?: 0) >= 400 -> MaterialTheme.colorScheme.onSurface
            else -> LightGuide.phosphor
        },
        style = MaterialTheme.typography.bodySmall
    )
}
