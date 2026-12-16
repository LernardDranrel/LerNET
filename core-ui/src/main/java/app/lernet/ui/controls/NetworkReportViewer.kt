package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationGuide
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ReportFileReader
import app.lernet.engine.net.observation.ReportFileState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ReportFileWindow(reader: ReportFileReader, live: NetworkSnapshot?) {
    when (val state = reader.state.collectAsState().value) {
        ReportFileState.Closed -> Unit
        ReportFileState.Reading -> InstrumentDialog(
            reader::close, title = { Text("Читаем отчёт") },
            scroll = rememberScrollState(),
            text = {
                Text("Настройки устройства и текущий снимок остаются без изменений.")
            }, confirmButton = { InstrumentKey(reader::close) { Text("Отмена") } }
        )
        is ReportFileState.Failed -> InstrumentDialog(
            reader::close, title = { Text("Отчёт не открыт") },
            scroll = rememberScrollState(),
            text = { Text(state.problem.hint) }, confirmButton = { InstrumentKey(reader::close) { Text("К снимку") } }
        )
        is ReportFileState.Open -> NetworkReportViewer(state.file, live, reader::close)
    }
}

private enum class ReportView(val title: String) {
    SNAPSHOT("Снимок"),
    BASELINE("Ранее"),
    CHANGES("Разница"),
    NOW("Сравнить с текущим"),
    LOG("Журнал"),
}

/** A file does not replace the live observation, acquire a permission, or offer any network action. */
@Composable
fun NetworkReportViewer(file: NetworkSnapshot, live: NetworkSnapshot?, close: () -> Unit) {
    var page by rememberSaveable(file.id) { mutableStateOf(ReportView.SNAPSHOT) }
    var selected by rememberSaveable(file.id, page) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(file.id, page) { mutableStateOf("") }
    var sourceQuery by rememberSaveable(file.id, page, selected) { mutableStateOf("") }
    val snapshot = page.snapshot(file)
    var findingFilter by rememberSaveable(file.id, page) { mutableStateOf<FindingKind?>(null) }
    val entries = rememberReportMatches(snapshot, page.searchText(query))
    val frames = rememberReportFrames(file, live, page) { page = ReportView.SNAPSHOT }
    val source = snapshot.sources.firstOrNull { it.id == selected }
    val list = key(page) { rememberLazyListState() }
    val detail = key(page, selected) { rememberLazyListState() }
    fun back() {
        if (source != null) selected = null else close()
    }
    InstrumentDialog(::back, layout = DialogLayout(modifier = Modifier.testTag("report-file")), title = {
        Text(source?.title ?: "Отчёт из файла", maxLines = 2, overflow = TextOverflow.Ellipsis)
    }, text = {
        DialogList(
            Modifier.fillMaxWidth().testTag("report-file-list"), state = if (source != null) detail else list,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (source != null) {
                sourceContents(snapshot, source, sourceQuery) { sourceQuery = it }
            } else {
                reportHeader(snapshot, frames.choices, page) { view ->
                    frames.pin(frames.latest.takeIf { view == ReportView.NOW })
                    page = view
                    query = ""
                }
                when (page) {
                    ReportView.CHANGES, ReportView.NOW -> {
                        if (page == ReportView.NOW) {
                            comparisonNote(frames.latest, frames.shown) {
                                frames.pin(it)
                                query = ""
                            }
                        }
                        reportChanges(frames.comparison, false, false, null, null, query) { query = it }
                    }
                    ReportView.LOG -> {
                        fileLog(file, query) { query = it }
                    }
                    else -> {
                        reportSearch(snapshot, query, entries, { selected = it }) { query = it }
                        if (query.isBlank()) {
                            fileContents(snapshot, findingFilter, { findingFilter = it }) { selected = it }
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        InstrumentKey(::back, Modifier.testTag("report-file-close")) {
            Text(if (source != null) "К отчёту" else "Закрыть файл")
        }
    })
}

private class ReportFrames(
    val choices: List<ReportView>,
    val latest: NetworkSnapshot?,
    val shown: NetworkSnapshot?,
    val comparison: ReportComparison?,
    val pin: (NetworkSnapshot?) -> Unit,
)

@Composable
private fun rememberReportFrames(
    file: NetworkSnapshot,
    live: NetworkSnapshot?,
    page: ReportView,
    unavailable: () -> Unit,
): ReportFrames {
    val captured = remember(file) { NetworkReportFile.forComparison(file) }
    val baseline = remember(file) { file.baseline?.let(NetworkReportFile::forComparison) }
    val latest = remember(file, live) {
        live?.takeIf { NetworkReportFile.family(it) == NetworkReportFile.family(file) }
            ?.let(NetworkReportFile::forComparison)
    }
    // A file can be opened while the local snapshot is still being collected. Once a pair
    // is on screen, keep it stable until the reader explicitly asks for a newer comparison.
    var pinned by remember(file) { mutableStateOf<NetworkSnapshot?>(null) }
    val liveFrame = pinned ?: latest
    LaunchedEffect(page, latest) {
        if (page == ReportView.NOW && pinned == null) {
            if (latest != null) pinned = latest else unavailable()
        }
    }
    val compare = page == ReportView.NOW || page == ReportView.CHANGES
    val comparison = rememberReportComparison(
        compare, if (page == ReportView.NOW) liveFrame else captured,
        if (page == ReportView.NOW) captured else baseline
    )
    val choices = reportViews(baseline, liveFrame, file)
    return ReportFrames(choices, latest, liveFrame, comparison) { pinned = it }
}

private fun stamp(epoch: Long) = SimpleDateFormat("dd.MM.yyyy · HH:mm:ss", Locale.ROOT).format(Date(epoch))

private fun reportViews(baseline: NetworkSnapshot?, liveFrame: NetworkSnapshot?, file: NetworkSnapshot): List<ReportView> = buildList {
    add(ReportView.SNAPSHOT)
    if (baseline != null) {
        add(ReportView.BASELINE)
        add(ReportView.CHANGES)
    }
    if (liveFrame != null) add(ReportView.NOW)
    if (file.diagnosticLog.isNotEmpty()) add(ReportView.LOG)
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.reportHeader(
    snapshot: NetworkSnapshot,
    choices: List<ReportView>,
    page: ReportView,
    select: (ReportView) -> Unit,
) {
    item("origin") {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                "${snapshot.platform} · ${stamp(snapshot.finishedAt)}", style = MaterialTheme.typography.titleSmall,
                color = LightGuide.accent
            )
            Text(
                "Только чтение. В файле могут быть сохранены не все источники.", color = LightGuide.muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    if (choices.size > 1) {
        item("views") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                choices.forEach { view ->
                    InstrumentChoice(
                        view == page, {
                            if (view != page) {
                                select(view)
                            }
                        }, { Text(view.title) },
                        Modifier.testTag("report-file-${view.name}")
                    )
                }
            }
        }
    }
}

private fun LazyListScope.comparisonNote(latest: NetworkSnapshot?, liveFrame: NetworkSnapshot?, update: (NetworkSnapshot) -> Unit) {
    item {
        Text(
            "Первый снимок из файла, второй из приложения. Убедитесь, что оба сняты на одном устройстве.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
        )
        if (latest != null && latest != liveFrame) {
            InstrumentAuxKey(
                {
                    update(latest)
                },
                Modifier.fillMaxWidth().padding(top = 8.dp).testTag("report-compare-latest")
            ) {
                Text("Обновить сравнение · " + stamp(latest.finishedAt))
            }
        }
    }
}

private fun LazyListScope.fileLog(file: NetworkSnapshot, query: String, edit: (String) -> Unit) {
    item {
        file.diagnosticLogCapturedAt?.let {
            Text("Журнал · ${stamp(it)}", style = MaterialTheme.typography.labelMedium)
        }
        InstrumentSearch(query, { edit(it.take(256)) }, "Найти в журнале", Modifier.fillMaxWidth())
    }
    val matches = file.diagnosticLog.filter { it.contains(query.trim(), true) }
    if (matches.isEmpty()) item { Text("В журнале совпадений нет") }
    items(matches) {
        SelectionContainer { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun LazyListScope.fileContents(
    snapshot: NetworkSnapshot,
    findingFilter: FindingKind?,
    filter: (FindingKind?) -> Unit,
    select: (String) -> Unit,
) {
    if (snapshot.findings.isNotEmpty()) item { Text("Наблюдения из файла · ${snapshot.findings.size}") }
    findingDossier(snapshot, findingFilter, filter, select)
    item { Text("Источники · ${snapshot.sources.size}", style = MaterialTheme.typography.labelLarge) }
    items(snapshot.sources, key = { "file-source-" + it.id }) { row ->
        InstrumentJackRow(
            row.title, ObservationGuide.availability(row), row.rows.size.toString(),
            { select(row.id) }, Modifier.testTag("file-source-" + row.id)
        )
    }
}

private fun LazyListScope.sourceContents(
    snapshot: NetworkSnapshot,
    source: ObservationSource,
    sourceQuery: String,
    edit: (String) -> Unit,
) {
    item {
        Text(
            "Из файла · ${stamp(snapshot.finishedAt)}", style = MaterialTheme.typography.labelMedium,
            color = LightGuide.accent
        )
        InstrumentSearch(sourceQuery, { edit(it.take(256)) }, "Найти в источнике", Modifier.fillMaxWidth())
    }
    if (source.id == "routes" && sourceQuery.isBlank()) item { SnapshotRoutePanel(snapshot) }
    reportSource(source, snapshot, sourceQuery, NetworkReportFile.family(snapshot))
}

private fun ReportView.snapshot(file: NetworkSnapshot): NetworkSnapshot =
    if (this == ReportView.BASELINE) file.baseline ?: file else file

private fun ReportView.searchText(query: String) = if (this == ReportView.SNAPSHOT || this == ReportView.BASELINE) query else ""
