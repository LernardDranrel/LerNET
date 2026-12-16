package app.lernet.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.key
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.SourceState
import app.lernet.engine.text.NetworkWords
import app.lernet.ui.controls.ReportPage
import java.util.Locale

internal class ReportNavigation {
    var page by mutableStateOf(ObservationPage.OVERVIEW)
    var query by mutableStateOf("")
    var findingFilter by mutableStateOf<FindingKind?>(null)
}

internal class ReportFocus(val navigation: ReportNavigation) {
    var adapterId by mutableStateOf<String?>(null)
    var copyError by mutableStateOf(false)
    var linkedSource by mutableStateOf<String?>(null)
    var fromOverview by mutableStateOf<String?>(null)
        private set

    fun openSource(id: String) {
        fromOverview = navigation.query
        navigation.page = ObservationPage.entries.firstOrNull {
            it != ObservationPage.OVERVIEW && it != ObservationPage.ALL && sourceMatches(it, id)
        } ?: ObservationPage.ALL
        linkedSource = id
        navigation.query = ""
    }

    fun selectPage(next: ObservationPage) {
        backToSection()
        navigation.query = ""
        navigation.page = next
    }

    fun backToSection() {
        linkedSource = null
        fromOverview = null
    }
}

internal enum class ObservationPage(val title: String, val mark: String, val help: String) {
    OVERVIEW(NetworkWords.OVERVIEW, "◎", NetworkWords.OVERVIEW_HELP),
    ADAPTERS(NetworkWords.ADAPTERS, "▤", NetworkWords.ADAPTERS_HELP),
    APPS(NetworkWords.APPS, "◈", NetworkWords.APPS_HELP),
    ROUTES(NetworkWords.ROUTES, "⑂", NetworkWords.ROUTES_HELP),
    DNS(NetworkWords.DNS, "◇", NetworkWords.DNS_HELP),
    FILTERS(NetworkWords.FILTERS, "▧", NetworkWords.FILTERS_HELP),
    SYSTEM(NetworkWords.SYSTEM, "⌘", NetworkWords.SYSTEM_HELP),
    EVENTS(NetworkWords.EVENTS, "≋", NetworkWords.EVENTS_HELP),
    CHANGES(NetworkWords.CHANGES, "⇄", NetworkWords.CHANGES_HELP),
    ALL(NetworkWords.ALL, "⋮", NetworkWords.ALL_HELP),
}

internal val reportPages = mapOf(
    "Выводы" to listOf(ObservationPage.OVERVIEW),
    "Путь" to listOf(ObservationPage.ADAPTERS, ObservationPage.ROUTES, ObservationPage.DNS, ObservationPage.FILTERS),
    "Устройство" to listOf(ObservationPage.APPS, ObservationPage.SYSTEM, ObservationPage.EVENTS),
    "История" to listOf(ObservationPage.CHANGES, ObservationPage.ALL),
).flatMap { (section, pages) -> pages.map { ReportPage(it.name, it.title, section) } }

internal fun sourceMatches(page: ObservationPage, id: String): Boolean {
    val key = id.lowercase(Locale.ROOT)
    fun mentions(vararg parts: String) = parts.any { key.contains(it) }
    return when (page) {
        ObservationPage.OVERVIEW, ObservationPage.ALL -> true
        ObservationPage.ADAPTERS -> key in setOf("adapters", "addresses", "interfaces", "network-profiles")
        ObservationPage.APPS -> mentions("process", "apps", "vpn", "listener", "connection", "service") ||
            key in setOf("udp-endpoints", "lernet-context")
        ObservationPage.ROUTES -> key.contains("route")
        ObservationPage.DNS -> mentions("dns", "proxy", "hosts", "nrpt")
        ObservationPage.FILTERS -> mentions("firewall", "wfp", "filter")
        ObservationPage.SYSTEM -> key in setOf(
            "bindings", "drivers", "adapter-properties", "adapter-counters", "neighbors", "compartments", "ipsec",
            "nat", "nat-mappings", "hyperv-switch", "winsock", "wlan"
        ) ||
            key.contains("system")
        ObservationPage.EVENTS -> mentions("event", "trace")
        ObservationPage.CHANGES -> false
    }
}

internal fun pageReadingPlan(page: ObservationPage): List<String> = when (page) {
    ObservationPage.ADAPTERS -> listOf(
        "Найдите Wi-Fi, кабель или туннель, который должен обслуживать ваш запрос.",
        "Сопоставьте состояние и адреса с маршрутом нужного ресурса.",
        "Виртуальный интерфейс и WAN Miniport сами по себе не означают подключённый VPN."
    )
    ObservationPage.APPS -> listOf(
        "Начните с нужной программы и её пути EXE.",
        "Сопоставьте PID с родителем, службой, портами и соединениями.",
        "Установленный профиль, запущенная служба и работающий туннель — разные факты."
    )
    ObservationPage.ROUTES -> listOf(
        "Введите IP проблемного ресурса в расчёт пути.",
        "Посмотрите найденный адаптер, префикс и следующий узел; служебные маршруты смотрите отдельно от интернет-пути.",
        "Расчёт по таблице не подтверждает ответ сервера и не учитывает собственный прокси приложения."
    )
    ObservationPage.DNS -> listOf(
        "Если имя не открывается, проверьте DNS используемого интерфейса.",
        "Если приложения ведут себя по-разному, сравните пользовательский прокси, WinHTTP и окружение.",
        "Локальный прокси должен иметь работающий порт; внутреннему DNS нужен доступный путь."
    )
    ObservationPage.FILTERS -> listOf(
        "Начните с категории сети и действия брандмауэра по умолчанию.",
        "Для правила сопоставьте программу, направление, адреса, порты и протокол одновременно.",
        "Подтверждение блокировки ищите в событии нужного процесса в момент сбоя; отсутствие в выборке не означает отсутствие фильтра."
    )
    ObservationPage.SYSTEM -> listOf(
        "Исследуйте компоненты, связанные с используемым адаптером.",
        "Сравните драйверы, привязки и счётчики до и после сбоя.",
        "Отсутствие необязательного Hyper-V/NAT и наличие штатных компонентов — не повод менять настройки."
    )
    ObservationPage.EVENTS -> listOf(
        "Сопоставьте время события со временем проблемы.",
        "Ищите нужную программу и адрес, затем сопоставьте номер фильтра с WFP.",
        "Если журнал не прочитан или отключён, отсутствие событий не доказывает исправность соединения."
    )
    else -> listOf(
        "Начните с наблюдения, относящегося к вашему сбою.",
        "Раскройте источник: рядом с каждой записью есть объяснение, поля и их смысл.",
        "Сравнивайте два снимка. Факт изменения не устанавливает виновника и не подтверждает работу сети."
    )
}

internal fun sourceStateLabel(state: SourceState): String = when (state) {
    SourceState.AVAILABLE -> "Прочитан"
    SourceState.EMPTY -> "Прочитан, пусто"
    SourceState.ACCESS_DENIED -> "Не хватает прав"
    SourceState.UNSUPPORTED -> "Недоступен на устройстве"
    SourceState.ERROR -> "Ошибка чтения"
    SourceState.TIMEOUT -> "Не ответил вовремя"
}
