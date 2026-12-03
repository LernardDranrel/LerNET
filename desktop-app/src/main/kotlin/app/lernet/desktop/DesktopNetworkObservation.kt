package app.lernet.desktop

import app.lernet.ui.controls.instrumentDesk

import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon

import app.lernet.ui.controls.ReportContentsDialog
import app.lernet.ui.controls.findingDossier
import app.lernet.ui.controls.rememberReportMatches
import app.lernet.ui.controls.reportSearch
import app.lernet.ui.controls.reportSource
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.ReportSections
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.ReportTabs
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSwitch

import app.lernet.engine.net.observation.NetworkTable
import app.lernet.engine.net.observation.NetworkParamSection
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.net.observation.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val observationMint = Color(0xFF80DEBE)
private val observationAmber = Color(0xFFF1CC80)
private val observationInk = Color(0xFF101824)

private enum class ObservationPage(val title: String, val mark: String, val help: String) {
    OVERVIEW(app.lernet.engine.text.NetworkWords.OVERVIEW, "◎", app.lernet.engine.text.NetworkWords.OVERVIEW_HELP),
    ADAPTERS(app.lernet.engine.text.NetworkWords.ADAPTERS, "▤", app.lernet.engine.text.NetworkWords.ADAPTERS_HELP),
    APPS(app.lernet.engine.text.NetworkWords.APPS, "◈", app.lernet.engine.text.NetworkWords.APPS_HELP),
    ROUTES(app.lernet.engine.text.NetworkWords.ROUTES, "⑂", app.lernet.engine.text.NetworkWords.ROUTES_HELP),
    DNS(app.lernet.engine.text.NetworkWords.DNS, "◇", app.lernet.engine.text.NetworkWords.DNS_HELP),
    FILTERS(app.lernet.engine.text.NetworkWords.FILTERS, "▧", app.lernet.engine.text.NetworkWords.FILTERS_HELP),
    SYSTEM(app.lernet.engine.text.NetworkWords.SYSTEM, "⌘", app.lernet.engine.text.NetworkWords.SYSTEM_HELP),
    EVENTS(app.lernet.engine.text.NetworkWords.EVENTS, "≋", app.lernet.engine.text.NetworkWords.EVENTS_HELP),
    CHANGES(app.lernet.engine.text.NetworkWords.CHANGES, "⇄", app.lernet.engine.text.NetworkWords.CHANGES_HELP),
    ALL(app.lernet.engine.text.NetworkWords.ALL, "⋮", app.lernet.engine.text.NetworkWords.ALL_HELP),
}

private val reportPages = mapOf(
    "Выводы" to listOf(ObservationPage.OVERVIEW),
    "Сетевой путь" to listOf(ObservationPage.ADAPTERS, ObservationPage.ROUTES, ObservationPage.DNS, ObservationPage.FILTERS),
    "Устройство" to listOf(ObservationPage.APPS, ObservationPage.SYSTEM, ObservationPage.EVENTS),
    "История" to listOf(ObservationPage.CHANGES, ObservationPage.ALL),
)

/** A read-only view: all operating-system work belongs to the caller. */
@Composable
internal fun DesktopNetworkObservation(
    snapshot: NetworkSnapshot?, previous: NetworkSnapshot?, busy: Boolean, error: String?,
    onRefresh: () -> Unit, onExport: (ReportContents) -> Unit, onProbe: () -> Unit, probeResult: String?,
    onStartTrace: () -> Unit, onStopTrace: () -> Unit, traceRunning: Boolean, traceStatus: String,
    onCancel: (() -> Unit)? = null,
    onPinBaseline: (() -> Unit)? = null,
    baselinePinned: Boolean = false,
    comparisonSnapshot: NetworkSnapshot? = snapshot,
) {
    var page by remember { mutableStateOf(ObservationPage.OVERVIEW) }
    val sectionListState = remember(page) { LazyListState() }
    var query by remember { mutableStateOf("") }
    val snapshotId = snapshot?.id
    var linkedSource by remember(snapshotId) { mutableStateOf<String?>(null) }
    fun selectPage(next: ObservationPage) {
        linkedSource = null
        query = ""
        page = next
    }
    val reducedMotion = app.lernet.ui.controls.LocalInstrumentMotionReduced.current
    var chooseExport by remember { mutableStateOf(false) }
    var confirmProbe by remember { mutableStateOf(false) }
    var findingFilter by remember { mutableStateOf<FindingKind?>(null) }
    var confirmTrace by remember { mutableStateOf(false) }
    val searchWholeReport = page == ObservationPage.OVERVIEW || page == ObservationPage.CHANGES
    val matches = rememberReportMatches(snapshot, if (searchWholeReport) query else "")
    val sources = snapshot?.sources.orEmpty()
    val changes = remember(previous, comparisonSnapshot) {
        if (previous != null && comparisonSnapshot != null) NetworkObservationAnalysis.compare(previous, comparisonSnapshot) else emptyList()
    }
    if (chooseExport) ReportContentsDialog({ chooseExport = false }) {
        chooseExport = false
        onExport(it)
    }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        BoxWithConstraints(Modifier.fillMaxSize().instrumentDesk()) {
            val compact = maxWidth < 850.dp
            LazyColumn(Modifier.fillMaxSize().testTag("report_pages"), state = sectionListState,
                contentPadding = PaddingValues(horizontal = if (compact) 16.dp else 28.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item("report-title") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Анализ сети", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.SemiBold)
                            ReportActionsMenu(snapshot, busy, onRefresh, onCancel, onChooseContents = { chooseExport = true })
                        }
                        Text(if (snapshot == null) "Посмотрим, как устроено подключение" else
                            "${snapshot.platform} · снимок ${observationTime(snapshot.finishedAt)} · ${if (snapshot.elevated) "права администратора" else "обычные права"}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
                item("report-navigation") { Column {
                    val chapter = reportPages.entries.first { page in it.value }
                    ReportTabs(reportPages.keys.toList(), chapter.key, { it }, { selectPage(reportPages.getValue(it).first()) })
                    if (chapter.value.size > 1) ReportSections(chapter.value, page, { it.title }, ::selectPage,
                        tag = { "network-nav-${it.name}" })
                } }
                if (searchWholeReport) {
                    snapshot?.let { reportSearch(it, query, matches) { value -> query = value } }
                }
                item("report-heading") { Column {
                    if (busy) {
                        if (reducedMotion) LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text("Читаем доступные источники Windows. Предыдущий снимок остаётся видимым.", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!error.isNullOrBlank()) Notice("Действие не завершилось", error, MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    Text(page.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(page.help, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp, bottom = 16.dp))
                } }
                if (snapshot == null) {
                    item { EmptyObservation(busy) }
                } else when (page) {
                    ObservationPage.OVERVIEW -> {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Что стоит заметить", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                Text("Наблюдения · ${snapshot.findings.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (snapshot.findings.isEmpty()) item { Notice("Из доступных данных конфликт не найден",
                            "Это не проверка работоспособности VPN. Маршрут и ответ сервера проверяются отдельно.", observationMint) }
                        item { FindingFilters(snapshot.findings, findingFilter) { findingFilter = it } }
                        val visible = snapshot.findings.filter { findingFilter == null || it.kind == findingFilter }
                        findingDossier(snapshot, visible) { sourceId ->
                            page = ObservationPage.entries.firstOrNull {
                                it != ObservationPage.OVERVIEW && it != ObservationPage.ALL && sourceMatches(it, sourceId)
                            } ?: ObservationPage.ALL
                            linkedSource = sourceId
                            query = ""
                        }
                        item {
                            val missing = sources.count { it.state !in setOf(SourceState.AVAILABLE, SourceState.EMPTY) }
                            Text("Доступно ${sources.size - missing} из ${sources.size} источников · сбор ${((snapshot.finishedAt - snapshot.startedAt).coerceAtLeast(0)) / 1000.0} с",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Снимок описывает настройки на момент чтения. Он не доказывает, что пакеты дошли до интернета.", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Внешний адрес", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                InstrumentKey({ confirmProbe = true }, enabled = !busy) { Text("Узнать мой IP") }
                            }
                            Text("Адрес снаружи виден только внешнему сервису. Проверка запускается отдельно от снимка.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            if (!probeResult.isNullOrBlank()) SelectionContainer { Text(probeResult, modifier = Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.onSurface) }
                        }
                        item { DesktopNetworkTable(snapshot, compact) }
                    }
                    ObservationPage.CHANGES -> {
                            item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Notice("До и после отключения VPN", "1. Снимите состояние с работающим VPN и зафиксируйте «до». 2. Штатно отключите другой клиент, когда безопасно потерять сеть. 3. Нажмите «Обновить». 4. Сохраните полный разбор: оба снимка, изменения и журнал LerNET останутся в одном JSON-файле.")
                            if (onPinBaseline != null) InstrumentKey(onPinBaseline, enabled = !busy) {
                                Text(if (baselinePinned) "Перезаписать снимок «до»" else "Зафиксировать текущий снимок «до»")
                            }
                            if (baselinePinned && previous != null) Text("Снимок «до» закреплён: ${observationTime(previous.finishedAt)}. Обновления его не заменяют.", fontSize = 12.sp)
                            } }
                            if (previous == null) item { Notice("Нужен второй снимок", "Нажмите «Обновить» после изменения подключения. Будет показано сравнение с предыдущим или закреплённым снимком.") }
                            else if (changes.isEmpty()) item { Notice("Настройки совпадают", "В прочитанных источниках изменений не найдено. Состояние самого канала могло измениться без изменения настроек.", observationMint) }
                            else {
                                item { PageReadingGuide(page.title, pageReadingPlan(page), reducedMotion) }
                                item { NetworkChangeSummary(previous, comparisonSnapshot ?: snapshot) }
                                item { Text("${observationTime(previous.finishedAt)} → ${observationTime(snapshot.finishedAt)} · ${changes.size} изменений", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                items(changes) { change -> ChangeDetail(change) }
                            }
                    }
                    else -> {
                        item { InstrumentSearch(query, { query = it }, "Найти в этом разделе", Modifier.fillMaxWidth()) }
                        val selected = sources.filter { sourceMatches(page, it.id) }.filter { source ->
                            query.isBlank() || source.id.contains(query, true) || source.title.contains(query, true) ||
                                source.rows.any { it.title.contains(query, true) || it.fields.any { (k, v) -> k.contains(query, true) || v.contains(query, true) } }
                        }
                        if (selected.isEmpty()) item { Notice(if (query.isBlank()) "Нет источников в этом разделе" else "Совпадений не найдено",
                            if (query.isBlank()) "Посмотрите «Все источники»: доступность зависит от версии Windows и прав." else "Попробуйте имя адаптера, адрес, процесс или название правила.") }
                        else {
                            if (page == ObservationPage.ROUTES) item { RoutePlayground(snapshot) }
                            if (page == ObservationPage.EVENTS) item { TraceControls(traceRunning, traceStatus, onStart = { confirmTrace = true }, onStopTrace) }
                            val current = selected.firstOrNull { it.id == linkedSource } ?: selected.singleOrNull()
                            if (current != null) {
                                if (selected.size > 1) item { InstrumentAuxKey({ linkedSource = null }) { Text("К источникам раздела") } }
                                item { Text(current.title, style = MaterialTheme.typography.titleMedium) }
                                reportSource(current, snapshot, query, "Windows", pageReadingPlan(page)) { row -> ProcessMark(row) }
                            } else items(selected, key = { "source:" + it.id }) { source ->
                                InstrumentJackRow(source.title, sourceStateLabel(source.state), source.rows.size.toString(),
                                    { linkedSource = source.id }, Modifier.testTag("network-source-${source.id}"))
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(sectionListState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 5.dp))
        }
    }
    if (confirmProbe) InstrumentDialog(onDismissRequest = { confirmProbe = false }, title = { Text(SecurityTexts.IP_CHECK_TITLE) },
        text = { Text(SecurityTexts.IP_CHECK_BODY) },
        confirmButton = { InstrumentCommand({ confirmProbe = false; onProbe() }) { Text("Проверить") } },
        dismissButton = { InstrumentAuxKey({ confirmProbe = false }) { Text("Отмена") } })
    if (confirmTrace) InstrumentDialog(onDismissRequest = { confirmTrace = false }, title = { Text("Разобрать сбой") },
        text = { Text("Запишем системные события TCP/IP в течение 45 секунд, до 32 МБ на устройстве. Запись общая для компьютера, а не только для выбранной программы. После старта воспроизведите сбой обычным способом. Эта кнопка не включает VPN. Содержимое пакетов и расшифровка HTTPS не запрашиваются. Данные останутся на устройстве.") },
        confirmButton = { InstrumentCommand({ confirmTrace = false; onStartTrace() }) { Text("Начать запись") } },
        dismissButton = { InstrumentAuxKey({ confirmTrace = false }) { Text("Отмена") } })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReportActionsMenu(snapshot: NetworkSnapshot?, busy: Boolean, onRefresh: () -> Unit,
                              onCancel: (() -> Unit)?, onChooseContents: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val label = "Меню отчёта"
    Box {
        TooltipArea(tooltip = { if (!expanded) HoverHint(label) }) {
            InstrumentIconKey({ expanded = true }, Modifier.size(40.dp).testTag("network-menu")) {
                KeyIcon(KeyGlyph.Menu, description = label)
            }
        }
        InstrumentMenu(expanded, { expanded = false }, Modifier.widthIn(min = 176.dp)) {
            InstrumentMenuItem(text = { Text("Скопировать всё") }, onClick = {
                expanded = false
                snapshot?.let {
                    val title = "Анализ сети · ${it.platform} · снимок ${observationTime(it.finishedAt)}"
                    clipboard.setText(AnnotatedString(NetworkTable.copyText(it, NetworkTable.build(it), title)))
                }
            }, enabled = snapshot != null, modifier = Modifier.testTag("network-copy-all"))
            InstrumentMenuItem(text = { Text("Состав отчёта") }, onClick = {
                expanded = false
                onChooseContents()
            }, enabled = snapshot != null && !busy, modifier = Modifier.testTag("network-export"))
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
        Text("Адаптеры, маршруты, DNS и правила Windows — в одном месте.\nНачните со снимка; никаких изменений сети он не делает.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun RoutePlayground(snapshot: NetworkSnapshot) {
    var address by remember { mutableStateOf("") }
    var inspected by remember { mutableStateOf<String?>(null) }
    val result = remember(snapshot, inspected) { inspected?.let { NetworkRouteSelection.select(snapshot, it) } }
    Surface(color = observationInk, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.testTag("network-route-playground")) {
        Column(Modifier.padding(16.dp)) {
            Text("Куда пошёл бы этот адрес?", fontWeight = FontWeight.SemiBold)
            Text("Рассчитаем по снимку, без DNS и отправки пакетов. Сетевой контекст: основной (1).", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                InstrumentField(address, { address = it; inspected = null }, singleLine = true, label = { Text("Числовой IPv4 или IPv6") },
                    placeholder = { Text("Например, 1.1.1.1") }, modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key in listOf(Key.Enter, Key.NumPadEnter) && address.isNotBlank()) {
                            inspected = address.trim(); true
                        } else false
                    })
                InstrumentCommand({ inspected = address.trim() }, enabled = address.isNotBlank()) { Text("Показать путь") }
            }
            if (result != null) {
                if (!result.error.isNullOrBlank()) Text(result.error.orEmpty(), fontSize = 12.sp, color = observationAmber, modifier = Modifier.padding(top = 12.dp))
                else {
                    Text(if (result.candidates.size > 1) "Несколько равных кандидатов; выбор Windows по снимку не определён." else
                        "Кандидат по наиболее точному префиксу и сумме метрик:", color = observationMint, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
                    result.candidates.forEach { route ->
                        val adapter = snapshot.adapters.firstOrNull { it.id == route.adapterId }
                        SelectionContainer { Text("${route.prefix} → ${adapter?.name ?: "интерфейс ${route.interfaceIndex}"} → ${route.nextHop}\n" +
                            "Метрика ${route.metric} + ${route.interfaceMetric} = ${route.metric.toLong() + route.interfaceMetric.toLong()}",
                            fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                    }
                    Text("Это расчёт настроек, а не подтверждение доступности адреса.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun ProcessMark(row: EvidenceRow) {
    val executable = row.fields["ExecutablePath"].orEmpty()
    val identity by produceState<ProcessIdentity?>(null, executable) {
        value = null
        if (executable.isNotBlank()) value = withContext(Dispatchers.IO) {
            runCatching { WindowsProcessIdentity.resolveObservation(executable) }.getOrNull()
        }
    }
    if (executable.isNotBlank()) {
        val icon = identity?.icon
        if (icon != null) Image(icon, contentDescription = null, modifier = Modifier.size(28.dp))
        else ReadingMark("◈", MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun NetworkChangeSummary(before: NetworkSnapshot, after: NetworkSnapshot) {
    val disabled = before.adapters.filter { it.up && it.virtual }.filter { old -> after.adapters.none { it.id == old.id && it.up } }
    val dns = NetworkDependencies.localDnsFindings(after)
    val lines = buildList {
        if (disabled.isNotEmpty()) add("Выключены или исчезли виртуальные адаптеры: ${disabled.joinToString { it.name }}.")
        if (dns.isNotEmpty()) add("Локальный DNS всё ещё требует проверки: ${dns.joinToString { it.evidence.joinToString() }}. Сверьте обработчик после отключения VPN.")
        val removed = before.routes.filter { route -> route.store == "ActiveStore" && after.routes.none { it == route } }
        if (removed.isNotEmpty()) add("Изменились или исчезли ${removed.size} текущих маршрутов. Условия выбора пути могли измениться.")
        add("Сравнение показывает изменения, но не устанавливает, какая программа их внесла. Ошибки чтения источников показаны отдельно.")
    }
    Notice("Что стоит проверить", lines.joinToString("\n"))
}

@Composable
private fun ChangeDetail(change: SnapshotChange) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp)) {
            Text(change.title, fontWeight = FontWeight.SemiBold)
            Text(ObservationGuide.source(change.sourceId).meaning, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            ReadingBlock("Как понимать изменение", "Мы сравнили два снимка одного источника. Это изменение настройки или доступности данных; оно не показывает, кто его сделал и стало ли соединение работать.")
            SelectionContainer { Column(Modifier.padding(top = 12.dp)) {
                Text("Было", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(change.before, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                Text("Стало", fontSize = 12.sp, color = observationMint)
                Text(change.after, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            } }
        }
    }
}

@Composable
private fun TraceControls(running: Boolean, status: String, onStart: () -> Unit, onStop: () -> Unit) {
    Surface(color = observationInk, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, if (running) observationMint else MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (running) "Записываем события" else "Разобрать конкретный сбой", fontWeight = FontWeight.SemiBold)
                    Text(if (running) "Воспроизведите проблему; остановится только наша запись." else "Короткий локальный сеанс. VPN включаете отдельно.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                if (running) InstrumentKey(onStop) { Text("Остановить") } else InstrumentCommand(onStart) { Text("Разобрать сбой") }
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
        ObservationPage.APPS -> key.contains("process") || key.contains("apps") || key.contains("vpn") || key.contains("listener") || key.contains("connection") || key.contains("service") || key in setOf("udp-endpoints", "lernet-context")
        ObservationPage.ROUTES -> key.contains("route")
        ObservationPage.DNS -> key.contains("dns") || key.contains("proxy") || key.contains("hosts") || key.contains("nrpt")
        ObservationPage.FILTERS -> key.contains("firewall") || key.contains("wfp") || key.contains("filter")
        ObservationPage.SYSTEM -> key in setOf("bindings", "drivers", "adapter-properties", "adapter-counters", "neighbors", "compartments", "ipsec", "nat", "nat-mappings", "hyperv-switch", "winsock", "wlan") || key.contains("system")
        ObservationPage.EVENTS -> key.contains("event") || key.contains("trace")
        ObservationPage.CHANGES -> false
    }
}

private fun pageReadingPlan(page: ObservationPage): List<String> = when (page) {
    ObservationPage.ADAPTERS -> listOf("Найдите Wi-Fi, кабель или туннель, который должен обслуживать ваш запрос.", "Сопоставьте состояние и адреса с маршрутом нужного ресурса.", "Виртуальный интерфейс и WAN Miniport сами по себе не означают подключённый VPN.")
    ObservationPage.APPS -> listOf("Начните с нужной программы и её пути EXE.", "Сопоставьте PID с родителем, службой, портами и соединениями.", "Установленный профиль, запущенная служба и работающий туннель — разные факты.")
    ObservationPage.ROUTES -> listOf("Введите IP проблемного ресурса в расчёт пути.", "Посмотрите найденный адаптер, префикс и следующий узел; служебные маршруты смотрите отдельно от интернет-пути.", "Расчёт по таблице не подтверждает ответ сервера и не учитывает собственный прокси приложения.")
    ObservationPage.DNS -> listOf("Если имя не открывается, проверьте DNS используемого интерфейса.", "Если приложения ведут себя по-разному, сравните пользовательский прокси, WinHTTP и окружение.", "Локальный прокси должен иметь работающий порт; внутреннему DNS нужен доступный путь.")
    ObservationPage.FILTERS -> listOf("Начните с категории сети и действия брандмауэра по умолчанию.", "Для правила сопоставьте программу, направление, адреса, порты и протокол одновременно.", "Подтверждение блокировки ищите в событии нужного процесса в момент сбоя; отсутствие в выборке не означает отсутствие фильтра.")
    ObservationPage.SYSTEM -> listOf("Исследуйте компоненты, связанные с используемым адаптером.", "Сравните драйверы, привязки и счётчики до и после сбоя.", "Отсутствие необязательного Hyper-V/NAT и наличие штатных компонентов — не повод менять настройки.")
    ObservationPage.EVENTS -> listOf("Сопоставьте время события со временем проблемы.", "Ищите нужную программу и адрес, затем сопоставьте номер фильтра с WFP.", "Если журнал не прочитан или отключён, отсутствие событий не доказывает исправность соединения.")
    else -> listOf("Начните с наблюдения, относящегося к вашему сбою.", "Раскройте источник: рядом с каждой записью есть объяснение, поля и их смысл.", "Сравнивайте два снимка. Факт изменения не устанавливает виновника и не подтверждает работу сети.")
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
internal fun DesktopNetworkTable(snapshot: NetworkSnapshot, compact: Boolean) {
    val sections = remember(snapshot) { NetworkTable.build(snapshot) }
    val unusual = NetworkTable.unusualCount(sections)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            border = androidx.compose.foundation.BorderStroke(1.dp, if (unusual > 0) observationAmber else MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().testTag("network-unusual-banner")) {
            Column(Modifier.padding(14.dp)) {
                Text(if (unusual > 0) "Необычных значений: $unusual" else "Необычных значений нет", fontWeight = FontWeight.SemiBold,
                    color = if (unusual > 0) observationAmber else observationMint)
                Text("Только чтение настроек Windows. ● собирается · ✕ скрыто от приложений. Имена, адреса и DNS-серверы — без оценки.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val columns = if (compact) listOf(sections) else listOf(sections.filterIndexed { i, _ -> i % 2 == 0 }, sections.filterIndexed { i, _ -> i % 2 == 1 })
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
private fun DesktopNetworkSection(section: NetworkParamSection) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 10.dp)) {
            Text(section.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
            Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                listOf("Параметр" to 0.34f, "Значение" to 0.40f, "Обычно" to 0.26f).forEach { (title, weight) ->
                    Text(title, Modifier.weight(weight), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            section.rows.forEach { row ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(Modifier.fillMaxWidth().background(if (row.unusual) observationAmber.copy(alpha = 0.12f) else Color.Transparent)
                    .padding(horizontal = 14.dp, vertical = 7.dp)) {
                    Text("${row.collected.mark} ${row.name}", Modifier.weight(0.34f), fontSize = 12.sp)
                    Column(Modifier.weight(0.40f)) {
                        SelectionContainer { Text(row.value, fontSize = 12.sp) }
                        if (row.unusual) Text("необычно", fontSize = 12.sp, color = observationAmber, fontWeight = FontWeight.SemiBold)
                    }
                    Text(row.usual, Modifier.weight(0.26f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
