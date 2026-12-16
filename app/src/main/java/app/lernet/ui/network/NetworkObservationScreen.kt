package app.lernet.ui.network

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lernet.R
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkObservationAnalysis
import app.lernet.engine.net.observation.NetworkParamSection
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.NetworkTable
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ReportContents
import app.lernet.engine.net.observation.SnapshotChange
import app.lernet.engine.net.observation.SourceState
import app.lernet.engine.text.NetworkWords
import app.lernet.ui.components.InstrumentPageBar
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NetworkInterfaceSelector
import app.lernet.ui.controls.NetworkReadings
import app.lernet.ui.controls.ObservationIpConsent
import app.lernet.ui.controls.ReportContentsDialog
import app.lernet.ui.controls.ReportFileWindow
import app.lernet.ui.controls.ReportPageIndex
import app.lernet.ui.controls.SnapshotRoutePanel
import app.lernet.ui.controls.findingDossier
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.rememberReportComparison
import app.lernet.ui.controls.rememberReportMatches
import app.lernet.ui.controls.reportChanges
import app.lernet.ui.controls.reportSearch
import app.lernet.ui.controls.reportSource
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.launchSystemActivity
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.vpn.DefaultNetworkMonitor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val SNAPSHOT_SCOPE =
    "Обновление читает настройки на устройстве. Оно не включает VPN, не меняет маршруты и не " +
        "отправляет снимок. Android показывает не все сети и не раскрывает настройки чужого VPN."
private const val PUBLIC_IP_EXPLANATION =
    "Внешний IP нельзя узнать только из локальных настроек. " +
        "Проверка обращается к одному сервису по текущему пути Android."

private val Mint = Color(0xFF80DEBE)
private val Amber = Color(0xFFFFD58A)

@Composable
fun NetworkObservationRoute(onBack: () -> Unit) {
    val vm: NetworkObservationViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openReport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openReport(uri)
    }
    ReportFileWindow(vm.reports, state.snapshot)
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) vm.cancelExport() else vm.export(uri)
    }
    LaunchedEffect(state.reportReadyAt) {
        vm.claimReport()?.let { time ->
            if (!launchSystemActivity { export.launch("LerNET-network-$time.json") }) vm.cancelExport(failed = true)
        }
    }
    val scope = rememberCoroutineScope()
    val request = rememberNetworkAccess { requested ->
        scope.launch {
            // Let the physical network callback deliver a fresh SSID or data subscription.
            withTimeoutOrNull(2_000) {
                DefaultNetworkMonitor.inventory.first {
                    if (requested == "wifi") it.current.ssid.isNotEmpty() else it.current.subscription.isNotEmpty()
                }
            }
            vm.refresh()
        }
    }
    val reviewed = state
    NetworkObservationScreen(
        state,
        onBack,
        actions = ObservationActions(
            onRefresh = vm::refresh,
            onCheckIp = vm::checkExternalIp,
            onExport = { vm.prepareExport(it, reviewed) },
            onAllowLocation = { request("wifi") },
            onToggleBaseline = vm::toggleBaseline,
            onOpenReport = {
                if (!launchSystemActivity { openReport.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                    Toast.makeText(context, R.string.expert_picker_missing, Toast.LENGTH_LONG).show()
                }
            },
            onAllowPhone = { request("cellular") },
        ),
    )
}

internal class ObservationActions(
    val onRefresh: () -> Unit,
    val onCheckIp: (AppTraffic.Binding) -> Unit,
    val onExport: (ReportContents) -> Unit,
    val onAllowLocation: () -> Unit = {},
    val onToggleBaseline: (() -> Unit)? = null,
    val onOpenReport: (() -> Unit)? = null,
    val onAllowPhone: () -> Unit = {},
)

@Composable
internal fun NetworkObservationScreen(
    state: NetworkObservationUiState,
    onBack: () -> Unit,
    actions: ObservationActions,
) {
    val requestScope = state.snapshot?.id to state.baseline?.id
    var chooseExport by key(requestScope) { rememberSaveable { mutableStateOf(false) } }
    var confirmIp by remember { mutableStateOf<AppTraffic.Binding?>(null) }
    val snapshot = state.snapshot
    val pages = rememberObservationPages(snapshot?.sources.orEmpty(), onBack)
    var adapterId by rememberSaveable(snapshot?.id) { mutableStateOf<String?>(null) }
    val table = remember(snapshot, adapterId) { snapshot?.let { NetworkTable.build(it, adapterId) }.orEmpty() }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = { ObservationBar(state, actions, table, pages.back) { chooseExport = true } },
    ) { padding ->
        ObservationReport(
            state, actions, pages, ObservationTable(table, adapterId) { adapterId = it },
            { confirmIp = AppTraffic.bind() }, Modifier.fillMaxSize().padding(padding),
        )
    }
    if (chooseExport && snapshot != null) {
        key(requestScope) {
            ReportContentsDialog({ chooseExport = false }, state.baseline != null && state.baseline !== snapshot) {
                chooseExport = false
                actions.onExport(it)
            }
        }
    }
    confirmIp?.let { ObservationIpConsent(it, { confirmIp = null }, actions.onCheckIp) }
}

private class ObservationTable(
    val sections: List<NetworkParamSection>,
    val adapterId: String?,
    val select: (String?) -> Unit,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ObservationReport(
    state: NetworkObservationUiState,
    actions: ObservationActions,
    pages: ObservationPages,
    table: ObservationTable,
    checkIp: () -> Unit,
    modifier: Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    val snapshot = state.snapshot
    var findingFilter by rememberSaveable { mutableStateOf<FindingKind?>(null) }
    val sources = snapshot?.sources.orEmpty()
    val shown = pages.shown
    val query = pages.query
    val searchWholeReport = shown == "findings"
    val comparison = rememberReportComparison(shown == "history", snapshot, state.baseline)
    val matches = rememberReportMatches(snapshot, if (searchWholeReport) query else "")
    LazyColumn(
        modifier.testTag("report_pages"), state = pages.listState,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        stickyHeader {
            // A slow first snapshot may add a progress line. Keep all four tab bounds stable under a finger.
            Surface(modifier = Modifier.fillMaxWidth(), color = LightGuide.background) {
                ReportPageIndex(
                    pages.choices, shown, pages.select,
                    reservedChapters = if (snapshot == null) listOf("Выводы", "Путь", "Устройство", "История") else emptyList(),
                )
            }
        }
        observationStatus(state, reduceMotion, actions.onRefresh)
        when (shown) {
            "findings" -> {
                if (snapshot != null) {
                    reportSearch(snapshot, query, matches, pages::openSource, pages.updateQuery)
                    findingDossier(snapshot, findingFilter, { findingFilter = it }, pages::openSource)
                    item { NetworkUnusualBanner(NetworkTable.unusualCount(table.sections), snapshot.finishedAt) }
                    item {
                        NetworkInterfaceSelector(snapshot, table.adapterId, table.select)
                        Text(
                            "● получено · ◐ нет данных · ✕ скрыто. Имена, адреса и DNS приводятся для справки.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                item { ExternalIpCard(state, checkIp) }
                items(table.sections, key = { it.title }) { section ->
                    NetworkTableCard(section, actions.onAllowLocation, actions.onAllowPhone)
                }
            }
            "sources" -> sourceIndex(sources, pages)
            "history" -> reportChanges(
                comparison, state.anchor != null, state.collecting, actions.onRefresh,
                actions.onToggleBaseline, query, pages.updateQuery,
            )
            else -> sources.firstOrNull { "source-" + it.id == shown }?.let {
                sourceDetail(it, snapshot, pages, actions)
            }
        }
        item { SnapshotScope() }
    }
}

@Composable
private fun ObservationBar(
    state: NetworkObservationUiState,
    actions: ObservationActions,
    table: List<NetworkParamSection>,
    back: () -> Unit,
    onExport: () -> Unit,
) {
    var actionsOpen by remember { mutableStateOf(false) }
    val snapshot = state.snapshot
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    InstrumentPageBar(title = {
        Text(NetworkWords.TITLE, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }, navigationIcon = {
        InstrumentIconKey(onClick = back) { Icon(LerNetSymbols.arrowBack(), "Назад") }
    }, actions = {
        if (snapshot != null || actions.onOpenReport != null) {
            Box {
                InstrumentIconKey({
                    focus.clearFocus()
                    keyboard?.hide()
                    actionsOpen = true
                }, Modifier.testTag("report-actions")) { Icon(LerNetSymbols.more(), "Действия со снимком") }
                InstrumentMenu(actionsOpen, { actionsOpen = false }) {
                    InstrumentMenuItem({ Text("Обновить локальный снимок") }, {
                        actionsOpen = false
                        actions.onRefresh()
                    }, enabled = !state.collecting)
                    InstrumentMenuItem({ Text("Скопировать таблицу") }, {
                        actionsOpen = false
                        if (snapshot != null) {
                            val title = NetworkWords.TITLE + " · Android · снимок ${time(snapshot.finishedAt)}"
                            if (!context.copyUserText(NetworkTable.copyText(snapshot, table, title))) {
                                Toast.makeText(
                                    context, R.string.clipboard_write_failed, Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }, Modifier.testTag("network_copy_all"), enabled = snapshot != null)
                    val pending = state.preparingReport || state.reportReadyAt != null || state.writingReport
                    InstrumentMenuItem({ Text(if (pending) "Сохраняем отчёт…" else "Состав отчёта и экспорт") }, {
                        actionsOpen = false
                        onExport()
                    }, enabled = snapshot != null && !state.collecting && !pending)
                    if (actions.onOpenReport != null) {
                        InstrumentMenuItem({ Text("Открыть отчёт из файла") }, {
                            actionsOpen = false
                            actions.onOpenReport()
                        }, Modifier.testTag("network-file-open"))
                    }
                }
            }
        }
    })
}

private fun LazyListScope.observationStatus(state: NetworkObservationUiState, reduceMotion: Boolean, onRefresh: () -> Unit) {
    val snapshot = state.snapshot
    item {
        Text(
            if (snapshot == null) "Локальный снимок" else "Снимок ${time(snapshot.finishedAt)} · Android",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary
        )
        if (state.collecting) {
            if (!reduceMotion) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                if (snapshot == null) "Читаем настройки, без сетевых запросов…" else "Обновляем. Ниже — предыдущий снимок.",
                modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall
            )
        }
    }
    if (state.preparingReport || state.writingReport) {
        item {
            Text(if (state.preparingReport) "Проверяем состав и размер файла…" else "Записываем отчёт…")
        }
    }
    state.notice?.let { message -> item { Text(message, style = MaterialTheme.typography.bodyMedium) } }
    if (snapshot == null && !state.collecting) {
        item {
            Text("Снимок ещё не получен. Обновите данные, чтобы увидеть настройки сети.")
            InstrumentCommand(onClick = onRefresh) { Text("Прочитать настройки") }
        }
    }
}

@Composable
private fun ExternalIpCard(state: NetworkObservationUiState, check: () -> Unit) {
    InstrumentCard(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Как нас видит интернет?", style = MaterialTheme.typography.titleMedium)
            Text(
                PUBLIC_IP_EXPLANATION,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            state.externalIp?.let { ip ->
                SelectionContainer {
                    Text(ip, style = MaterialTheme.typography.headlineSmall, color = Mint)
                }
                Text(
                    "api.ipify.org · ${time(state.externalIpAt ?: 0)} · ${if (':' in ip) "IPv6" else "IPv4"}",
                    style = MaterialTheme.typography.labelSmall
                )
                state.ipSource?.let { source ->
                    Text(
                        source.title,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                ExitNetworkInfo(state)
            }
            state.ipError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            InstrumentKey(
                onClick = check,
                enabled = !state.checkingIp && !state.collecting
            ) {
                Text(if (state.checkingIp) "Проверяем IP…" else "Проверить внешний IP")
            }
        }
    }
}

private fun LazyListScope.sourceIndex(sources: List<ObservationSource>, pages: ObservationPages) {
    val query = pages.query
    item {
        InstrumentSearch(
            query, { pages.updateQuery(it.take(256)) }, "Найти источник", Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("network_sources_search")
        )
    }
    val filtered = sources.filter { it.title.contains(query, true) || it.id.contains(query, true) }
    items(filtered, key = { "index-source-" + it.id }) { source ->
        InstrumentJackRow(
            source.title, sourceStateLabel(source.state),
            time(source.capturedAt), { pages.openSource(source.id) }, Modifier.testTag("network-source-" + source.id)
        )
    }
    if (filtered.isEmpty()) item { Text("Совпадений нет") }
}

private fun LazyListScope.sourceDetail(
    source: ObservationSource,
    snapshot: NetworkSnapshot?,
    pages: ObservationPages,
    actions: ObservationActions,
) {
    val query = pages.query
    item {
        InstrumentSearch(
            query, { pages.updateQuery(it.take(256)) },
            "Найти в выбранном источнике", Modifier.fillMaxWidth(), wellHeight = 46.dp,
            inputModifier = Modifier.testTag("network-source-query")
        )
    }
    if (source.id == "routes" && snapshot != null && query.isBlank()) {
        item {
            SnapshotRoutePanel(snapshot)
        }
    }
    reportSource(source, snapshot, query, "Android")
    if (AndroidRadioText.needsPermission(source)) item { AllowLocationButton(actions.onAllowLocation) }
    if (source.id == "wlan" && source.rows.any { it.fields["Имя сети"] == AndroidRadioText.NAME_LOCATION_OFF }) {
        item { AllowLocationButton(actions.onAllowLocation, settings = true) }
    }
    if (AndroidRadioText.needsPhone(source)) item { AllowPhoneButton(actions.onAllowPhone) }
}

@Composable
private fun SnapshotScope() {
    HorizontalDivider()
    Text(
        "Только наблюдение",
        modifier = Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.labelLarge,
        color = Mint
    )
    Text(
        SNAPSHOT_SCOPE,
        modifier = Modifier.padding(top = 6.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ExitNetworkInfo(state: NetworkObservationUiState) {
    val country = state.countryCode?.let {
        Locale.forLanguageTag("und-$it").getDisplayCountry(Locale.forLanguageTag("ru"))
    }
    Text(
        country?.let { "Страна выхода · $it (по IP)" } ?: "Страна не найдена в локальной базе",
        style = MaterialTheme.typography.bodySmall
    )
    state.origin?.let { network ->
        SelectionContainer {
            Text(
                "Сеть выхода · ${network.label}", Modifier.testTag("observation_exit_network"),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        Text(
            "На устройстве · ${network.source}", Modifier.testTag("observation_exit_network_source"),
            style = MaterialTheme.typography.labelSmall
        )
    }
    Text(
        if (state.origin == null) {
            "В локальном справочнике нет сведений о сети этого адреса."
        } else {
            "При включённом VPN это может быть сеть сервера. По ней нельзя определить домашнего провайдера."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun NetworkUnusualBanner(count: Int, at: Long) {
    val unusual = count > 0
    InstrumentCard(
        Modifier.fillMaxWidth().testTag("network_unusual_banner"),
        border = BorderStroke(1.dp, if (unusual) Amber else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (unusual) "Значений вне обычного диапазона · $count" else "Параметры видимых сетей",
                style = MaterialTheme.typography.titleSmall,
                color = if (unusual) Amber else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold
            )
            Text(
                "Снимок ${time(at)}. Сравнение с типичными значениями. Без запросов в сеть.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NetworkTableCard(section: NetworkParamSection, onAllowLocation: () -> Unit, onAllowPhone: () -> Unit) {
    NetworkReadings(section, Modifier.fillMaxWidth().testTag("network_section_" + section.title)) {
        if (section.rows.any { it.value == AndroidRadioText.NAME_NEEDS_PERMISSION }) AllowLocationButton(onAllowLocation)
        if (section.rows.any { it.value == AndroidRadioText.NAME_LOCATION_OFF }) AllowLocationButton(onAllowLocation, settings = true)
        if (section.rows.any { it.value == AndroidRadioText.TYPE_NEEDS_PERMISSION }) AllowPhoneButton(onAllowPhone)
    }
}

@Composable
private fun AllowPhoneButton(onAllowPhone: () -> Unit) {
    InstrumentKey(onClick = onAllowPhone, modifier = Modifier.testTag("network_allow_phone")) {
        Text("Разрешить чтение типа сети SIM")
    }
}

@Composable
private fun AllowLocationButton(onAllowLocation: () -> Unit, settings: Boolean = false) {
    InstrumentKey(
        onClick = onAllowLocation,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp).testTag("network_allow_location")
    ) {
        Text(if (settings) "Открыть настройки геолокации" else "Разрешить, чтобы видеть имя Wi-Fi")
    }
}

internal fun observationChanges(previous: NetworkSnapshot?, current: NetworkSnapshot?): List<SnapshotChange> {
    if (previous == null || current == null) return emptyList()
    return NetworkObservationAnalysis.compare(previous, current)
}

private fun sourceStateLabel(state: SourceState) = when (state) {
    SourceState.AVAILABLE -> "Прочитано"
    SourceState.EMPTY -> "Записей нет"
    SourceState.ACCESS_DENIED -> "Доступ закрыт"
    SourceState.UNSUPPORTED -> "Ограничение платформы"
    SourceState.ERROR -> "Ошибка чтения"
    SourceState.TIMEOUT -> "Время чтения истекло"
}
private fun time(value: Long) = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(value))
