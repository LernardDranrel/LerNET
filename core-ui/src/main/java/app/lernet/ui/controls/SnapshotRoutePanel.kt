package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.Collected
import app.lernet.engine.net.observation.NetworkParamSection
import app.lernet.engine.net.observation.NetworkRouteSelection
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.PathEvidence
import app.lernet.engine.net.observation.PathReason
import app.lernet.engine.net.observation.SnapshotPath
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Only records already present in the report are used. No network access or name resolution. */
@Composable
fun SnapshotRoutePanel(snapshot: NetworkSnapshot) {
    var address by rememberSaveable { mutableStateOf("") }
    var inspected by rememberSaveable { mutableStateOf<String?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val enabled = NetworkRouteSelection.isNumericAddress(address.trim())
    val example = remember(snapshot) {
        snapshot.adapters.filter { it.up }.flatMap { it.dns }
            .firstOrNull { NetworkRouteSelection.isNumericAddress(it) }
    }
    fun inspect() {
        if (!enabled) return
        inspected = address.trim()
        details = false
        focus.clearFocus()
    }
    InstrumentPlate(Modifier.testTag("network-route-playground"), fasteners = true) {
        Text("Куда пошёл бы этот адрес?", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
        Text("Расчёт по снимку. Без DNS и отправки пакетов.", style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 677.dp * LocalDensity.current.fontScale
            val entry: @Composable () -> Unit = {
                NetworkHostField(
                    "IP",
                    address,
                    {
                        address = it
                        inspected = null
                    },
                    options = HostOptions(numericOnly = true),
                    onSubmit = ::inspect,
                )
            }
            val keys: @Composable () -> Unit = {
                if (example != null && (address.isBlank() || wide)) {
                    InstrumentAuxKey({
                        address = example
                        inspected = null
                    }, Modifier.fillMaxWidth().testTag("snapshot_dns_example")) {
                        Text("Подставить DNS из снимка · " + example)
                    }
                }
                InstrumentCommand(::inspect, Modifier.fillMaxWidth().testTag("snapshot_run"), enabled = enabled) { Text("Показать путь") }
            }
            if (wide) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(15.dp)
                ) {
                    Box(Modifier.weight(1.35f)) { entry() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) { keys() }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    entry()
                    keys()
                }
            }
        }
        val host = inspected ?: return@InstrumentPlate
        SnapshotRoutes(snapshot, host, details) { details = it }
    }
}

private fun PathReason.caption() = when (this) {
    PathReason.PREFERRED -> "Приоритет по таблице"
    PathReason.TIE -> "Равный приоритет"
    PathReason.VISIBLE -> "Совпадение по адресу"
    PathReason.BROADER -> "Есть более точное правило"
    PathReason.HIGHER_COST -> "Сумма метрик выше"
    PathReason.DOWN -> "Адаптер отключён"
    PathReason.STORED -> "Вне активной таблицы"
    PathReason.OTHER_CONTEXT -> "Другой сетевой контекст"
    PathReason.UNKNOWN -> "Недостаточно данных"
}

@Composable
fun NetworkReadings(section: NetworkParamSection, modifier: Modifier = Modifier, footer: @Composable () -> Unit = {}) {
    InstrumentPlate(modifier) {
        Text(section.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 410.dp * LocalDensity.current.fontScale
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (!stacked) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf("Параметр" to .32f, "Значение" to .4f, "Обычно" to .28f).forEach { (title, weight) ->
                            Text(title, Modifier.weight(weight), style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                        }
                    }
                }
                section.rows.forEach { row ->
                    PrintedDivider()
                    val label = row.collected.mark + " " + row.name
                    val value: @Composable () -> Unit = {
                        SelectionContainer {
                            Text(
                                row.value, style = MaterialTheme.typography.bodyMedium,
                                color = when {
                                    row.unusual -> LightGuide.warning
                                    row.collected == Collected.YES -> LightGuide.ink
                                    else -> LightGuide.muted
                                }
                            )
                        }
                        if (row.unusual) {
                            Text(
                                "Отличается от обычного",
                                color = LightGuide.warning,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    if (stacked) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(label, color = LightGuide.accent, style = MaterialTheme.typography.labelMedium)
                            value()
                            if (row.usual.isNotBlank()) {
                                Text(
                                    "Обычно · " + row.usual,
                                    color = LightGuide.muted,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(label, Modifier.weight(.32f), color = LightGuide.accent, style = MaterialTheme.typography.bodySmall)
                            Column(Modifier.weight(.4f)) { value() }
                            Text(row.usual, Modifier.weight(.28f), style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                        }
                    }
                }
            }
        }
        footer()
    }
}

@Composable
private fun PathEvidenceRow(index: Int, item: PathEvidence, platform: String) {
    PrintedDivider()
    val route = item.route
    val next = route.nextHop.takeUnless { it.isBlank() || it == "::" || it == "0.0.0.0" }
    val tone = when (item.reason) {
        PathReason.PREFERRED -> receivingInk
        PathReason.DOWN -> LightGuide.warning
        PathReason.VISIBLE, PathReason.TIE -> LightGuide.accent
        else -> LightGuide.muted
    }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                item.reason.caption(), Modifier.testTag("path_reason_" + index), color = tone,
                style = MaterialTheme.typography.labelMedium
            )
            Text(item.adapter + "   ·   " + route.prefix, color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
            if (next != null) {
                Text(
                    "Следующий узел  →  " + next,
                    color = LightGuide.ink,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (route.metricsKnown && !platform.equals("Android", true)) {
                Text(
                    "Метрика пути и интерфейса  " + route.metric + " + " + route.interfaceMetric + " = " +
                        (route.metric.toLong() + route.interfaceMetric),
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
        }
    }
}

@Composable
private fun SnapshotRoutes(snapshot: NetworkSnapshot, host: String, details: Boolean, expand: (Boolean) -> Unit) {
    val report = remember(snapshot, host) { SnapshotPath.inspect(snapshot, host) }
    val baseline = snapshot.baseline
    var earlier by remember(snapshot.id, host) { mutableStateOf(false) }
    if (baseline != null) {
        InstrumentTabs(
            listOf(false, true),
            earlier,
            { if (it) "Предыдущий" else "Этот снимок" },
            {
                earlier = it
                expand(false)
            },
            options = TabOptions(tag = { "snapshot_earlier_" + it }),
        )
    }
    val source = if (earlier && baseline != null) baseline else snapshot
    val result = if (source == snapshot) report else remember(source, host) { SnapshotPath.inspect(source, host) }
    val primary = result.rows.filter { it.reason in setOf(PathReason.PREFERRED, PathReason.VISIBLE, PathReason.TIE) }
    val count = primary.size.takeIf { it > 0 } ?: 1
    val maximum = if (details) 48 else count.coerceAtMost(3)
    val time = remember(source.finishedAt) {
        SimpleDateFormat("d MMM · HH:mm:ss", Locale.forLanguageTag("ru"))
            .format(Date(source.finishedAt))
    }
    Column(
        Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp).testTag("snapshot_result")
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text(host + "   ·   " + time, color = LightGuide.muted, style = MaterialTheme.typography.labelMedium)
        Text(
            result.note,
            color = if (result.reliable) LightGuide.phosphor else LightGuide.ink,
            style = MaterialTheme.typography.bodySmall
        )
        result.rows.take(maximum).forEachIndexed { index, item ->
            PathEvidenceRow(index, item, source.platform)
        }
    }
    if (result.rows.size > count.coerceAtMost(3)) {
        InstrumentAuxKey({ expand(!details) }, Modifier.fillMaxWidth().testTag("snapshot_alternatives")) {
            Text(if (details) "Свернуть" else "Другие совпадения · " + (result.rows.size - maximum))
        }
        if (details && result.rows.size > maximum) {
            Text(
                "Показаны первые " + maximum + " из " + result.rows.size +
                    ". Остальные записи доступны в таблице.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
    }
    Text(
        "Снимок показывает настройки. Доступность узла не проверялась.",
        color = LightGuide.muted,
        style = MaterialTheme.typography.bodySmall
    )
}
