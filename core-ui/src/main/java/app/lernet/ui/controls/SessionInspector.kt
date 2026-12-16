package app.lernet.ui.controls

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.text.HomeWords

data class InspectorReading(
    val label: String,
    val value: String,
    val tone: Color = LightGuide.muted,
    val evidence: String? = null,
    val serverDelay: ServerDelay? = null,
    val open: (() -> Unit)? = null
)

data class ServerDelay(val millis: Long?)

/** A direct check of the selected endpoint. A measurement inside a tunnel has different semantics. */
sealed interface EndpointObservation {
    data object Checking : EndpointObservation
    data class Answer(val millis: Long) : EndpointObservation
    data class NoAnswer(val detail: String? = null) : EndpointObservation
}

fun pathReadings(
    noNetwork: Boolean,
    serverMs: Long?,
    reachability: TunnelReachability,
    tunnelMs: Long? = null,
    lastEndpoint: EndpointObservation? = null,
    proxyMode: Boolean = false
): List<InspectorReading> {
    val delay = serverMs ?: (lastEndpoint as? EndpointObservation.Answer)?.millis
    val network = when {
        noNetwork -> InspectorReading("Исходная сеть", "Сеть недоступна", LightGuide.warning, "Платформа сообщила о потере исходной сети.")
        delay != null -> InspectorReading(
            "Исходная сеть", "Доступна при замере сервера", LightGuide.success,
            "Соединение с сервером измерялось через исходную сеть."
        )
        else -> InspectorReading("Исходная сеть", "Нет измерения")
    }
    val serverLabel = if (proxyMode) "Сервер выхода" else "Сервер VPN"
    val trafficLabel = if (proxyMode) "Трафик через прокси" else "Трафик через VPN"
    if (noNetwork) {
        val waiting = HomeWords.WAIT_NETWORK
        return listOf(
            network, InspectorReading(serverLabel, waiting, serverDelay = ServerDelay(null)),
            InspectorReading(trafficLabel, waiting)
        )
    }
    val server = when {
        delay != null -> InspectorReading(
            serverLabel, "Ответ за $delay мс", LightGuide.success,
            if (serverMs != null) {
                "Измерено время установки соединения до сервера в текущем сеансе."
            } else {
                "Последний прямой замер до сервера выбранного конфига."
            },
            ServerDelay(delay)
        )
        lastEndpoint is EndpointObservation.Checking -> InspectorReading(
            serverLabel, "Проверяем сервер…", LightGuide.warning,
            "Идёт проверка выбранного конфига.", ServerDelay(null)
        )
        lastEndpoint is EndpointObservation.NoAnswer -> InspectorReading(
            serverLabel, "Сервер не отвечает", LightGuide.problem,
            lastEndpoint.detail?.takeIf { it.isNotBlank() } ?: "При последней прямой проверке выбранного конфига ответ не получен.",
            ServerDelay(null)
        )
        else -> InspectorReading(serverLabel, "Нет измерения", serverDelay = ServerDelay(null))
    }
    val tunnel = when (reachability) {
        TunnelReachability.UNCHECKED -> InspectorReading(trafficLabel, "Нет измерения")
        TunnelReachability.RETRYING -> InspectorReading(trafficLabel, "Повторная проверка", LightGuide.warning)
        TunnelReachability.NO_REPLY -> InspectorReading(
            trafficLabel, "Нет ответа", LightGuide.problem,
            "Контрольный запрос через выбранный выход завершился без ответа."
        )
        TunnelReachability.VERIFIED -> InspectorReading(
            trafficLabel, tunnelMs?.let { "Ответ за $it мс" } ?: "Ответ получен",
            LightGuide.success, "Ядро получило ответ на контрольный запрос через выбранный выход."
        )
    }
    return listOf(network, server, tunnel)
}

@Composable
fun InstrumentLamp(tone: Color, modifier: Modifier = Modifier) {
    val light by animateColorAsState(
        tone,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 180), label = "indicator filament"
    )
    Canvas(modifier.size(9.dp)) {
        drawCircle(LightGuide.well)
        val r = size.minDimension * .34f
        drawCircle(Brush.radialGradient(listOf(light, light.copy(alpha = .44f)), center, r), r)
        drawCircle(
            Color.White.copy(alpha = .38f), r * .19f,
            center - Offset(r * .27f, r * .32f)
        )
    }
}

/** Details scroll inside the panel. Its heading and report action retain their positions. */
@Composable
fun SessionInspector(
    title: String,
    readings: List<InspectorReading>,
    onReport: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onJournal: (() -> Unit)? = null,
    onTrace: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
) {
    var expanded by rememberSaveable(title) { mutableStateOf<String?>(null) }
    val actions: @Composable () -> Unit = {
        if (onTrace != null) {
            InstrumentJackRow(
                "Карта до сервера", "", "", onTrace,
                Modifier.testTag("inspector_trace")
            )
        }
        if (onJournal != null) LightGuideKey("Журнал сеанса", onJournal, Modifier.fillMaxWidth().testTag("inspector_journal"))
        if (onReport != null) LightGuideKey("Открыть отчёт сети", onReport, Modifier.fillMaxWidth())
    }
    BoxWithConstraints(modifier.fillMaxHeight().instrumentRail().padding(14.dp).testTag("session_inspector")) {
        val scrollActions = maxHeight < 410.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
                if (onClose != null) {
                    InstrumentIconKey(onClose, Modifier.size(44.dp).testTag("inspector_close")) {
                        KeyIcon(KeyGlyph.Close, Modifier.size(18.dp), description = "Закрыть сведения о сеансе")
                    }
                }
            }
            PrintedDivider()
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                readings.firstOrNull { it.serverDelay != null }?.let { server ->
                    DelayMeter(
                        requireNotNull(server.serverDelay).millis,
                        server.evidence?.let {
                            { expanded = if (expanded == server.label) null else server.label }
                        }
                    )
                }
                readings.forEach { reading ->
                    val detail = reading.evidence
                    val open = expanded == reading.label
                    val inspect = when {
                        reading.open != null -> Modifier.clickable(
                            role = Role.Button,
                            onClickLabel = "Открыть " + reading.label, onClick = reading.open
                        ).testTag("inspect_" + reading.label)
                        detail != null -> Modifier.clickable(
                            role = Role.Button,
                            onClickLabel = if (open) "Свернуть" else "Подробнее"
                        ) {
                            expanded = if (open) null else reading.label
                        }.semantics { stateDescription = if (open) "Развёрнуто" else "Свёрнуто" }
                            .testTag("evidence_" + reading.label)
                        else -> Modifier
                    }
                    Row(
                        Modifier.fillMaxWidth().then(inspect).padding(vertical = 10.dp), verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        InstrumentLamp(reading.tone, Modifier.padding(top = 5.dp))
                        Column(Modifier.weight(1f)) {
                            Text(reading.label, style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
                            Text(reading.value, style = MaterialTheme.typography.bodySmall, color = LightGuide.phosphor)
                            if (open && detail != null) {
                                Text(
                                    detail,
                                    Modifier.padding(top = 5.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LightGuide.accent
                                )
                            }
                        }
                        if (reading.open != null || detail != null) {
                            Text(
                                when {
                                    reading.open != null -> "›"
                                    open -> "−"
                                    else -> "+"
                                },
                                color = LightGuide.muted, style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                    HorizontalDivider(color = LightGuide.outlineMuted)
                }
                if (scrollActions) {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) { actions() }
                }
            }
            if (!scrollActions) actions()
        }
    }
}
