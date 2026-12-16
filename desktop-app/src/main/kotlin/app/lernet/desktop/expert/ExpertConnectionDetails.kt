@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.FlowStatus
import app.lernet.ui.controls.FlowDetailTabs
import app.lernet.ui.controls.FlowDetailsLimit
import app.lernet.ui.controls.FlowInspectionPanel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.recordedEndpoint
import app.lernet.ui.controls.rememberFlowClock

@Composable
internal fun ExpertConnectionDetails(
    flow: ExpertConnection,
    state: ExpertUiState,
    close: () -> Unit,
    simulate: (() -> Unit)?,
    showPath: (() -> Unit)?,
    openTransfers: Boolean,
) {
    var content by rememberSaveable(flow.identity, flow.id) { mutableStateOf(openTransfers) }
    val now = rememberFlowClock(flow.active == true, flow.observedAtMs)
    val status = FlowStatus.read(flow.active, flow.state, flow.errorReason, flow.observedAtMs, now)
    RouteEditorModal(
        "Соединение",
        close,
        RouteCommit(close, canSave = true, saveText = "Закрыть"),
        showCancel = false,
    ) {
        FlowDetailTabs(content) { content = it }
        if (flow.detailsLimited) FlowDetailsLimit()
        if (content) {
            key(flow.identity, flow.id) {
                FlowInspectionPanel(
                    flow.inspection, flow.network,
                    flow.sniffedProtocol, flow.active, FlowStatus.fresh(flow.observedAtMs, now), flow.detailsLimited
                )
            }
        } else {
            FlowTimeline(flow, status.title, now)
            Reading("Решение", flow.decision.ifBlank { "Не передано" })
            Reading("Версия схемы", flow.policyRevision?.toString() ?: "Не передана")
            if (flow.protected) Text("На этом пути действует защищённое правило.")
            Reading(
                "Выход LerNET",
                flow.exitId?.let { id -> state.exits.firstOrNull { it.id == id }?.name ?: id }
                    ?: "Отдельный выход не указан"
            )
            Text(flow.explanation, color = ExpertColors.muted, fontSize = 13.sp)
            if (simulate != null && showPath != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InstrumentKey(onClick = simulate) { Text("В симулятор") }
                    InstrumentAuxKey(onClick = showPath) { Text("Показать путь") }
                }
            }
        }
    }
}

@Composable
private fun Reading(label: String, value: String) {
    Column(Modifier.fillMaxWidth().widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = ExpertColors.muted, fontSize = 12.sp)
        Text(value, fontSize = 14.sp)
    }
}

@Composable
private fun Endpoints(flow: ExpertConnection) {
    Reading("Программа", flow.application)
    flow.processPath?.takeIf { it.isNotBlank() && it != flow.application }?.let { Reading("Файл", it) }
    Reading("Назначение", recordedEndpoint(flow.destination, flow.destinationPort))
    flow.errorReason?.let {
        ExpertMessage(
            "Причина отказа",
            "${flow.errorStage?.let { stage -> flowStageMeaning(stage) + ": " }.orEmpty()}" +
                "${flowErrorMeaning(it)} ($it)",
            error = true
        )
    }
    Reading("Домен", flow.domain ?: "Не передан. LerNET не расшифровывает HTTPS")
    Reading("Адрес / порт", flow.destinationIp?.let { "$it · порт ${flow.destinationPort ?: "неизвестен"}" } ?: "Не переданы")
    Reading("Источник", flow.sourceIp?.let { "$it · порт ${flow.sourcePort ?: "неизвестен"}" } ?: "Не передан")
    Reading(
        "Транспорт / распознанный протокол",
        "${flow.network ?: flow.protocol.ifBlank { "Неизвестен" }} / ${flow.sniffedProtocol ?: "не определён"}"
    )
}

@Composable
private fun FlowTimeline(flow: ExpertConnection, status: String, now: Long) {
    Endpoints(flow)
    Reading("Состояние", status)
    Reading("Длительность", flowDuration(flow, now))
    flowTimestamp(flow.startedAtMs)?.let { Reading("Начало", it) }
    flowTimestamp(flow.lastUpdateAtMs)?.let { Reading("Изменение ядра", it) }
    flowTimestamp(flow.closedAtMs)?.let { Reading("Закрыто", it) }
    flowTimestamp(flow.observedAtMs)?.let { Reading("Снимок", it) }
    flow.closeReason?.let {
        Reading(
            "Завершение",
            when (it) {
                "finished" -> "Соединение завершено"
                "idle_timeout" -> "Истёк срок ожидания активности"
                "reset" -> "Соединение сброшено"
                else -> it
            }
        )
    }
    Reading("Передано", ExpertWords.volume(flow.uploadedBytes, flow.downloadedBytes, flow.countersKnown))
}
