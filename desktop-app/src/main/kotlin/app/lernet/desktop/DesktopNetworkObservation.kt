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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkParamSection
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.NetworkTable
import app.lernet.engine.net.observation.ReportContents
import app.lernet.engine.net.observation.SourceState
import app.lernet.engine.net.observation.hasReadableContents
import app.lernet.engine.text.NetworkWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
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
import app.lernet.ui.controls.ObservationIpConsent
import app.lernet.ui.controls.ReportContentsDialog
import app.lernet.ui.controls.ReportPage
import app.lernet.ui.controls.ReportPageIndex
import app.lernet.ui.controls.SnapshotRoutePanel
import app.lernet.ui.controls.findingDossier
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.controls.rememberReportComparison
import app.lernet.ui.controls.rememberReportMatches
import app.lernet.ui.controls.reportChanges
import app.lernet.ui.controls.reportSearch
import app.lernet.ui.controls.reportSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val observationMint = Color(0xFF80DEBE)
private val observationAmber = Color(0xFFF1CC80)
private val observationInk = Color(0xFF101824)

private enum class ObservationPage(val title: String, val mark: String, val help: String) {
    OVERVIEW(NetworkWords.OVERVIEW, "◎", NetworkWords.OVERVIEW_HELP),
    ADAPTERS(NetworkWords.ADAPTERS, "▤", NetworkWords.ADAPTERS_HELP),
    APPS(NetworkWords.APPS, "◈", NetworkWords.APPS_HELP),
    ROUTES(NetworkWords.ROUTES, "⑂", NetworkWords.ROUTES_HELP),
    DNS(NetworkWords.DNS, "◇", NetworkWords.DNS_HELP),
    FILTERS(NetworkWords.FILTERS, "▧", NetworkWords.FILTERS_HELP),
    SYSTEM(NetworkWords.SYSTEM, "⌘", NetworkWords.SYSTEM_HELP),
    EVENTS(NetworkWords.EVENTS, "≋", NetworkWords.EVENTS_HELP),
    CHANGES(NetworkWords.CHANGES, "⇄", NetworkWords.CHANGES_HELP),
    ALL(NetworkWords.ALL, "⋮", NetworkWords.ALL_HELP),
}

private val reportPages = mapOf(
    "Выводы" to listOf(ObservationPage.OVERVIEW),
    "Путь" to listOf(ObservationPage.ADAPTERS, ObservationPage.ROUTES, ObservationPage.DNS, ObservationPage.FILTERS),
    "Устройство" to listOf(ObservationPage.APPS, ObservationPage.SYSTEM, ObservationPage.EVENTS),
    "История" to listOf(ObservationPage.CHANGES, ObservationPage.ALL),
).flatMap { (section, pages) -> pages.map { ReportPage(it.name, it.title, section) } }

/** A read-only view: all operating-system work belongs to the caller. */
@Composable
internal fun DesktopNetworkObservation(
    snapshot: NetworkSnapshot?,
    previous: NetworkSnapshot?,
    busy: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onExport: (ReportContents) -> Unit,
    onProbe: (AppTraffic.Binding) -> Unit,
    probeResult: String?,
    onStartTrace: () -> Unit,
    onStopTrace: () -> Unit,
    traceRunning: Boolean,
    traceStatus: String,
    onCancel: (() -> Unit)? = null,
    onPinBaseline: (() -> Unit)? = null,
    baselinePinned: Boolean = false,
    comparisonSnapshot: NetworkSnapshot? = snapshot,
    probing: Boolean = false,
    exportNotice: String? = null,
    onOpenReport: (() -> Unit)? = null,
    traceSummary: String = "Запись событий TCP/IP",
    stoppingTrace: Boolean = false,
    exporting: Boolean = false,
) {
    var page by remember { mutableStateOf(ObservationPage.OVERVIEW) }
    val overview = remember(snapshot?.id) { LazyListState() }
    val indexListState = if (page == ObservationPage.OVERVIEW) overview else remember(page) { LazyListState() }
    var query by remember { mutableStateOf("") }
    val snapshotId = snapshot?.id
    var adapterId by remember(snapshotId) { mutableStateOf<String?>(null) }
    var copyError by remember(snapshotId) { mutableStateOf(false) }
    var linkedSource by remember(snapshotId) { mutableStateOf<String?>(null) }
    var fromOverview by remember(snapshotId) { mutableStateOf<String?>(null) }
    fun openSource(id: String) {
        fromOverview = query
        page = ObservationPage.entries.firstOrNull {
            it != ObservationPage.OVERVIEW && it != ObservationPage.ALL && sourceMatches(it, id)
        } ?: ObservationPage.ALL
        linkedSource = id
        query = ""
    }
    val sourceListState = remember(page, linkedSource) { LazyListState() }
    val sectionListState = if (linkedSource == null) indexListState else sourceListState
    fun selectPage(next: ObservationPage) {
        fromOverview = null
        linkedSource = null
        query = ""
        page = next
    }
    val reducedMotion = LocalInstrumentMotionReduced.current
    var chooseExport by remember(snapshot, previous) { mutableStateOf(false) }
    var confirmProbe by remember { mutableStateOf<AppTraffic.Binding?>(null) }
    var findingFilter by remember { mutableStateOf<FindingKind?>(null) }
    var confirmTrace by remember(traceRunning) { mutableStateOf(false) }
    val searchWholeReport = page == ObservationPage.OVERVIEW
    val matches = rememberReportMatches(snapshot, if (searchWholeReport) query else "")
    val sources = snapshot?.sources.orEmpty()
    val comparison = rememberReportComparison(page == ObservationPage.CHANGES, comparisonSnapshot, previous)
    if (chooseExport && !busy && !exporting) {
        ReportContentsDialog(
            { chooseExport = false },
            previous != null && previous !== comparisonSnapshot,
            hasRecording = sources.any { it.id == "trace-events" },
            offerLog = true,
        ) {
            chooseExport = false
            onExport(it)
        }
    }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().instrumentDesk()) {
            if (traceRunning) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        traceSummary, Modifier.weight(1f).testTag("network-trace-active"),
                        color = observationMint, style = MaterialTheme.typography.labelLarge, maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    InstrumentKey(onStopTrace, Modifier.testTag("network-trace-stop"), enabled = !stoppingTrace) {
                        Text(if (stoppingTrace) "Останавливаем…" else "Остановить")
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val compact = maxWidth < 850.dp
                LazyColumn(
                    Modifier.fillMaxSize().testTag("report_pages"), state = sectionListState,
                    contentPadding = PaddingValues(horizontal = if (compact) 16.dp else 28.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item("report-title") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Анализ сети", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                ReportActionsMenu(
                                    snapshot, adapterId, busy, onRefresh, onCancel, onOpenReport, exporting,
                                    onChooseContents = { chooseExport = true }, onCopied = { copyError = !it }
                                )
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
                            if (copyError) {
                                Text(
                                    "Буфер обмена недоступен. Повторите копирование или сохраните отчёт.",
                                    color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("network_copy_error")
                                )
                            }
                        }
                    }
                    item("report-navigation") {
                        ReportPageIndex(reportPages, page.name, { selectPage(ObservationPage.valueOf(it)) })
                    }
                    if (searchWholeReport) {
                        snapshot?.let { reportSearch(it, query, matches, ::openSource) { value -> query = value } }
                    }
                    if (fromOverview != null) {
                        item("report-return") {
                            InstrumentAuxKey({
                                val original = fromOverview.orEmpty()
                                selectPage(ObservationPage.OVERVIEW)
                                query = original
                            }, Modifier.testTag("report-return")) {
                                Text(if (fromOverview.isNullOrBlank()) "К выводам" else "К результатам поиска")
                            }
                        }
                    }
                    item("report-heading") {
                        Column {
                            if (busy) {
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
                            if (exporting) Text("Записываем проверенный отчёт…", fontSize = 13.sp)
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
                    if (page == ObservationPage.EVENTS) {
                        item("trace-controls") {
                            TraceControls(traceRunning, traceStatus) { confirmTrace = true }
                        }
                    }
                    if (snapshot == null) {
                        item { EmptyObservation(busy) }
                    } else {
                        when (page) {
                            ObservationPage.OVERVIEW -> {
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
                                findingDossier(snapshot, findingFilter, { findingFilter = it }, ::openSource)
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
                                item {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Внешний адрес", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                        InstrumentKey(
                                            { confirmProbe = AppTraffic.bind() },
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
                                item { DesktopNetworkTable(snapshot, compact, adapterId) { adapterId = it } }
                            }
                            ObservationPage.CHANGES -> reportChanges(comparison, baselinePinned, busy, onRefresh, onPinBaseline, query) {
                                query = it
                            }
                            else -> {
                                item {
                                    InstrumentSearch(
                                        query,
                                        { query = it.take(256) },
                                        "Найти в этом разделе",
                                        Modifier.fillMaxWidth(),
                                        inputModifier = Modifier.testTag("network-source-query")
                                    )
                                }
                                val selected = sources.filter { sourceMatches(page, it.id) }.filter { source ->
                                    query.isBlank() ||
                                        source.id.contains(query, true) ||
                                        source.title.contains(query, true) ||
                                        source.rows.any {
                                            it.title.contains(query, true) ||
                                                it.fields.any { (k, v) -> k.contains(query, true) || v.contains(query, true) }
                                        }
                                }
                                if (selected.isEmpty()) {
                                    item {
                                        Notice(
                                            if (query
                                                    .isBlank()
                                            ) {
                                                "Нет источников в этом разделе"
                                            } else {
                                                "Совпадений не найдено"
                                            },
                                            if (query.isBlank()) {
                                                "Посмотрите «Все источники»: доступность зависит от " +
                                                    "версии Windows и прав."
                                            } else {
                                                "Попробуйте имя адаптера, адрес, процесс или название правила."
                                            }
                                        )
                                    }
                                } else {
                                    if (page == ObservationPage.ROUTES) item { RoutePlayground(snapshot) }
                                    val current = selected.firstOrNull { it.id == linkedSource } ?: selected.singleOrNull()
                                    if (current != null) {
                                        if (selected.size > 1) {
                                            item {
                                                InstrumentAuxKey({
                                                    linkedSource = null
                                                    fromOverview = null
                                                }) { Text("К источникам раздела") }
                                            }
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
                                                { linkedSource = source.id }, Modifier.testTag("network-source-${source.id}")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                VerticalScrollbar(
                    rememberScrollbarAdapter(sectionListState),
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 5.dp)
                )
            }
        }
    }
    confirmProbe?.let { ObservationIpConsent(it, { confirmProbe = null }, onProbe) }
    if (confirmTrace) {
        val decision = rememberDialogDecision(traceRunning)
        val cancel = decision.once { confirmTrace = false }
        InstrumentDialog(
            onDismissRequest = cancel, title = { Text("Разобрать сбой") },
            scroll = rememberScrollState(), text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("45 секунд · до 32 МБ", style = MaterialTheme.typography.titleMedium, color = observationMint)
                    Text("После старта повторите действие, которое дало сбой. Остановить запись можно в любом разделе анализа сети.")
                    Text("В файл на компьютере попадут системные события TCP/IP и адреса соединений всех программ.")
                    Text(
                        "VPN останется в текущем состоянии. Содержимое пакетов и расшифровка HTTPS для этой записи не запрашиваются.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                InstrumentCommand(
                    decision.once {
                        confirmTrace = false
                        onStartTrace()
                    }
                ) { Text("Начать запись") }
            },
            dismissButton = { InstrumentAuxKey(cancel) { Text("Отмена") } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReportActionsMenu(
    snapshot: NetworkSnapshot?,
    adapterId: String?,
    busy: Boolean,
    onRefresh: () -> Unit,
    onCancel: (() -> Unit)?,
    onOpenReport: (() -> Unit)?,
    exporting: Boolean,
    onChooseContents: () -> Unit,
    onCopied: (Boolean) -> Unit
) {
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
                    onCopied(copy(NetworkTable.copyText(it, NetworkTable.build(it, adapterId), title)))
                }
            }, enabled = snapshot != null, modifier = Modifier.testTag("network-copy-all"))
            InstrumentMenuItem(text = { Text("Состав отчёта") }, onClick = {
                expanded = false
                onChooseContents()
            }, enabled = snapshot != null && !busy && !exporting, modifier = Modifier.testTag("network-export"))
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
                    onRefresh()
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

private fun sourceMatches(page: ObservationPage, id: String): Boolean {
    val key = id.lowercase(Locale.ROOT)
    return when (page) {
        ObservationPage.OVERVIEW, ObservationPage.ALL -> true
        ObservationPage.ADAPTERS -> key in setOf("adapters", "addresses", "interfaces", "network-profiles")
        ObservationPage.APPS -> key.contains("process") ||
            key.contains("apps") ||
            key.contains("vpn") ||
            key.contains("listener") ||
            key.contains("connection") ||
            key.contains("service") ||
            key in setOf("udp-endpoints", "lernet-context")
        ObservationPage.ROUTES -> key.contains("route")
        ObservationPage.DNS -> key.contains("dns") || key.contains("proxy") || key.contains("hosts") || key.contains("nrpt")
        ObservationPage.FILTERS -> key.contains("firewall") || key.contains("wfp") || key.contains("filter")
        ObservationPage.SYSTEM -> key in setOf(
            "bindings", "drivers", "adapter-properties", "adapter-counters", "neighbors", "compartments", "ipsec",
            "nat", "nat-mappings", "hyperv-switch", "winsock", "wlan"
        ) ||
            key.contains("system")
        ObservationPage.EVENTS -> key.contains("event") || key.contains("trace")
        ObservationPage.CHANGES -> false
    }
}

private fun pageReadingPlan(page: ObservationPage): List<String> = when (page) {
    ObservationPage.ADAPTERS -> listOf(
        "Найдите Wi-Fi, кабель или туннель, который должен обслуживать ваш запрос.",
        "Сопоставьте состояние и адреса с маршрутом нужного ресурса.",
        "Виртуальный интерфейс и WAN Miniport сами по себе не означают подключённый VPN."
    )
    ObservationPage.APPS -> listOf(
        "Начните с нужной программы и её пути EXE.",
        "Сопоставьте PID с родителем, службой, портами и соединениями.",
        "Установленный профиль, запущенная служба и работающий туннель — разные факты."
    )
    ObservationPage.ROUTES -> listOf(
        "Введите IP проблемного ресурса в расчёт пути.",
        "Посмотрите найденный адаптер, префикс и следующий узел; служебные маршруты смотрите отдельно от интернет-пути.",
        "Расчёт по таблице не подтверждает ответ сервера и не учитывает собственный прокси приложения."
    )
    ObservationPage.DNS -> listOf(
        "Если имя не открывается, проверьте DNS используемого интерфейса.",
        "Если приложения ведут себя по-разному, сравните пользовательский прокси, WinHTTP и окружение.",
        "Локальный прокси должен иметь работающий порт; внутреннему DNS нужен доступный путь."
    )
    ObservationPage.FILTERS -> listOf(
        "Начните с категории сети и действия брандмауэра по умолчанию.",
        "Для правила сопоставьте программу, направление, адреса, порты и протокол одновременно.",
        "Подтверждение блокировки ищите в событии нужного процесса в момент сбоя; отсутствие в выборке не означает отсутствие фильтра."
    )
    ObservationPage.SYSTEM -> listOf(
        "Исследуйте компоненты, связанные с используемым адаптером.",
        "Сравните драйверы, привязки и счётчики до и после сбоя.",
        "Отсутствие необязательного Hyper-V/NAT и наличие штатных компонентов — не повод менять настройки."
    )
    ObservationPage.EVENTS -> listOf(
        "Сопоставьте время события со временем проблемы.",
        "Ищите нужную программу и адрес, затем сопоставьте номер фильтра с WFP.",
        "Если журнал не прочитан или отключён, отсутствие событий не доказывает исправность соединения."
    )
    else -> listOf(
        "Начните с наблюдения, относящегося к вашему сбою.",
        "Раскройте источник: рядом с каждой записью есть объяснение, поля и их смысл.",
        "Сравнивайте два снимка. Факт изменения не устанавливает виновника и не подтверждает работу сети."
    )
}

private fun sourceStateLabel(state: SourceState): String = when (state) {
    SourceState.AVAILABLE -> "Прочитан"
    SourceState.EMPTY -> "Прочитан, пусто"
    SourceState.ACCESS_DENIED -> "Не хватает прав"
    SourceState.UNSUPPORTED -> "Недоступен на устройстве"
    SourceState.ERROR -> "Ошибка чтения"
    SourceState.TIMEOUT -> "Не ответил вовремя"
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
