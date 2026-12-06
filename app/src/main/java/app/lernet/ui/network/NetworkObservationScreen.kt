package app.lernet.ui.network

import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.components.InstrumentPageBar

import app.lernet.ui.controls.ReportContentsDialog
import app.lernet.ui.controls.findingDossier
import app.lernet.ui.controls.rememberReportMatches
import app.lernet.ui.controls.reportSearch
import app.lernet.ui.controls.reportSource
import app.lernet.ui.controls.ReportPage
import app.lernet.ui.controls.ReportPageIndex
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem

import app.lernet.engine.net.observation.NetworkTable
import app.lernet.engine.net.observation.NetworkParamSection
import app.lernet.engine.net.observation.Collected
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.background
import app.lernet.R
import app.lernet.engine.text.NetworkWords

import androidx.compose.ui.res.stringResource

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lernet.engine.net.observation.*
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.motion.rememberReduceMotion
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Mint = Color(0xFF80DEBE)
private val Amber = Color(0xFFFFD58A)

@Composable
fun NetworkObservationRoute(onBack: () -> Unit) {
    val vm: NetworkObservationViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) vm.cancelExport() else vm.export(uri)
    }
    // Asked only when the user taps «Разрешить»: Android shows the Wi-Fi name only to apps with location access.
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refresh() }
    NetworkObservationScreen(state, onBack, vm::refresh, vm::checkExternalIp,
        onExport = { contents ->
            vm.prepareExport(contents)?.let { time -> export.launch("LerNET-network-$time.json") }
        },
        onAllowLocation = {
            location.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
        })
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun NetworkObservationScreen(
    state: NetworkObservationUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onCheckIp: () -> Unit,
    onExport: (ReportContents) -> Unit,
    onAllowLocation: () -> Unit = {},
) {
    val reduceMotion = rememberReduceMotion()
    var page by rememberSaveable { mutableStateOf("findings") }
    var origin by rememberSaveable { mutableStateOf<String?>(null) }
    var originIndex by rememberSaveable { mutableIntStateOf(0) }
    var originOffset by rememberSaveable { mutableIntStateOf(0) }
    var originQuery by rememberSaveable { mutableStateOf("") }
    var pageStartIndex by rememberSaveable { mutableIntStateOf(0) }
    var pageStartOffset by rememberSaveable { mutableIntStateOf(0) }
    var chooseExport by rememberSaveable { mutableStateOf(false) }
    var actionsOpen by remember { mutableStateOf(false) }
    var confirmIp by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val snapshot = state.snapshot
    val changes = remember(state.previous, snapshot) { observationChanges(state.previous, snapshot) }
    val sources = snapshot?.sources.orEmpty()
    val pages = remember(sources) {
        val pathIds = setOf("adapters", "routes", "dns", "wlan", "radio", "wifi", "filters")
        val (path, device) = sources.distinctBy { it.id }.partition { it.id in pathIds }
        buildList {
            add(ReportPage("findings", "Выводы", "Обзор"))
            path.forEach { add(ReportPage("source-" + it.id, it.title, "Сетевой путь")) }
            device.forEach { add(ReportPage("source-" + it.id, it.title, "Устройство")) }
            if (sources.isNotEmpty()) add(ReportPage("sources", "Источники снимка", "Снимок"))
            add(ReportPage("history", "История", "Снимок"))
        }
    }
    val shown = pages.firstOrNull { it.id == page }?.id ?: "findings"
    val detail = sources.firstOrNull { "source-" + it.id == shown }
    val listState = key(shown) {
        rememberLazyListState(if (shown == page) pageStartIndex else 0, if (shown == page) pageStartOffset else 0)
    }
    val searchWholeReport = shown == "findings" || shown == "history"
    val matches = rememberReportMatches(snapshot, if (searchWholeReport) query else "")
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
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
        } else onBack()
    }
    androidx.activity.compose.BackHandler(origin != null) { back() }
    LaunchedEffect(shown, page) {
        if (shown != page) {
            page = shown
            origin = null
            query = ""
            pageStartIndex = 0
            pageStartOffset = 0
        }
    }
    val table = remember(snapshot) { snapshot?.let(NetworkTable::build).orEmpty() }
    val clipboard = LocalClipboardManager.current
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = androidx.compose.ui.graphics.Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            InstrumentPageBar(title = { Text(NetworkWords.TITLE, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, navigationIcon = {
                InstrumentIconKey(onClick = ::back) { Icon(LerNetSymbols.arrowBack(), "Назад") }
            }, actions = {
                if (snapshot != null) Box {
                    InstrumentIconKey({
                        focus.clearFocus()
                        keyboard?.hide()
                        actionsOpen = true
                    }, Modifier.testTag("report-actions")) { Icon(LerNetSymbols.more(), "Действия со снимком") }
                    InstrumentMenu(actionsOpen, { actionsOpen = false }) {
                        InstrumentMenuItem({ Text("Обновить локальный снимок") }, {
                            actionsOpen = false
                            onRefresh()
                        }, enabled = !state.collecting)
                        InstrumentMenuItem({ Text("Скопировать всё") }, {
                            actionsOpen = false
                            clipboard.setText(AnnotatedString(NetworkTable.copyText(snapshot, table,
                                NetworkWords.TITLE + " · Android · снимок ${time(snapshot.finishedAt)}")))
                        }, Modifier.testTag("network_copy_all"))
                        InstrumentMenuItem({ Text("Состав отчёта и экспорт") }, {
                            actionsOpen = false
                            chooseExport = true
                        }, enabled = !state.collecting)
                    }
                }
            })
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("report_pages"), state = listState, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text(if (snapshot == null) "Локальный снимок" else "Снимок ${time(snapshot.finishedAt)} · Android",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (state.collecting) {
                    if (!reduceMotion) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (snapshot == null) "Читаем настройки, без сетевых запросов…" else "Обновляем. Ниже — предыдущий снимок.",
                        modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
            stickyHeader {
                ReportPageIndex(pages, shown, ::selectPage)
            }
            if (snapshot != null && searchWholeReport) reportSearch(snapshot, query, matches) { query = it }
            if (snapshot == null && !state.collecting) item {
                Text("Снимок ещё не получен. Обновите данные, чтобы увидеть настройки сети.")
                InstrumentCommand(onClick = onRefresh) { Text("Прочитать настройки") }
            }
            when (shown) {
                "findings" -> {
                    if (snapshot != null) findingDossier(snapshot, snapshot.findings) { id -> selectPage("source-" + id) }
                    if (snapshot != null) item {
                        NetworkUnusualBanner(NetworkTable.unusualCount(table), snapshot.finishedAt)
                    }

                    if (snapshot != null) item {
                        Text("● собирается · ◐ система отдаёт, LerNET пока не собирает · ✕ скрыто от приложений. " +
                            "Оценка «обычно» есть только у полей со стандартным значением; имена, адреса и DNS-серверы — без оценки.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item {
                        InstrumentCard(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Как нас видит интернет?", style = MaterialTheme.typography.titleMedium)
                                Text("Внешний IP нельзя узнать только из локальных настроек. Проверка обращается к одному сервису по текущему пути Android.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                state.externalIp?.let { ip -> SelectionContainer { Text(ip, style = MaterialTheme.typography.headlineSmall, color = Mint) }
                                    Text("api.ipify.org · ${time(state.externalIpAt ?: 0)} · ${if (':' in ip) "IPv6" else "IPv4"}", style = MaterialTheme.typography.labelSmall)
                                    Text("Страна: ${state.countryCode?.let { Locale("", it).getDisplayCountry(Locale.getDefault()) } ?: "не найдена в локальной базе"} · по локальной IP-базе, не GPS",
                                        style = MaterialTheme.typography.bodySmall)
                                    Text("Провайдер: данных в локальном справочнике нет. IP может принадлежать выходному серверу VPN.", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                state.ipError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                                InstrumentKey(onClick = { confirmIp = true }, enabled = !state.checkingIp && !state.collecting) {
                                    Text(if (state.checkingIp) "Проверяем IP…" else "Проверить внешний IP")
                                }
                            }
                        }
                    }
                    items(table, key = { it.title }) { section -> NetworkTableCard(section, onAllowLocation) }
                }
                "sources" -> {
                    item {
                        InstrumentSearch(query, { query = it }, "Найти источник", Modifier.fillMaxWidth())
                    }
                    val filtered = sources.filter { it.title.contains(query, true) || it.id.contains(query, true) }
                    items(filtered, key = { "index-source-" + it.id }) { source ->
                        app.lernet.ui.controls.InstrumentJackRow(source.title, sourceStateLabel(source.state),
                            time(source.capturedAt), { selectPage("source-" + source.id) })
                    }
                    if (filtered.isEmpty()) item { Text("Совпадений нет") }
                }
                "history" -> {
                    item {
                        Text("Что поменялось?", style = MaterialTheme.typography.titleLarge)
                        Text(if (state.previous == null) "Нужны два снимка. Нажмите обновление после смены сети или настройки — здесь появится разница."
                            else "Сравниваем ${time(state.previous.finishedAt)} → ${time(snapshot?.finishedAt ?: 0)}. Изменение настройки не говорит, кто её изменил.",
                            modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.previous != null && changes.isEmpty()) Text("В доступных источниках различий нет.", modifier = Modifier.padding(top = 12.dp), color = Mint)
                    }
                    items(changes) { change ->
                        InstrumentCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(change.title, style = MaterialTheme.typography.titleMedium)
                                MobileReadingBlock("Что описывает источник", ObservationGuide.source(change.sourceId, "Android").meaning)
                                MobileReadingBlock("Как понимать изменение", "Сравниваем два снимка. Изменение настройки или доступности данных не показывает, кто его сделал и работает ли соединение.")
                                SelectionContainer { Column { Text("Было · ${change.before}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(8.dp)); Text("Стало · ${change.after}", style = MaterialTheme.typography.bodySmall, color = Mint) } }
                            }
                        }
                    }
                }
                else -> detail?.let { source ->
                    item { InstrumentSearch(query, { query = it }, "Найти в выбранном источнике", Modifier.fillMaxWidth(), wellHeight = 46.dp) }
                    reportSource(source, snapshot, query, "Android")
                    if (AndroidRadioText.needsPermission(source)) item { AllowLocationButton(onAllowLocation) }
                }
            }
            item {
                HorizontalDivider()
                Text("Только наблюдение", modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge, color = Mint)
                Text("Обновление читает настройки на устройстве. Оно не включает VPN, не меняет маршруты и не отправляет снимок. Android показывает не все сети и не раскрывает настройки чужого VPN.",
                    modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.notice?.let { Text(it, modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
    if (chooseExport) ReportContentsDialog({ chooseExport = false }) {
        chooseExport = false
        onExport(it)
    }
    if (confirmIp) InstrumentDialog(onDismissRequest = { confirmIp = false }, title = { Text(stringResource(R.string.network_ip_dialog_title)) },
        text = { Text(stringResource(R.string.network_ip_dialog_body)) },
        confirmButton = { InstrumentAuxKey(onClick = { confirmIp = false; onCheckIp() }) { Text("Проверить") } },
        dismissButton = { InstrumentAuxKey(onClick = { confirmIp = false }) { Text("Отмена") } })
}

@Composable
private fun NetworkUnusualBanner(count: Int, at: Long) {
    val unusual = count > 0
    InstrumentCard(Modifier.fillMaxWidth().testTag("network_unusual_banner"),
        border = BorderStroke(1.dp, if (unusual) Amber else MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (unusual) "Необычных значений: $count" else "Необычных значений нет", style = MaterialTheme.typography.titleSmall,
                color = if (unusual) Amber else Mint, fontWeight = FontWeight.SemiBold)
            Text("Снимок ${time(at)}. Только чтение настроек: запросы в сеть отсюда не отправляются.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NetworkTableCard(section: NetworkParamSection, onAllowLocation: () -> Unit = {}) {
    InstrumentCard(Modifier.fillMaxWidth().testTag("network_section_${section.title}")) {
        Column(Modifier.padding(vertical = 10.dp)) {
            Text(section.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                listOf("Параметр" to 0.36f, "Значение" to 0.38f, "Обычно" to 0.26f).forEach { (title, weight) ->
                    Text(title, Modifier.weight(weight), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            section.rows.forEach { row ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(Modifier.fillMaxWidth()
                    .background(if (row.unusual) Amber.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .semantics { if (row.unusual) stateDescription = "необычно" }) {
                    Text("${row.collected.mark} ${row.name}", Modifier.weight(0.36f), style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.weight(0.38f)) {
                        SelectionContainer { Text(row.value, style = MaterialTheme.typography.bodySmall,
                            color = if (row.collected == Collected.YES) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (row.unusual) Text("необычно", style = MaterialTheme.typography.labelSmall, color = Amber, fontWeight = FontWeight.SemiBold)
                    }
                    Text(row.usual, Modifier.weight(0.26f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (section.rows.any { it.value == AndroidRadioText.NAME_NEEDS_PERMISSION }) AllowLocationButton(onAllowLocation)
        }
    }
}

/** The honest ask: Android needs location access only to show the Wi-Fi name; the reason is in the row above. */
@Composable
private fun AllowLocationButton(onAllowLocation: () -> Unit) {
    InstrumentKey(onClick = onAllowLocation, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp).testTag("network_allow_location")) {
        Text("Разрешить, чтобы видеть имя Wi-Fi")
    }
}

@Composable
private fun MobileReadingBlock(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

internal fun observationChanges(previous: NetworkSnapshot?, current: NetworkSnapshot?): List<SnapshotChange> {
    if (previous == null || current == null) return emptyList()
    return NetworkObservationAnalysis.compare(previous, current)
}

private fun sourceStateLabel(state: SourceState) = when (state) {
    SourceState.AVAILABLE -> "Прочитано"; SourceState.EMPTY -> "Записей нет"; SourceState.ACCESS_DENIED -> "Доступ закрыт"
    SourceState.UNSUPPORTED -> "Ограничение платформы"; SourceState.ERROR -> "Ошибка чтения"; SourceState.TIMEOUT -> "Время чтения истекло"
}
private fun time(value: Long) = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(value))
