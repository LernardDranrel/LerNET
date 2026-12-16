package app.lernet.ui.network

import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SourceState

/** Sections built from one network read. Availability and partial reads are shared across the report. */
internal class AndroidNetworkSources(
    private val records: List<AndroidNetworkRecord>,
    private val failure: Throwable?,
    private val started: Long,
) {
    private val state = when {
        failure is SecurityException -> SourceState.ACCESS_DENIED
        failure != null -> SourceState.ERROR
        records.isEmpty() -> SourceState.EMPTY
        else -> SourceState.AVAILABLE
    }
    private val linksComplete = failure == null && records.all { it.propertiesAvailable }
    private val capsComplete = failure == null && records.all { it.capabilitiesAvailable }

    fun adapters() = ObservationSource(
        "adapters", "Сети и интерфейсы",
        "Сети, которые Android разрешает видеть LerNET. Это не полный список устройства.", state,
        records.map { r ->
            EvidenceRow(
                r.id, r.name,
                linkedMapOf(
                    "Подключение" to r.transports.joinToString(" · ").ifBlank { "Тип не передан или пока не распознан" },
                    "Путь приложений" to if (r.active) "Сеть по умолчанию для LerNET" else "Дополнительная видимая сеть",
                    "Адреса устройства" to r.addresses.joinToString().ifBlank { "Не переданы системой" },
                    "MTU" to if (r.mtu > 0) "${r.mtu} байт" else "Не передан",
                    "Системная проверка интернета" to
                        if (!r.capabilitiesAvailable) {
                            "Свойства недоступны"
                        } else if (r.validated) {
                            "Android подтвердил доступ"
                        } else {
                            "Android не подтвердил доступ"
                        },
                    "Доступ к данным" to if (r.propertiesAvailable && r.capabilitiesAvailable) {
                        "Свойства получены"
                    } else {
                        "Часть свойств недоступна"
                    },
                )
            )
        },
        detail = failure?.let {
            if (it is SecurityException) {
                "Android запретил чтение сведений сети"
            } else {
                "Не удалось прочитать согласованный снимок; обновите данные"
            }
        }.orEmpty(),
        capturedAt = started, complete = linksComplete && capsComplete
    )

    fun routes() = ObservationSource(
        "routes", "Маршруты", "Пути из LinkProperties. Android не раскрывает полную таблицу и метрики ОС.", state,
        records.flatMap { r ->
            r.routes.distinct().map { route ->
                val id = "${r.id}|${route.prefix}|${route.gateway}|${route.type ?: "unknown"}"
                EvidenceRow(
                    id, route.prefix,
                    mapOf(
                        "Следующий узел" to route.gateway,
                        "Интерфейс" to r.name,
                        "Семейство" to if (':' in route.prefix) "IPv6" else "IPv4",
                        "Действие" to route.action,
                    )
                )
            }
        },
        capturedAt = started, complete = linksComplete
    )

    fun dns() = ObservationSource(
        "dns", "DNS и прокси", "Настройки адресов сайтов для каждой видимой сети. PAC-файлы не загружаются.", state,
        records.map { r ->
            EvidenceRow(
                r.id, r.name,
                linkedMapOf(
                    "DNS" to r.dns.joinToString().ifBlank { "Не переданы системой" },
                    "Частный DNS" to r.privateDns, "Прокси" to r.proxy
                )
            )
        },
        capturedAt = started, complete = linksComplete
    )

    fun vpn() = ObservationSource(
        "vpn", "VPN", "Видимый VPN-адаптер не раскрывает настройки чужого приложения.",
        if (failure != null) {
            state
        } else if (records.none { it.vpn }) {
            SourceState.EMPTY
        } else {
            SourceState.AVAILABLE
        },
        records.filter { it.vpn }.map { r ->
            EvidenceRow(
                r.id, r.name,
                mapOf(
                    "Владелец" to if (r.ownerIsSelf) "LerNET · UID совпадает с приложением" else "Android не раскрыл владельца",
                    "Протокол" to "Не передан Android",
                    "Путь" to if (r.active) "По умолчанию для LerNET" else "Видимая дополнительная сеть"
                )
            )
        },
        capturedAt = started, complete = capsComplete
    )

    fun limits() = ObservationSource(
        "platform-limits", "Границы наблюдения",
        "Обычное приложение Android видит свою область сети. Права root не требуются.", SourceState.UNSUPPORTED,
        detail = "Чужие процессы, фильтры ОС, полная таблица маршрутов и внутренние настройки другого VPN скрыты Android. " +
            "Отсутствие VPN в этом снимке не доказывает, что на устройстве его нет.",
        capturedAt = started
    )
}
