package app.lernet.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.observation.NetworkParamSection
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.NetworkTable
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ReportEntry
import app.lernet.engine.net.observation.hasReadableContents
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.NetworkInterfaceSelector
import app.lernet.ui.controls.NetworkReadings
import app.lernet.ui.controls.ReportPageIndex
import app.lernet.ui.controls.SnapshotRoutePanel
import app.lernet.ui.controls.findingDossier
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.rememberReportComparison
import app.lernet.ui.controls.rememberReportMatches
import app.lernet.ui.controls.reportChanges
import app.lernet.ui.controls.reportSearch
import app.lernet.ui.controls.reportSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val observationMint = Color(0xFF80DEBE)
private val observationAmber = Color(0xFFF1CC80)
private val observationInk = Color(0xFF101824)

/** Keep the query and page across refreshes. Each new snapshot owns a fresh source selection. */
@Composable
internal fun DesktopNetworkObservation(
    report: DesktopReport,
    actions: DesktopReportActions,
    address: DesktopAddressReading,
    trace: DesktopTraceReading,
) {
    val snapshot = report.snapshot
    val navigation = remember { ReportNavigation() }
    val focus = remember(snapshot?.id) { ReportFocus(navigation) }
    val dialogs = remember(snapshot, report.previous, trace.traceRunning) { ReportDialogs() }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().instrumentDesk()) {
            if (trace.traceRunning) TraceProgress(trace)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                ReportBody(report, actions, address, trace, focus, dialogs, maxWidth < 850.dp)
            }
        }
    }
    ReportDecisions(report, actions, address, trace, dialogs)
}

@Composable
private fun ReportBody(
    report: DesktopReport,
    actions: DesktopReportActions,
    address: DesktopAddressReading,
    trace: DesktopTraceReading,
    focus: ReportFocus,
    dialogs: ReportDialogs,
    compact: Boolean,
) {
    val snapshot = report.snapshot
    val navigation = focus.navigation
    val page = navigation.page
    val overview = remember(snapshot?.id) { LazyListState() }
    val index = if (page == ObservationPage.OVERVIEW) overview else remember(page) { LazyListState() }
    val source = remember(page, focus.linkedSource) { LazyListState() }
    val scroll = if (focus.linkedSource == null) index else source
    val matches = rememberReportMatches(snapshot, if (page == ObservationPage.OVERVIEW) navigation.query else "")
    val comparison = rememberReportComparison(page == ObservationPage.CHANGES, report.comparisonSnapshot, report.previous)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("report_pages"), state = scroll,
            contentPadding = PaddingValues(horizontal = if (compact) 16.dp else 28.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item("report-title") { ReportTitle(report, actions, focus, dialogs) }
            reportNavigation(snapshot, focus, matches)
            item("report-heading") { ReportHeading(report, page) }
            if (page == ObservationPage.EVENTS) {
                item("trace-controls") {
                    TraceControls(trace.traceRunning, trace.traceStatus) { dialogs.trace = true }
                }
            }
            when {
                snapshot == null -> item { EmptyObservation(report.busy) }
                page == ObservationPage.OVERVIEW -> reportOverview(snapshot, focus, compact, address, dialogs, report.busy)
                page == ObservationPage.CHANGES -> reportChanges(
                    comparison, report.baselinePinned, report.busy, actions.onRefresh, actions.onPinBaseline, navigation.query
                ) { navigation.query = it }
                else -> reportSources(snapshot, focus)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 5.dp))
    }
}

private fun LazyListScope.reportNavigation(snapshot: NetworkSnapshot?, focus: ReportFocus, matches: List<ReportEntry>?) {
    val navigation = focus.navigation
    item("report-navigation") {
        ReportPageIndex(reportPages, navigation.page.name, { focus.selectPage(ObservationPage.valueOf(it)) })
    }
    if (navigation.page == ObservationPage.OVERVIEW && snapshot != null) {
        reportSearch(snapshot, navigation.query, matches, focus::openSource) { navigation.query = it }
    }
    val original = focus.fromOverview ?: return
    item("report-return") {
        InstrumentAuxKey({
            focus.selectPage(ObservationPage.OVERVIEW)
            navigation.query = original
        }, Modifier.testTag("report-return")) {
            Text(if (original.isBlank()) "К выводам" else "К результатам поиска")
        }
    }
}

@Composable
private fun ReportTitle(report: DesktopReport, actions: DesktopReportActions, focus: ReportFocus, dialogs: ReportDialogs) {
    val snapshot = report.snapshot
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Анализ сети", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold
            )
            ReportActionsMenu(report, actions, focus, dialogs)
        }
        Text(
            if (snapshot == null) {
                "Посмотрим, как устроено подключение"
            } else {
                "${snapshot.platform} · снимок ${observationTime(snapshot.finishedAt)} · " +
                    "${if (snapshot.elevated) "права администратора" else "обычные права"}"
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
        )
        if (focus.copyError) {
            Text(
                "Буфер обмена недоступен. Повторите копирование или сохраните отчёт.",
                color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("network_copy_error")
            )
        }
    }
}

@Composable
private fun ReportHeading(report: DesktopReport, page: ObservationPage) {
    val reducedMotion = LocalInstrumentMotionReduced.current
    val exportNotice = report.exportNotice
    val error = report.error
    Column {
        if (report.busy) {
            if (reducedMotion) {
                LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Читаем доступные источники Windows. Предыдущий снимок остаётся видимым.", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (report.exporting) Text("Записываем проверенный отчёт…", fontSize = 13.sp)
        if (!exportNotice.isNullOrBlank()) {
            SelectionContainer {
                Text(exportNotice, color = observationMint, fontSize = 13.sp)
            }
        }
        if (!error.isNullOrBlank()) Notice("Действие не завершилось", error, MaterialTheme.colorScheme.error)
        if (page != ObservationPage.CHANGES) {
            Text(
                page.help,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun LazyListScope.reportOverview(
    snapshot: NetworkSnapshot,
    focus: ReportFocus,
    compact: Boolean,
    address: DesktopAddressReading,
    dialogs: ReportDialogs,
    busy: Boolean,
) {
    val sources = snapshot.sources
    val navigation = focus.navigation
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Что стоит заметить",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            Text(
                "Наблюдения · ${snapshot.findings.size}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (snapshot.findings.isEmpty()) {
        item {
            Notice(
                "Из доступных данных конфликт не найден",
                "Это не проверка работоспособности VPN. Маршрут и ответ сервера проверяются отдельно.",
                observationMint
            )
        }
    }
    findingDossier(snapshot, navigation.findingFilter, { navigation.findingFilter = it }, focus::openSource)
    item {
        val missing = sources.count { !it.hasReadableContents() }
        Text(
            "Полностью прочитано ${sources.size - missing} из ${sources.size} источников · " +
                "сбор ${((snapshot.finishedAt - snapshot.startedAt).coerceAtLeast(0)) / 1000.0} с",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Снимок описывает настройки на момент чтения. Он не доказывает, что пакеты дошли до интернета.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
        )
    }
    item { AddressReading(address, dialogs, busy) }
    item { DesktopNetworkTable(snapshot, compact, focus.adapterId) { focus.adapterId = it } }
}

@Composable
private fun AddressReading(address: DesktopAddressReading, dialogs: ReportDialogs, busy: Boolean) {
    val probing = address.probing
    val probeResult = address.probeResult
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Внешний адрес", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        InstrumentKey(
            { dialogs.probe = AppTraffic.bind() },
            Modifier.testTag("network-check-ip"),
            enabled = !busy && !probing
        ) { Text(if (probing) "Запрос…" else "Узнать мой IP") }
    }
    Text(
        "Адрес снаружи виден только внешнему сервису. Проверка запускается отдельно от снимка.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
    )
    if (!probeResult.isNullOrBlank()) {
        SelectionContainer {
            Text(
                probeResult,
                modifier = Modifier.padding(top = 10.dp),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun LazyListScope.reportSources(snapshot: NetworkSnapshot, focus: ReportFocus) {
    val page = focus.navigation.page
    val query = focus.navigation.query
    item {
        InstrumentSearch(
            query,
            { focus.navigation.query = it.take(256) },
            "Найти в этом разделе",
            Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("network-source-query")
        )
    }
    val selected = snapshot.sources.filter { sourceMatches(page, it.id) && it.matches(query) }
    if (selected.isEmpty()) {
        item { SourcesUnavailable(query) }
        return
    }
    if (page == ObservationPage.ROUTES) item { RoutePlayground(snapshot) }
    val current = selected.firstOrNull { it.id == focus.linkedSource } ?: selected.singleOrNull()
    if (current != null) {
        if (selected.size > 1) {
            item { InstrumentAuxKey(focus::backToSection) { Text("К источникам раздела") } }
        }
        item { Text(current.title, style = MaterialTheme.typography.titleMedium) }
        reportSource(current, snapshot, query, "Windows", pageReadingPlan(page)) { row ->
            row.fields["ExecutablePath"]?.takeIf(String::isNotBlank)?.let { path ->
                ProcessMark(path, WindowsProcessIdentity.observationLabel(path))
            }
        }
    } else {
        items(selected, key = { "source:" + it.id }) { source ->
            InstrumentJackRow(
                source.title, sourceStateLabel(source.state), source.rows.size.toString(),
                { focus.linkedSource = source.id }, Modifier.testTag("network-source-${source.id}")
            )
        }
    }
}

private fun ObservationSource.matches(query: String): Boolean =
    query.isBlank() ||
        id.contains(query, true) ||
        title.contains(query, true) ||
        rows.any { row ->
            row.title.contains(query, true) || row.fields.any { (key, value) -> key.contains(query, true) || value.contains(query, true) }
        }

@Composable
private fun SourcesUnavailable(query: String) {
    Notice(
        if (query.isBlank()) "Нет источников в этом разделе" else "Совпадений не найдено",
        if (query.isBlank()) {
            "Посмотрите «Все источники»: доступность зависит от " +
                "версии Windows и прав."
        } else {
            "Попробуйте имя адаптера, адрес, процесс или название правила."
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReportActionsMenu(report: DesktopReport, actions: DesktopReportActions, focus: ReportFocus, dialogs: ReportDialogs) {
    val snapshot = report.snapshot
    val busy = report.busy
    val onOpenReport = actions.onOpenReport
    val onCancel = actions.onCancel
    var expanded by remember { mutableStateOf(false) }
    val copy = LocalUserCopy.current
    val label = "Меню отчёта"
    Box {
        TooltipArea(tooltip = { if (!expanded) HoverHint(label) }) {
            InstrumentIconKey({ expanded = true }, Modifier.size(40.dp).testTag("network-menu")) {
                KeyIcon(KeyGlyph.Menu, description = label)
            }
        }
        InstrumentMenu(expanded, { expanded = false }, Modifier.widthIn(min = 176.dp)) {
            InstrumentMenuItem(text = { Text("Скопировать таблицу") }, onClick = {
                expanded = false
                snapshot?.let {
                    val title = "Анализ сети · ${it.platform} · снимок ${observationTime(it.finishedAt)}"
                    focus.copyError = !copy(NetworkTable.copyText(it, NetworkTable.build(it, focus.adapterId), title))
                }
            }, enabled = snapshot != null, modifier = Modifier.testTag("network-copy-all"))
            InstrumentMenuItem(text = { Text("Состав отчёта") }, onClick = {
                expanded = false
                dialogs.export = true
            }, enabled = snapshot != null && !busy && !report.exporting, modifier = Modifier.testTag("network-export"))
            if (onOpenReport != null) {
                InstrumentMenuItem(text = { Text("Открыть отчёт из файла") }, onClick = {
                    expanded = false
                    onOpenReport()
                }, modifier = Modifier.testTag("network-file-open"))
            }
            if (busy && onCancel != null) {
                InstrumentMenuItem(text = { Text("Отменить сбор") }, onClick = {
                    expanded = false
                    onCancel()
                }, modifier = Modifier.testTag("network-cancel"))
            } else {
                val refreshLabel = when {
                    busy -> "Читаем…"
                    snapshot == null -> "Исследовать"
                    else -> "Обновить"
                }
                InstrumentMenuItem(text = { Text(refreshLabel) }, onClick = {
                    expanded = false
                    actions.onRefresh()
                }, enabled = !busy, modifier = Modifier.testTag("network-refresh"))
            }
        }
    }
}

@Composable
private fun EmptyObservation(busy: Boolean) {
    Column(Modifier.fillMaxWidth().padding(top = 35.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("◎", color = MaterialTheme.colorScheme.primary, fontSize = 54.sp)
        Text(if (busy) "Знакомимся с вашей сетью" else "У каждого подключения есть история", style = MaterialTheme.typography.titleLarge)
        Text(
            "Адаптеры, маршруты, DNS и правила Windows — в одном месте.\nДля начала сделайте снимок. Настройки сети останутся прежними.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp)
        )
    }
}

@Composable
private fun RoutePlayground(snapshot: NetworkSnapshot) = SnapshotRoutePanel(snapshot)

@Composable
private fun TraceControls(running: Boolean, status: String, onStart: () -> Unit) {
    Surface(
        color = observationInk,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (running) observationMint else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (running) "События TCP/IP" else "Разобрать конкретный сбой", fontWeight = FontWeight.SemiBold)
                    Text(
                        if (running) "Повторите действие, которое дало сбой." else "Короткая локальная запись. VPN включается отдельно.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (!running) InstrumentCommand(onStart, Modifier.testTag("network-trace-start")) { Text("Разобрать сбой") }
            }
            if (status.isNotBlank()) SelectionContainer { Text(status, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp)) }
        }
    }
}

@Composable
private fun Notice(title: String, text: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(title, color = tint, fontWeight = FontWeight.SemiBold)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

private fun observationTime(time: Long): String = SimpleDateFormat("HH:mm:ss · d MMM", Locale.forLanguageTag("ru")).format(Date(time))

/** v2 (mockup 09): «Параметр | Значение | Обычно» in two columns; unusual rows highlighted. */
@Composable
internal fun DesktopNetworkTable(snapshot: NetworkSnapshot, compact: Boolean, adapterId: String?, onSelect: (String?) -> Unit) {
    val sections = remember(snapshot, adapterId) { NetworkTable.build(snapshot, adapterId) }
    val unusual = NetworkTable.unusualCount(sections)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                1.dp,
                if (unusual > 0) observationAmber else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.fillMaxWidth().testTag("network-unusual-banner")
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    if (unusual > 0) "Значений вне обычного диапазона · $unusual" else "Параметры видимых сетей",
                    fontWeight = FontWeight.SemiBold,
                    color = if (unusual > 0) observationAmber else MaterialTheme.colorScheme.onSurface
                )
                NetworkInterfaceSelector(snapshot, adapterId, onSelect)
                Text(
                    "● получено · ◐ нет данных · ✕ скрыто. Имена, адреса и DNS приводятся для справки.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        val columns = if (compact) {
            listOf(sections)
        } else {
            listOf(
                sections.filterIndexed { i, _ -> i % 2 == 0 },
                sections.filterIndexed { i, _ -> i % 2 == 1 }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            columns.forEach { column ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    column.forEach { section -> DesktopNetworkSection(section) }
                }
            }
        }
    }
}

@Composable
private fun DesktopNetworkSection(section: NetworkParamSection) = NetworkReadings(section)
