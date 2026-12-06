package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.routes.TraceReplyParser

private enum class TraceOrigin(val label: String) {
    DEVICE("До VPN"),
    SERVER("От выхода VPN"),
}

@Composable
fun TraceSurface(onBack: () -> Unit, onJournal: () -> Unit, content: @Composable () -> Unit) {
    var origin by rememberSaveable { mutableStateOf(TraceOrigin.DEVICE) }
    var remoteRoute by remember { mutableStateOf(emptyList<RouteMapHop>()) }
    var revision by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth().testTag("trace_workspace"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InstrumentAuxKey(onBack, Modifier.testTag("trace_back")) { Text("Назад") }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val selector: @Composable (Modifier) -> Unit = { modifier ->
                InstrumentTabs(TraceOrigin.entries, origin, { it.label }, { origin = it }, modifier,
                    tag = { "trace_origin_${it.name.lowercase()}" })
            }
            if (maxWidth >= 343.dp * fontScale) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InstrumentHeading("Трасса", modifier = Modifier.weight(1f))
                    selector(Modifier.width(232.dp * fontScale))
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InstrumentHeading("Трасса")
                selector(Modifier)
            }
        }
        when (origin) {
            TraceOrigin.DEVICE -> content()
            TraceOrigin.SERVER -> ServerTrace(remoteRoute, revision, onJournal) {
                remoteRoute = it
                revision++
            }
        }
    }
}

@Composable
private fun ServerTrace(hops: List<RouteMapHop>, revision: Int, onJournal: () -> Unit, loaded: (List<RouteMapHop>) -> Unit) {
    var importing by remember { mutableStateOf(false) }
    val commands = listOf(
        InstrumentAction(if (hops.isEmpty()) "Вставить трассу" else "Заменить трассу", { importing = true }, tag = "trace_import"),
        InstrumentAction("Журнал трафика", onJournal, tag = "trace_exit_journal"),
    )
    if (hops.isEmpty()) {
        InstrumentPlate(fasteners = true, modifier = Modifier.testTag("trace_exit_observations")) {
            Text("Импорт трассы", style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
            Text("Вставьте результат traceroute или tracert, выполненного на VPN-сервере.",
                style = MaterialTheme.typography.bodyMedium, color = LightGuide.muted)
            InstrumentActions(commands)
        }
    } else {
        key(revision) { RouteWorldMap(hops, target = "Трасса с сервера", origin = "Измерение на выходе VPN") }
        InstrumentActions(commands)
    }
    if (importing) {
        var text by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf<String?>(null) }
        val geo = localInstrumentGeoIp()
        val close = { importing = false }
        InstrumentDialog(onDismissRequest = close, title = { Text("Результат трассировки") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                InstrumentField(text, { text = it; problem = null }, Modifier.fillMaxWidth().testTag("trace_import_text"),
                    label = { Text("Вывод traceroute или tracert") }, minLines = 4, maxLines = 9)
                problem?.let { Text(it, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall) }
            }
        }, confirmButton = {
            InstrumentCommand({
                if (text.length > 131_072) {
                    problem = "Скопируйте одну трассу целиком, до 128 тысяч символов."
                    return@InstrumentCommand
                }
                val parsed = TraceReplyParser.read(text)
                if (parsed.isEmpty()) {
                    problem = "Переходы не найдены. Проверьте, чтобы в тексте были номера строк и адреса или звёздочки."
                } else {
                    loaded(parsed.map { reply ->
                        RouteMapHop(reply.hop, reply.address, reply.address?.let { runCatching { geo.country(it) }.getOrNull() }, reply.millis)
                    })
                    close()
                }
            }, Modifier.testTag("trace_import_confirm"), enabled = text.isNotBlank()) { Text("Открыть карту") }
        }, dismissButton = { InstrumentAuxKey(close) { Text("Отмена") } })
    }
}
