package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.HopNetworkDetails
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.routes.TraceReplyParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TRACE_SAMPLE_HINT =
    "Второй узел не ответил, а третий доступен. Звёздочки сами по себе не доказывают обрыв пути. " +
        "Время указано от начала трассы."

internal enum class TraceOrigin(val label: String) {
    DEVICE("До VPN"),
    SERVER("От выхода VPN"),
}

/** The map and its local readings appear together, so a late lookup cannot move the controls under a finger. */
internal data class ImportedTrace(
    val hops: List<RouteMapHop> = emptyList(),
    val details: Map<Int, HopNetworkDetails> = emptyMap(),
)

/** Only the parsed result survives returning from the journal. Raw clipboard text stays in the open form. */
class TraceWorkspace {
    internal var origin by mutableStateOf(TraceOrigin.DEVICE)
    internal var imported by mutableStateOf(ImportedTrace())
        private set
    internal var revision by mutableIntStateOf(0)
        private set

    internal fun replace(trace: ImportedTrace) {
        imported = trace
        revision++
    }
}

@Composable
fun TraceSurface(
    onBack: () -> Unit,
    onJournal: () -> Unit,
    workspace: TraceWorkspace = remember { TraceWorkspace() },
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("trace_workspace"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val selector: @Composable (Modifier) -> Unit = { modifier ->
                InstrumentTabs(
                    TraceOrigin.entries, workspace.origin, { it.label }, { workspace.origin = it }, modifier,
                    tag = { "trace_origin_${it.name.lowercase()}" }
                )
            }
            val beside = maxWidth >= 64.dp + 343.dp * fontScale
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    InstrumentIconKey(onBack, Modifier.size(48.dp).testTag("trace_back")) {
                        KeyIcon(KeyGlyph.Next, Modifier.rotate(180f), description = "Назад")
                    }
                    InstrumentHeading("Трасса", modifier = Modifier.weight(1f))
                    if (beside) selector(Modifier.width(232.dp * fontScale))
                }
                if (!beside) selector(Modifier.fillMaxWidth())
            }
        }
        when (workspace.origin) {
            TraceOrigin.DEVICE -> content()
            TraceOrigin.SERVER -> ServerTrace(workspace.imported, workspace.revision, onJournal, workspace::replace)
        }
    }
}

private fun TraceReplyParser.Problem.message() = when (this) {
    TraceReplyParser.Problem.TOO_LARGE -> "Вставьте одну трассу до 128 тысяч символов, по одному узлу на строку."
    TraceReplyParser.Problem.MORE_THAN_ONE -> "Номера переходов повторяются или идут в обратном порядке. Вставьте одну трассу по порядку."
    TraceReplyParser.Problem.EMPTY -> "Переходы не найдены. Проверьте, чтобы в тексте были номера строк и адреса или звёздочки."
}

@Composable
private fun ServerTrace(trace: ImportedTrace, revision: Int, onJournal: () -> Unit, loaded: (ImportedTrace) -> Unit) {
    val hops = trace.hops
    var importing by remember { mutableStateOf(false) }
    var guide by rememberSaveable { mutableStateOf(false) }
    val commands = listOf(
        InstrumentAction(if (hops.isEmpty()) "Вставить трассу" else "Заменить трассу", { importing = true }, tag = "trace_import"),
        InstrumentAction("Журнал трафика", onJournal, tag = "trace_exit_journal"),
    )
    if (hops.isEmpty()) {
        InstrumentPlate(fasteners = true, modifier = Modifier.testTag("trace_exit_observations")) {
            Text("Импорт трассы", style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
            Text(
                "Вставьте результат traceroute или tracert, выполненного на VPN-сервере.",
                style = MaterialTheme.typography.bodyMedium, color = LightGuide.muted
            )
            InstrumentActions(commands)
            InstrumentJackRow(
                "Как читать трассу", "Номер перехода, адрес и время ответа", if (guide) "Свернуть" else "Пример",
                { guide = !guide }, Modifier.testTag("trace_guide")
            )
            if (guide) {
                Column(
                    Modifier.fillMaxWidth().phosphorDisplay().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("ПРИМЕР", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                    for ((number, address, delay) in listOf(
                        Triple("1", "192.0.2.1", "2 мс"),
                        Triple("2", "∗   ∗   ∗", "—"), Triple("3", "192.0.2.42", "18 мс")
                    )) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(number, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                            Text(
                                address, Modifier.weight(1f), color = LightGuide.phosphor,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(delay, style = MaterialTheme.typography.bodySmall, color = LightGuide.ink)
                        }
                    }
                }
                Text(
                    TRACE_SAMPLE_HINT,
                    style = MaterialTheme.typography.bodyMedium, color = LightGuide.muted
                )
            }
        }
    } else {
        val addresses = hops.count { it.ip != null }
        Text(
            "Переходов · " + hops.size + "     С адресом · " + addresses + "     Без ответа · " + (hops.size - addresses),
            Modifier.testTag("trace_hops_summary"), style = MaterialTheme.typography.labelLarge, color = LightGuide.phosphor
        )
        val missing = hops.zipWithNext().sumOf { (a, b) -> (b.number - a.number - 1).coerceAtLeast(0) }
        if (missing > 0) {
            Text(
                "Пропущено строк между узлами · $missing. Ответы на этих участках неизвестны.",
                Modifier.testTag("trace_missing_lines"), style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
            )
        }
        key(revision) {
            RouteWorldMap(hops, target = "Трасса с сервера", origin = "Из вставленной трассы", details = trace.details)
        }
        InstrumentActions(commands)
        InstrumentAuxKey({ loaded(ImportedTrace()) }, Modifier.testTag("trace_clear")) { Text("Убрать с карты") }
    }
    if (importing) {
        TraceImport({ importing = false }) {
            loaded(it)
            importing = false
        }
    }
}

@Composable
private fun TraceImport(close: () -> Unit, loaded: (ImportedTrace) -> Unit) {
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val geo = localInstrumentGeoIp()
    val directory = localInstrumentAsn()
    var rejected by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(submitted) {
        val raw = submitted ?: return@LaunchedEffect
        val (issue, hops) = withContext(Dispatchers.IO) {
            val document = TraceReplyParser.document(raw)
            document.problem to document.rows.map { reply ->
                RouteMapHop(
                    reply.hop,
                    reply.address,
                    reply.address?.let { runCatching { geo.country(it) }.getOrNull() },
                    reply.millis,
                    measurements = document.measurements[reply.hop].orEmpty()
                )
            }
        }
        if (issue == null) {
            val networks = localNetworks(directory, hops.mapNotNull { it.ip })
            val details = hops.mapNotNull { hop -> hop.ip?.let(networks::get)?.let { hop.number to it } }.toMap()
            loaded(ImportedTrace(hops, details))
        } else {
            problem = issue.message()
            submitted = null
        }
    }
    InstrumentDialog(onDismissRequest = close, title = { Text("Результат трассировки") }, scroll = rememberScrollState(), text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            problem?.let {
                Text(
                    it, Modifier.testTag("trace_import_problem"), color = LightGuide.problem,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            InstrumentField(
                text, { input ->
                    if (input.length > TraceReplyParser.MAX_CAPTURE) {
                        problem = TraceReplyParser.Problem.TOO_LARGE.message()
                        rejected = true
                    } else {
                        rejected = false
                        text = input
                        problem = null
                    }
                }, Modifier.fillMaxWidth().testTag("trace_import_text"), readOnly = submitted != null,
                label = { Text("Вывод traceroute или tracert") }, minLines = 4, maxLines = 9
            )
        }
    }, confirmButton = {
        InstrumentCommand(
            { submitted = text }, Modifier.testTag("trace_import_confirm"),
            enabled = text.isNotBlank() && !rejected && submitted == null
        ) { Text(if (submitted == null) "Открыть карту" else "Читаем трассу…") }
    }, dismissButton = { InstrumentAuxKey(close) { Text("Отмена") } })
}
