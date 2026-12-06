package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.saveable.rememberSaveable
import app.lernet.engine.policy.TunnelReachability

data class InspectorReading(val label: String, val value: String, val tone: Color = LightGuide.muted, val evidence: String? = null,
    val serverDelay: ServerDelay? = null)

data class ServerDelay(val millis: Long?)

/** A direct check of the selected endpoint. A measurement inside a tunnel has different semantics. */
sealed interface EndpointObservation {
    data object Checking : EndpointObservation
    data class Answer(val millis: Long) : EndpointObservation
    data class NoAnswer(val detail: String? = null) : EndpointObservation
}

fun pathReadings(noNetwork: Boolean, serverMs: Long?, reachability: TunnelReachability, tunnelMs: Long? = null,
    lastEndpoint: EndpointObservation? = null): List<InspectorReading> {
    val delay = serverMs ?: (lastEndpoint as? EndpointObservation.Answer)?.millis
    val network = when {
        noNetwork -> InspectorReading("Исходная сеть", "Сеть недоступна", LightGuide.warning, "Платформа сообщила о потере исходной сети.")
        delay != null -> InspectorReading("Исходная сеть", "Доступна при замере сервера", LightGuide.success,
            "Соединение с сервером измерялось через исходную сеть.")
        else -> InspectorReading("Исходная сеть", "Нет измерения")
    }
    val server = when {
        delay != null -> InspectorReading("Сервер VPN", "Ответ за $delay мс", LightGuide.success,
            if (serverMs != null) "Измерено время установки соединения до сервера в текущем сеансе."
            else "Последний прямой замер до сервера выбранного конфига.", ServerDelay(delay))
        lastEndpoint is EndpointObservation.Checking -> InspectorReading("Сервер VPN", "Проверяем сервер…", LightGuide.warning,
            "Идёт проверка выбранного конфига.", ServerDelay(null))
        lastEndpoint is EndpointObservation.NoAnswer -> InspectorReading("Сервер VPN", "Сервер не отвечает", LightGuide.problem,
            lastEndpoint.detail?.takeIf { it.isNotBlank() } ?: "При последней прямой проверке выбранного конфига ответ не получен.", ServerDelay(null))
        else -> InspectorReading("Сервер VPN", "Нет измерения", serverDelay = ServerDelay(null))
    }
    val tunnel = when (reachability) {
        TunnelReachability.UNCHECKED -> InspectorReading("Трафик через VPN", "Нет измерения")
        TunnelReachability.RETRYING -> InspectorReading("Трафик через VPN", "Повторная проверка", LightGuide.warning)
        TunnelReachability.NO_REPLY -> InspectorReading("Трафик через VPN", "Нет ответа", LightGuide.problem,
            "Контрольный запрос через выбранный выход завершился без ответа.")
        TunnelReachability.VERIFIED -> InspectorReading("Трафик через VPN", tunnelMs?.let { "Ответ за $it мс" } ?: "Ответ получен",
            LightGuide.success, "Ядро получило ответ на контрольный запрос через выбранный выход.")
    }
    return listOf(network, server, tunnel)
}

@Composable
fun InstrumentLamp(tone: Color, modifier: Modifier = Modifier) {
    val light by androidx.compose.animation.animateColorAsState(tone,
        androidx.compose.animation.core.tween(if (LocalInstrumentMotionReduced.current) 0 else 180), label = "indicator filament")
    Canvas(modifier.size(9.dp)) {
        drawCircle(LightGuide.well)
        val r = size.minDimension * .34f
        drawCircle(Brush.radialGradient(listOf(light, light.copy(alpha = .44f)), center, r), r)
        drawCircle(androidx.compose.ui.graphics.Color.White.copy(alpha = .38f), r * .19f,
            center - androidx.compose.ui.geometry.Offset(r * .27f, r * .32f))
    }
}

/** Details scroll inside the panel. Its heading and report action retain their positions. */
@Composable
fun SessionInspector(
    title: String, readings: List<InspectorReading>, onReport: (() -> Unit)?, modifier: Modifier = Modifier, onJournal: (() -> Unit)? = null,
    onTrace: (() -> Unit)? = null,
) {
    var expanded by rememberSaveable(title) { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxHeight().instrumentRail().padding(14.dp).testTag("session_inspector"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
        PrintedDivider()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(0.dp)) {
            readings.firstOrNull { it.serverDelay != null }?.let { server ->
                DelayMeter(requireNotNull(server.serverDelay).millis, server.evidence?.let {
                    { expanded = if (expanded == server.label) null else server.label }
                })
            }
            readings.forEach { reading ->
                val detail = reading.evidence
                val open = expanded == reading.label
                val inspect = if (detail == null) Modifier else Modifier.clickable(role = Role.Button) {
                    expanded = if (open) null else reading.label
                }.testTag("evidence_" + reading.label)
                Row(Modifier.fillMaxWidth().then(inspect).padding(vertical = 10.dp), verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InstrumentLamp(reading.tone, Modifier.padding(top = 5.dp))
                    Column {
                        Text(reading.label, style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
                        Text(reading.value, style = MaterialTheme.typography.bodySmall, color = LightGuide.phosphor)
                        if (open && detail != null) Text(detail, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodySmall, color = LightGuide.accent)
                    }
                }
                HorizontalDivider(color=LightGuide.outlineMuted)
            }
        }
        if (onTrace != null) InstrumentJackRow("Карта до VPN-сервера", "", "", onTrace,
            Modifier.testTag("inspector_trace"))
        if (onJournal != null) LightGuideKey("Журнал сеанса", onJournal, Modifier.fillMaxWidth().testTag("inspector_journal"))
        if (onReport != null) LightGuideKey("Открыть отчёт сети", onReport, Modifier.fillMaxWidth())
    }
}
