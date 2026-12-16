package app.lernet.desktop.expert

import app.lernet.engine.policy.FlowCounters
import app.lernet.engine.policy.FlowTrafficRate
import app.lernet.engine.policy.FlowTrafficSampler
import app.lernet.engine.text.FlowStatus
import java.text.DateFormat
import java.util.Date

internal typealias FlowRate = FlowTrafficRate

/** Sample only confirmed counter snapshots; the UI clock does not create bandwidth evidence. */
internal class FlowRateSampler {
    private val sampler = FlowTrafficSampler()

    fun update(flows: List<ExpertConnection>): Map<String, FlowRate> = sampler.update(
        flows.filter { it.active == true && it.countersKnown }.map {
            FlowCounters(it.id, it.startedAtMs, it.observedAtMs, it.uploadedBytes, it.downloadedBytes)
        }
    )
}

internal fun isLongLivedFlow(flow: ExpertConnection, nowMs: Long): Boolean =
    FlowStatus.longLived(flow.startedAtMs, flow.active, flow.observedAtMs, nowMs)

internal fun freshFlowRate(flow: ExpertConnection, rate: FlowRate?, nowMs: Long): FlowRate? {
    if (flow.active != true || !flow.countersKnown) return null
    return rate?.takeIf { FlowStatus.fresh(flow.observedAtMs, nowMs) }
}

internal fun flowDuration(flow: ExpertConnection, nowMs: Long): String {
    val elapsed = FlowStatus.elapsedMs(flow.startedAtMs, flow.active, flow.observedAtMs, flow.closedAtMs, nowMs)
        ?: return "Длительность неизвестна"
    val seconds = elapsed / 1_000
    return when {
        seconds < 60 -> "$seconds с"
        seconds < 3600 -> "${seconds / 60} мин ${seconds % 60} с"
        else -> "${seconds / 3600} ч ${seconds / 60 % 60} мин"
    }
}

internal fun flowTimestamp(atMs: Long?): String? = atMs?.takeIf { it > 0 }?.let {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        .format(Date(it))
}

internal fun flowErrorMeaning(code: String): String = flowErrors[code] ?: "Причина не определена"

private val flowErrors = mapOf(
    "timeout" to "За отведённое время ответ не получен",
    "name_not_found" to "DNS сообщил, что такого имени нет",
    "resolution_failed" to "Не удалось получить адрес назначения через DNS",
    "network_error" to "Сетевая операция завершилась ошибкой",
    "system_route_unavailable" to "Windows не нашла прямой путь к этому адресу вне нашего туннеля",
    "system_route_ipv4_unavailable" to "Вне туннеля нет доступного маршрута IPv4 к этому адресу",
    "system_route_ipv6_unavailable" to "Вне туннеля нет доступного маршрута IPv6 к этому адресу. IPv6 через VPN проверяется отдельно",
    "system_route_manager_unavailable" to "Система сейчас не даёт управлять маршрутами",
    "system_route_snapshot_failed" to "Не удалось прочитать актуальную таблицу маршрутов Windows",
    "system_route_bind_failed" to "Windows не разрешила привязать соединение к выбранному адаптеру",
    "ingress_not_ready" to "Туннель ещё не подтвердил готовность своего адаптера",
    "ingress_ready_timeout" to "Туннель не подтвердил готовность маршрутизации за отведённое время",
    "system_route_destination_invalid" to "Адрес не подходит для выбора системного маршрута",
    "system_route_changed" to "Системный путь изменился во время подключения",
    "interface_binding_invalid" to "В настройках выхода некорректно указан адаптер",
    "interface_binding_unavailable" to "Нужный адаптер сейчас недоступен",
    "interface_binding_identity_changed" to "Адаптер больше не соответствует сохранённой привязке",
    "interface_binding_owned_ingress" to "Выход указывает на собственный туннель LerNET. Это создало бы петлю",
)

internal fun flowStageMeaning(stage: String): String = when (stage) {
    "dns" -> "Разрешение имени"
    "route" -> "Выбор пути"
    "dial" -> "Установка соединения"
    "transfer" -> "Передача данных"
    else -> "Сетевое соединение"
}
