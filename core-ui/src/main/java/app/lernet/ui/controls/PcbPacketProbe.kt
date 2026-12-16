package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.PatternSign
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.RouteTestSeries
import app.lernet.routing.policy.VpnEntryDecision

fun PolicyTree.boardNetworks() = nodes.flatMap { rule ->
    rule.conditions.blocks.filter { it.kind == ConditionKind.CONNECTION_NETWORK }
        .mapNotNull { it.connection?.takeIf(ConnectionNetworkSelector::valid) }
}.distinct().sortedBy(ConnectionNetworkSelector::caption)

fun packetOwners(nodes: Collection<PolicyNode>, platform: RoutePlatform): List<String> {
    val kind = if (platform == RoutePlatform.ANDROID) ConditionKind.APP else ConditionKind.PROCESS
    return nodes.flatMap { it.conditions.blocks }.filter { it.kind == kind }.flatMap { it.values }
        .map(PatternSign::body).filter(String::isNotBlank).distinct().sorted()
}

@Composable
fun PcbPacketDialog(
    source: PcbProbeSource,
    compile: () -> PolicyProgram,
    onResult: (PolicyRoutePreview) -> Unit,
    onDismiss: () -> Unit,
    memory: PcbProbeMemory = remember { PcbProbeMemory() },
    onClear: () -> Unit = {},
) {
    val session = remember(memory) { ProbeSession(memory) }
    val current by rememberUpdatedState(source.revision)
    val choose by rememberUpdatedState(onResult)
    val request = session.progress as? ProbeProgress.Request
    LaunchedEffect(session, request) {
        if (request != null) session.run(request, source, compile, { current }) { choose(it) }
    }
    val report = session.progress as? ProbeProgress.Report
    val valid = report?.takeIf { it.revision == current }
    val form = session.form
    val ownerError = source.ownerError(form.owner)
    val draft = remember(form, source.platform) { form.parse(source.platform) }
    val staleNetwork = form.selector != null && form.selector !in source.networks
    val ready = session.canEdit && draft.error == null && ownerError == null && !staleNetwork
    InstrumentDialog(
        onDismiss,
        title = { Text(if (valid == null) "Тест пути" else "Пути пакетов") },
        text = {
            val scroll = key(valid != null, session.changesOnly) { rememberScrollState() }
            Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (valid != null) {
                    ProbeResults(valid, source.catalog, session) { session.reveal(it, valid.revision, current, choose) }
                } else {
                    ProbeWarnings(session, report != null, staleNetwork)
                    ProbeFields(session, source, draft, ownerError)
                    if (session.hasHistory) {
                        InstrumentAuxKey({
                            session.clear()
                            onClear()
                        }, Modifier.fillMaxWidth().testTag("pcb-series-clear"), enabled = session.canEdit) {
                            Text("Сбросить список и сравнение")
                        }
                    }
                }
            }
        },
        dismissButton = { InstrumentAuxKey(onDismiss) { Text(if (valid == null) "Отмена" else "Закрыть") } },
        confirmButton = {
            if (valid != null) {
                InstrumentCommand(session::edit, Modifier.testTag("pcb-series-edit")) { Text("К адресам") }
            } else {
                InstrumentCommand(
                    { session.request(draft, current) }, enabled = ready,
                    modifier = Modifier.testTag("pcb-probe-run")
                ) { Text(if (session.canEdit) "Проверить" else "Проверка…") }
            }
        }
    )
}

@Composable
private fun ProbeWarnings(session: ProbeSession, expired: Boolean, networkChanged: Boolean) {
    val selector = session.form.selector
    val editing = session.canEdit
    if (expired || session.progress == ProbeProgress.Changed) {
        Text(
            "Изменились условия теста. Проверьте путь ещё раз.", color = LightGuide.warning,
            modifier = Modifier.testTag("pcb-probe-stale")
        )
    }
    if (networkChanged) {
        Text(
            "В правилах больше нет сети «" + selector?.caption().orEmpty() + "».",
            color = LightGuide.warning, style = MaterialTheme.typography.bodyMedium
        )
        InstrumentAuxKey(
            { session.form = session.form.copy(selector = null) },
            Modifier.fillMaxWidth().testTag("pcb-network-stale"), enabled = editing,
        ) {
            Text("Сбросить выбор сети")
        }
    }
    if (session.progress == ProbeProgress.Failed) {
        Text(
            "Не удалось рассчитать путь. Проверьте схему или повторите тест.", color = LightGuide.problem,
            modifier = Modifier.testTag("pcb-probe-failed")
        )
    }
}

@Composable
private fun ProbeResults(
    series: ProbeProgress.Report,
    catalog: PcbProbeCatalog?,
    session: ProbeSession,
    reveal: (RouteTestSeries.Result) -> Unit,
) {
    val changesOnly = session.changesOnly
    val list = series.rows
    val changed = list.count { it.changed }
    val compared = list.count { it.previous != null }
    val summary = when {
        compared == 0 -> "Адресов в тесте · " + list.size
        changed == 0 -> "Без изменений · " + compared
        else -> "Изменений · " + changed + " из " + compared
    }
    Text(
        summary,
        style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("pcb-series-summary")
    )
    if (compared in 1 until list.size) {
        Text(
            "Впервые в тесте · " + (list.size - compared), style = MaterialTheme.typography.bodyMedium,
            color = LightGuide.muted, modifier = Modifier.testTag("pcb-series-new")
        )
    }
    Text(
        if (compared == 0) {
            "Выберите адрес, чтобы открыть результат на плате. После правки правил повторите тест для сравнения."
        } else {
            "Сравнение с предыдущим тестом для тех же адресов и свойств пакета."
        },
        style = MaterialTheme.typography.bodySmall
    )
    if (changed > 0) {
        InstrumentAuxKey(
            { session.changesOnly = !changesOnly },
            Modifier.fillMaxWidth().testTag("pcb-series-filter")
        ) {
            Text(if (changesOnly) "Показать все" else "Только изменения · " + changed)
        }
    }
    list.forEachIndexed { index, item ->
        if (!changesOnly || item.changed) {
            ProbeLine(
                index, item, compared > 0, catalog,
                series.previous[item.destination.input]
            ) { reveal(item) }
        }
    }
}

@Composable
private fun ProbeLine(
    index: Int,
    item: RouteTestSeries.Result,
    comparing: Boolean,
    catalog: PcbProbeCatalog?,
    previousLabel: String?,
    select: () -> Unit
) {
    val label = when (item.difference) {
        RouteTestSeries.Difference.FIRST -> "Первый тест"
        RouteTestSeries.Difference.SAME -> "Без изменений"
        RouteTestSeries.Difference.EXIT -> "Изменился выход или его параметры"
        RouteTestSeries.Difference.PATH -> "Другой путь к тому же выходу"
        RouteTestSeries.Difference.EVIDENCE -> "Изменился результат проверки"
        RouteTestSeries.Difference.PRIORITY -> "Изменилось решение до схемы"
    }
    InstrumentAuxKey(select, Modifier.fillMaxWidth().testTag("pcb-series-row-" + index)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.destination.label, style = MaterialTheme.typography.titleSmall)
            if (comparing) {
                Text(
                    label, style = MaterialTheme.typography.bodySmall,
                    color = if (item.changed) LightGuide.accent else LightGuide.muted
                )
            }
            if (item.changed) {
                Text(
                    "Было · " + (previousLabel ?: probeStatus(item.previous, catalog)),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            PcbProbeReadout(PcbProbeResult(item.preview, 0), expanded = true, catalog = catalog)
        }
    }
}

private fun VpnEntryDecision.caption() = when (this) {
    VpnEntryDecision.EXCLUDED_PACKAGE -> "Вне VPN · приложение"
    VpnEntryDecision.DNS -> "VPN · обработка DNS"
    VpnEntryDecision.LOCAL_ADDRESS -> "VPN · адрес напрямую"
    VpnEntryDecision.DIRECT_PROGRAM -> "VPN · программа напрямую"
}

internal fun probeStatus(preview: PolicyRoutePreview?, catalog: PcbProbeCatalog?): String {
    val board = boardStatus(preview, catalog)
    return preview?.beforeBoard?.let { it.caption() + " · " + board } ?: board
}

private fun boardStatus(preview: PolicyRoutePreview?, catalog: PcbProbeCatalog?): String = when (preview?.confidence) {
    PolicyPreviewConfidence.MATCHED -> (if (preview.beforeBoard != null) "По схеме · " else "Выход · ") + (
        preview.target?.let { exit ->
            catalog?.describe(exit) ?: if (exit.channelId != null) "Канал" else PcbSocket.forTarget(exit.target).caption
        } ?: "определён"
        )
    PolicyPreviewConfidence.INCOMPLETE -> "Нужны данные · " + preview.missingFacts.joinToString(", ")
    PolicyPreviewConfidence.NO_MATCH -> "Подходящего правила нет"
    PolicyPreviewConfidence.INVALID -> preview.errors.firstOrNull() ?: "Схема содержит ошибки"
    null -> "Тестовый пакет готов"
}

@Composable
fun PcbProbeReadout(
    result: PcbProbeResult?,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    catalog: PcbProbeCatalog? = null,
    onClear: (() -> Unit)? = null,
    title: (String) -> String? = { null },
) {
    var show by remember(result) { mutableStateOf(false) }
    val preview = result?.preview
    val priority = preview?.beforeBoard?.caption()
    val status = boardStatus(preview, catalog)
    val full = listOfNotNull(result?.address, priority, status).joinToString(" · ")
    val tone = probeTone(priority, preview)
    val hasTrace = !expanded && preview?.trace != null
    if (show && preview != null) RouteDecisionDialog(preview, title, full) { show = false }
    val readoutHeight = (if (hasTrace) 48.dp else 38.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(
        modifier.fillMaxWidth().heightIn(min = readoutHeight).phosphorDisplay()
            .then(if (hasTrace) Modifier.clickable(role = Role.Button, onClickLabel = "Как выбран путь") { show = true } else Modifier)
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("pcb-probe-readout"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        InstrumentLamp(tone)
        Column(Modifier.weight(1f)) {
            if (result?.address != null) {
                Text(
                    result.address, style = MaterialTheme.typography.labelSmall,
                    color = LightGuide.muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (priority != null) {
                Text(
                    priority, style = MaterialTheme.typography.labelLarge, color = tone,
                    modifier = Modifier.testTag("pcb-probe-priority")
                )
            }
            Text(
                status, style = MaterialTheme.typography.bodySmall, color = if (priority == null) tone else LightGuide.muted,
                maxLines = if (!hasTrace) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis
            )
        }
        if (hasTrace) KeyIcon(KeyGlyph.Next, tint = tone, description = "Разбор")
        if (onClear != null) {
            InstrumentIconKey(onClear, Modifier.size(44.dp).testTag("pcb-clear-result")) {
                KeyIcon(KeyGlyph.Close, description = "Скрыть результат теста")
            }
        }
    }
}

private fun probeTone(priority: String?, preview: PolicyRoutePreview?): Color {
    if (priority != null) return LightGuide.warning
    return when (preview?.confidence) {
        PolicyPreviewConfidence.MATCHED -> Color(0xFFA5E6B6)
        PolicyPreviewConfidence.INVALID -> LightGuide.problem
        PolicyPreviewConfidence.INCOMPLETE -> LightGuide.warning
        else -> Color(0xFFA9C7AF)
    }
}
