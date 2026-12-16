package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkReportViewer(file: NetworkSnapshot, live: NetworkSnapshot?, close: () -> Unit) {
    var page by rememberSaveable(file.id) { mutableStateOf(ReportView.SNAPSHOT) }
    var selected by rememberSaveable(file.id, page) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(file.id, page) { mutableStateOf("") }
    var sourceQuery by rememberSaveable(file.id, page, selected) { mutableStateOf("") }
    val snapshot = if (page == ReportView.BASELINE) file.baseline ?: file else file
    var findingFilter by rememberSaveable(file.id, page) { mutableStateOf<FindingKind?>(null) }
    val entries = rememberReportMatches(snapshot, if (page == ReportView.SNAPSHOT || page == ReportView.BASELINE) query else "")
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
            if (latest != null) pinned = latest else page = ReportView.SNAPSHOT
        }
    }
    val compare = page == ReportView.NOW || page == ReportView.CHANGES
    val comparison = rememberReportComparison(
        compare, if (page == ReportView.NOW) liveFrame else captured,
        if (page == ReportView.NOW) captured else baseline
    )
    val choices = buildList {
        add(ReportView.SNAPSHOT)
        if (baseline != null) {
            add(ReportView.BASELINE)
            add(ReportView.CHANGES)
        }
        if (liveFrame != null) add(ReportView.NOW)
        if (file.diagnosticLog.isNotEmpty()) add(ReportView.LOG)
    }
    val source = snapshot.sources.firstOrNull { it.id == selected }
    val list = key(page) { rememberLazyListState() }
    val detail = key(page, selected) { rememberLazyListState() }
    fun back() {
        if (source != null) selected = null else close()
    }
    InstrumentDialog(::back, modifier = Modifier.testTag("report-file"), title = {
        Text(source?.title ?: "Отчёт из файла", maxLines = 2, overflow = TextOverflow.Ellipsis)
    }, text = {
        DialogList(
            Modifier.fillMaxWidth().testTag("report-file-list"), state = if (source != null) detail else list,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (source != null) {
                item {
                    Text(
                        "Из файла · ${stamp(snapshot.finishedAt)}", style = MaterialTheme.typography.labelMedium,
                        color = LightGuide.accent
                    )
                    InstrumentSearch(sourceQuery, { sourceQuery = it.take(256) }, "Найти в источнике", Modifier.fillMaxWidth())
                }
                if (source.id == "routes" && sourceQuery.isBlank()) item { SnapshotRoutePanel(snapshot) }
                reportSource(source, snapshot, sourceQuery, NetworkReportFile.family(snapshot))
            } else {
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
                                            pinned = latest.takeIf { view == ReportView.NOW }
                                            page = view
                                            query = ""
                                        }
                                    }, { Text(view.title) },
                                    Modifier.testTag("report-file-${view.name}")
                                )
                            }
                        }
                    }
                }
                when (page) {
                    ReportView.CHANGES, ReportView.NOW -> {
                        if (page == ReportView.NOW) {
                            item {
                                Text(
                                    "Первый снимок из файла, второй из приложения. Убедитесь, что оба сняты на одном устройстве.",
                                    style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
                                )
                                if (latest != null && latest != liveFrame) {
                                    InstrumentAuxKey(
                                        {
                                            pinned = latest
                                            query = ""
                                        },
                                        Modifier.fillMaxWidth().padding(top = 8.dp).testTag("report-compare-latest")
                                    ) {
                                        Text("Обновить сравнение · " + stamp(latest.finishedAt))
                                    }
                                }
                            }
                        }
                        reportChanges(comparison, false, false, null, null, query) { query = it }
                    }
                    ReportView.LOG -> {
                        item {
                            file.diagnosticLogCapturedAt?.let {
                                Text("Журнал · ${stamp(it)}", style = MaterialTheme.typography.labelMedium)
                            }
                            InstrumentSearch(query, { query = it.take(256) }, "Найти в журнале", Modifier.fillMaxWidth())
                        }
                        val matches = file.diagnosticLog.filter { it.contains(query.trim(), true) }
                        if (matches.isEmpty()) item { Text("В журнале совпадений нет") }
                        items(matches) {
                            SelectionContainer { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    else -> {
                        reportSearch(snapshot, query, entries, { selected = it }) { query = it }
                        if (query.isBlank()) {
                            if (snapshot.findings.isNotEmpty()) item { Text("Наблюдения из файла · ${snapshot.findings.size}") }
                            findingDossier(snapshot, findingFilter, { findingFilter = it }) { selected = it }
                            item { Text("Источники · ${snapshot.sources.size}", style = MaterialTheme.typography.labelLarge) }
                            items(snapshot.sources, key = { "file-source-" + it.id }) { row ->
                                InstrumentJackRow(
                                    row.title, ObservationGuide.availability(row), row.rows.size.toString(),
                                    { selected = row.id }, Modifier.testTag("file-source-" + row.id)
                                )
                            }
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

private fun stamp(epoch: Long) = SimpleDateFormat("dd.MM.yyyy · HH:mm:ss", Locale.ROOT).format(Date(epoch))
