package app.lernet.ui.controls

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostHistory
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostProbeDetail
import app.lernet.engine.boost.BoostProbeIndex
import app.lernet.engine.boost.BoostProbeTable
import app.lernet.engine.boost.BoostRange
import app.lernet.engine.boost.BoostTrafficSources
import app.lernet.engine.boost.BoostWindow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class BoostReportPage { SUMMARY, AUTOMATIC, SERVICE, EXITS, TRAFFIC, NETWORK, CLEAR }

/** Pin choices while the report is open. Domain selections never enter saved state. */
private class ReportSelection(startWithDomains: Boolean) {
    var page by mutableStateOf(if (startWithDomains) BoostReportPage.AUTOMATIC else BoostReportPage.SUMMARY)
    var chosenNetwork by mutableStateOf<BoostNetwork?>(null)
    var pinnedService by mutableStateOf<String?>(null)
    var automaticTarget by mutableStateOf<String?>(null)
    var reveal by mutableStateOf(false)
    var openingRange by mutableStateOf(BoostRange.HOUR)

    fun summary() {
        page = BoostReportPage.SUMMARY
    }

    fun select(key: String, source: BoostNetwork?) {
        pinnedService = key
        reveal = true
        chosenNetwork = source
        summary()
    }

    fun cleared() {
        chosenNetwork = null
        pinnedService = null
        automaticTarget = null
        summary()
    }
}

private class ReportHistory(
    val index: BoostProbeIndex,
    val history: BoostHistory,
    val now: Long,
    val opening: Boolean,
    val storageError: Boolean,
    val savedCount: Int,
)

@Composable
private fun BoostPanel.rememberHistory(): ReportHistory {
    val services = setup.saved.boost.services + state?.discovered.orEmpty()
    val saved = runtime?.journal?.observations?.collectAsState()?.value.orEmpty()
    val aggregate = runtime?.history?.record?.collectAsState()?.value ?: BoostHistory()
    val opening = runtime?.journal?.loading?.collectAsState()?.value == true
    val storageError = runtime?.journal?.storageError?.collectAsState()?.value == true
    var tick by remember(runtime) { mutableLongStateOf(runtime?.nowMs() ?: System.currentTimeMillis()) }
    LaunchedEffect(runtime) {
        while (true) {
            tick = runtime?.nowMs() ?: System.currentTimeMillis()
            delay(30_000)
        }
    }
    val snapshot = remember(runtime, tick, saved) { runtime?.nowMs() ?: System.currentTimeMillis() }
    val now = remember(runtime, tick, aggregate) { runtime?.nowMs() ?: System.currentTimeMillis() }
    val history = remember(aggregate, folderId, now) { aggregate.recent(folderId, now) }
    val sources = remember(folderId, history) { BoostTrafficSources.from(folderId, history.periods, history.minutes) }
    val index = remember(folderId, services, saved, snapshot, sources) {
        BoostProbeIndex(folderId, services, saved, snapshot, sources)
    }
    return ReportHistory(index, history, now, opening, storageError, saved.size)
}

private class BoostReportView(
    val panel: BoostPanel,
    val selection: ReportSelection,
    val records: ReportHistory,
    val service: BoostProbeIndex.Target?,
    val network: BoostNetwork?,
    val observed: Boolean,
    val fingerprints: Map<String, String?>,
    val table: BoostProbeTable,
) {
    val index get() = records.index
    val history get() = records.history
    val setup get() = panel.setup
    val active get() = panel.state?.takeIf { setup.saved.boost.enabled }

    @Composable
    fun labels() = remember(index, setup.members, fingerprints) { index.labels(setup.members, fingerprints) }

    @Composable
    fun window(): BoostWindow? {
        val state = active
        return panel.runtime?.inspection?.available?.collectAsState()?.value?.takeIf {
            it.folderId == panel.folderId &&
                state?.folderId == panel.folderId &&
                state.traffic != null &&
                it.network == state.network &&
                (network == null || network.id == it.network.id)
        }
    }
}

@Composable
private fun BoostPanel.report(selection: ReportSelection): BoostReportView {
    val members = setup.members
    val records = rememberHistory()
    val index = records.index
    val observed = index.networks.firstOrNull { it.id == selection.chosenNetwork?.id }
    val network = observed ?: selection.chosenNetwork
    val manual = selection.pinnedService
    val service = if (manual != null) {
        index.targets.firstOrNull { it.key == manual }
    } else {
        index.selected(selection.automaticTarget, network?.id)
    }
    // Keep an automatically selected target in place while new samples arrive.
    LaunchedEffect(folderId, manual, service?.key, network?.id) {
        if (manual == null && service != null && service.attempts(network?.id) > 0) selection.automaticTarget = service.key
    }
    // The observer can deliver its final reset after Stop. Use the same session as the
    // status lamp so stale fingerprints cannot credit a replacement cassette.
    val installed = state?.takeIf { it.folderId == folderId && it.pauseReason == null }?.installed?.fingerprints
    val current = installed?.takeIf { it.isNotEmpty() } ?: savedBoostReadings(session.savedExits, index, members)
    val table = remember(index, network, members, service, current) {
        index.table(service, network?.id, members, current)
    }
    return BoostReportView(this, selection, records, service, network, observed != null, current, table)
}

@Composable
internal fun BoostReport(
    panel: BoostPanel,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
    action: BoostAction? = null,
    startWithDomains: Boolean = false,
) {
    val selection = remember(panel.folderId) { ReportSelection(startWithDomains) }
    val view = panel.report(selection)
    val scroll = rememberScrollState()
    val inspection = panel.runtime?.inspection
    val window = view.window()
    var showRecent by remember(window, panel.session.launch) { mutableStateOf(false) }
    if (showRecent && window != null && inspection != null) {
        BoostRecentDialog(inspection, window, view.labels()) { showRecent = false }
        return
    }
    when (selection.page) {
        BoostReportPage.EXITS -> BoostExitDetails(view.table.rows, selection::summary)
        BoostReportPage.TRAFFIC -> view.Traffic()
        BoostReportPage.CLEAR -> view.ClearHistory()
        BoostReportPage.NETWORK -> BoostNetworkPicker(view.index.networks, view.network, selection::summary) { source ->
            selection.chosenNetwork = source
            selection.summary()
        }
        BoostReportPage.SERVICE, BoostReportPage.AUTOMATIC -> view.Services(onBack)
        BoostReportPage.SUMMARY -> view.Summary(scroll, action, onBack, onSettings, window) { showRecent = true }
    }
}

@Composable
private fun BoostReportView.Services(onBack: () -> Unit) {
    val automatic = selection.page == BoostReportPage.AUTOMATIC
    val catalogue = BoostCatalogue(index, setup, fingerprints, active, automatic)
    BoostServicesDialog(catalogue, network, service?.key.takeUnless { automatic }, {
        if (automatic) onBack() else selection.summary()
    }, selection::select)
}

@Composable
private fun BoostReportView.Traffic() {
    val source = TrafficSource(panel.folderId, labels(), history, records.now, index.trafficNetworks)
    BoostTrafficDialog(source, selection.openingRange, network, selection::summary)
}

@Composable
private fun BoostReportView.ClearHistory() {
    val runtime = panel.runtime
    if (runtime == null) {
        LaunchedEffect(selection) { selection.summary() }
        return
    }
    val folderId = panel.folderId
    val scope = rememberCoroutineScope()
    var clearing by remember(folderId) { mutableStateOf(false) }
    var clearError by remember(folderId) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val decision = rememberDialogDecision(folderId to attempt)
    val cancel = { if (!clearing && decision.close()) selection.summary() }
    InstrumentDialog(
        onDismissRequest = cancel,
        title = { Text("Очистить историю Boost?") }, scroll = rememberScrollState(), text = {
            Text(
                if (clearError) {
                    "Не удалось очистить историю папки «${setup.name}». Проверьте доступ к локальному хранилищу."
                } else {
                    "Очистим график, список недавних доменов и историю проверок папки «${setup.name}» во всех сетях. " +
                        "Новая история начнётся со следующих соединений и проверок. Текущие счётчики и выбранные выходы сохранятся."
                },
            )
        }, confirmButton = {
            key(decision) {
                InstrumentCommand({
                    if (clearing || !decision.close()) return@InstrumentCommand
                    clearing = true
                    scope.launch {
                        clearError = !runtime.forgetHistory(folderId)
                        clearing = false
                        if (clearError) {
                            attempt++
                        } else {
                            selection.cleared()
                        }
                    }
                }, Modifier.testTag("boost_clear_confirm"), enabled = !clearing) { Text(if (clearing) "Очищаем…" else "Очистить") }
            }
        }, dismissButton = { InstrumentAuxKey(cancel, enabled = !clearing) { Text("Назад") } }
    )
}

@Composable
private fun BoostReportView.Summary(
    scroll: ScrollState,
    action: BoostAction?,
    onBack: () -> Unit,
    onSettings: (() -> Unit)?,
    window: BoostWindow?,
    recent: () -> Unit,
) {
    InstrumentDialog(
        onDismissRequest = onBack, title = { Text("Статистика Boost") }, scroll = scroll, text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Папка · ${setup.name}", color = LightGuide.muted, style = MaterialTheme.typography.labelLarge)
                panel.Status(detailed = true, action = action)
                if (history.hasHistory) {
                    BoostTrafficKey(panel.folderId, network, index.trafficNetworks.size > 1, history, records.now) { range ->
                        selection.openingRange = range
                        selection.page = BoostReportPage.TRAFFIC
                    }
                }
                if (window != null) {
                    key(window) {
                        val disclosure = rememberDialogDecision()
                        InstrumentAuxKey(
                            disclosure.once(recent), Modifier.fillMaxWidth().testTag("boost_recent_open")
                        ) { Text("Показать домены за 90 с") }
                    }
                }
                Text("HTTPS-проверки · последние 24 часа", color = LightGuide.muted, style = MaterialTheme.typography.labelMedium)
                if (records.opening) {
                    Text("Открываем историю проверок…", color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Checks(scroll)
                    ClearKey()
                }
            }
        }, confirmButton = { InstrumentAuxKey(onBack) { Text(if (onSettings == null) "Назад" else "Закрыть") } },
        dismissButton = if (onSettings == null) {
            null
        } else {
            (
                {
                    InstrumentAuxKey(onSettings, Modifier.testTag("boost_report_settings")) { Text("Настроить") }
                }
                )
        }
    )
}

@Composable
private fun BoostReportView.ClearKey() {
    if (panel.runtime != null && (history.hasHistory || index.hasSamples)) {
        InstrumentAuxKey({ selection.page = BoostReportPage.CLEAR }, Modifier.fillMaxWidth().testTag("boost-clear")) {
            Text("Очистить историю папки")
        }
    }
}

@Composable
private fun BoostReportView.Checks(scroll: ScrollState) {
    if (records.storageError) {
        Text(
            "Часть истории доступна только в текущем сеансе. Проверьте доступ к локальному хранилищу.",
            color = LightGuide.warning
        )
    }
    when {
        service != null -> {
            ServiceKey(service, scroll)
            NetworkKey()
            if (network == null || observed) Measurements()
        }
        selection.pinnedService != null && index.targets.isNotEmpty() -> {
            InstrumentPlate {
                Text("Выбранного сервиса больше нет в истории за сутки.", color = LightGuide.warning)
                InstrumentAuxKey({ selection.page = BoostReportPage.SERVICE }, Modifier.fillMaxWidth().testTag("boost_report_service")) {
                    Text("Выбрать другой сервис")
                }
            }
        }
        else -> NoChecks()
    }
}

@Composable
private fun BoostReportView.NoChecks() {
    InstrumentPlate {
        Text("Проверок пока нет", style = MaterialTheme.typography.titleSmall)
        if (remember(history) { history.periods.any { it.counts.replied > 0 } }) {
            Text("Обычные ответы видны на графике.", style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "Если за 90 с два подключения к домену ждут ответа по 4 с или дольше, Boost проверит его по HTTPS.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Для регулярных проверок добавьте сервис вручную.", color = LightGuide.muted,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun BoostReportView.ServiceKey(service: BoostProbeIndex.Target, scroll: ScrollState) {
    val scope = rememberCoroutineScope()
    val live = remember(index, active, network?.id) { index.livePaths(active, network?.id) }
    val position = if (selection.reveal) {
        Modifier.onGloballyPositioned { layout ->
            val top = layout.positionInParent().y.toInt()
            selection.reveal = false
            scope.launch { scroll.scrollTo(top) }
        }
    } else {
        Modifier
    }
    InstrumentAuxKey({ selection.page = BoostReportPage.SERVICE }, Modifier.fillMaxWidth().testTag("boost_report_service").then(position)) {
        Column(Modifier.fillMaxWidth()) {
            if (index.targets.size > 1) {
                Text(
                    "Сервисы и выходы · ${index.targets.size}",
                    style = MaterialTheme.typography.labelSmall, color = LightGuide.muted
                )
            }
            Text(service.label)
            CurrentBoostPath(live[service.key], setup.names)
        }
    }
    if (service.previous) {
        Text(
            "История прежнего адреса. Его больше нет в списке заданных сервисов.",
            color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun BoostReportView.NetworkKey() {
    InstrumentAuxKey(
        { selection.page = BoostReportPage.NETWORK },
        Modifier.fillMaxWidth().testTag("boost_report_network"),
        enabled = index.networks.isNotEmpty() || network != null
    ) {
        Text(network?.label ?: "Все сети")
    }
    if (network != null && !observed) {
        Text(
            "За сутки в этой сети нет проверок. Можно выбрать другую сеть.",
            style = MaterialTheme.typography.bodyMedium, color = LightGuide.warning
        )
    }
}

@Composable
private fun BoostReportView.Measurements() {
    InstrumentPlate {
        BoostReadingsTable(table)
        if (table.hiddenEmpty > 0) {
            Text(
                "Без замеров · ${table.hiddenEmpty}",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
    }
    if (table.rows.size > 12 || table.rows.any { it.counts.attempts > it.counts.replies }) {
        InstrumentKey(
            { selection.page = BoostReportPage.EXITS },
            Modifier.fillMaxWidth().testTag("boost_report_exits")
        ) {
            Text("Все выходы с замерами · ${table.rows.count { it.counts.attempts > 0 }}")
        }
    }
    table.mostReplies?.let { row ->
        Text(
            "Выше доля ответов у «${row.label}» · ${row.counts.replies} из ${row.counts.attempts}.",
            modifier = Modifier.testTag("boost_report_comparison"), color = LightGuide.accent,
            style = MaterialTheme.typography.titleSmall
        )
        Text("Сравнили выходы с пятью и более проверками в одной сети.", style = MaterialTheme.typography.bodySmall)
    }
    if (table.splitNetworks) {
        Text(
            "Выберите одну сеть, чтобы сравнить выходы в одинаковых условиях.",
            color = LightGuide.accent, style = MaterialTheme.typography.bodySmall
        )
    }
    Text(
        "Ответы / проверки. Отклик — медиана успешных замеров.", color = LightGuide.muted,
        style = MaterialTheme.typography.bodySmall
    )
    if (records.savedCount >= BoostJournal.MAX_ENTRIES) {
        Text(
            "Хранятся последние ${BoostJournal.MAX_ENTRIES} проверок всех папок. Период может быть короче суток.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
        )
    }
    if (table.latest.isNotEmpty()) ProbeDetails(table.latest)
}

@Composable
private fun ProbeDetails(filtered: List<BoostProbeDetail>) {
    var expanded by remember { mutableStateOf(false) }
    InstrumentAuxKey({ expanded = !expanded }, Modifier.fillMaxWidth().testTag("boost-recent")) {
        Text(if (expanded) "Свернуть проверки" else "Последние проверки · ${minOf(12, filtered.size)}")
    }
    if (expanded) {
        val format = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
        filtered.forEach { sample ->
            val result = sample.resultText()
            Text(
                "${format.format(Date(sample.atMs))} · ${sample.label} · $result",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(sample.network, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}
