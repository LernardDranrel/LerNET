package app.lernet.engine.text

import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.policy.FlowTrafficRate

/** Words of the Expert pult that both platforms show (Expert speaks on «ты»); see [HomeWords]. */
object ExpertWords {
    const val CLEAR_HISTORY_NOTICE =
        "Из истории приложения и ядра будут удалены завершённые соединения и фрагменты данных. " +
            "Открытые соединения продолжат работать."

    const val TILE_EXITS = "Конфиги"
    const val TILE_CONNECTIONS = "Соединения"
    const val TILE_PROTECTION = "Защита"
    const val PROTECTION_ON = "включена"
    const val PROTECTION_CHECK = "проверь"

    /**
     * Одна логика плитки «Защита» на обеих платформах:
     * нет «тихих» веток другой ОС и подтверждена защита при отказе/остановке (exit+DNS или lockdown).
     */
    fun protectionOk(inactiveCount: Int, failureGuardOk: Boolean, dnsGuardOk: Boolean): Boolean =
        inactiveCount == 0 && failureGuardOk && dnsGuardOk

    fun protectionValue(ok: Boolean): String = if (ok) PROTECTION_ON else PROTECTION_CHECK
    const val NO_EXITS = "ещё нет"

    // «События» → «Соединения»
    const val ACTIVITY_SEARCH = "Приложение, сайт или адрес"
    const val FILTER_ALL = "Все"
    const val FILTER_ACTIVE = "Активные"
    const val FILTER_LONG = "Длительные"
    const val FILTER_CLOSED = "Завершённые"
    const val FILTER_FAILED = "Сбои"
    const val ACTIVITY_NO_MATCH = "Подходящих соединений нет. Измени поиск или фильтр."
    const val FOLLOW_ON_CHIP = "↑ Авто"
    const val FOLLOW_OFF_CHIP = "↑ К новым"
    const val FOLLOW_ON = "Новые соединения сверху · автопрокрутка включена"
    const val FOLLOW_OFF = "Автопрокрутка на паузе · «К новым» вернёт к началу"
    const val ACTIVITY_EMPTY = "Соединений пока нет. Когда Эксперт включён, здесь появятся приложение, адрес и почему выбран такой путь."

    /** «ещё нет», «2 из 3» — the same short value on the phone tile and the Windows one. */
    fun exitsValue(working: Int, total: Int): String = if (total == 0) NO_EXITS else "$working из $total"

    /** «1 активное», «3 активных». */
    fun connectionsValue(active: Int): String =
        "$active " + if (active % 10 == 1 && active % 100 != 11) "активное" else "активных"

    // The pult: «Основной путь — напрямую · сведения»
    const val FAMILIES = "IPv4 и IPv6 на устройстве"
    const val HIDE_FAMILIES = "Скрыть сведения об IPv4 и IPv6"
    fun family(value: DirectFamilyAvailability): String = when (value) {
        DirectFamilyAvailability.AVAILABLE -> "маршрут есть"
        DirectFamilyAvailability.LIMITED -> "есть отдельные маршруты"
        DirectFamilyAvailability.UNAVAILABLE -> "маршрут не найден"
        DirectFamilyAvailability.UNKNOWN -> "недостаточно данных"
    }

    fun directFamily(facts: ExpertDirectNetworkFacts, ipv6: Boolean): String {
        val route = if (ipv6) facts.ipv6 else facts.ipv4
        return when (facts.source) {
            "windows_routes" -> family(route)
            "platform_underlay_addresses" -> when (if (ipv6) facts.sourceIpv6 else facts.sourceIpv4) {
                true -> "есть адрес"
                false -> "нет подходящего адреса"
                null -> "недостаточно данных"
            }
            else -> "недостаточно данных"
        }
    }

    fun directEvidence(facts: ExpertDirectNetworkFacts): String = when (facts.source) {
        "windows_routes" -> "Маршруты Windows вне туннеля LerNET. Доступность сайтов и выходов VPN проверяется отдельно."
        "platform_underlay_addresses" ->
            "Android сообщает об адресах основного интерфейса. Для проверки маршрута и ответа сайта нужен отдельный запрос."
        else -> "Источник сведений о сети пока неизвестен."
    }

    fun directFamilies(facts: ExpertDirectNetworkFacts): String =
        listOfNotNull(
            facts.interfaceName?.let { "Основной интерфейс · $it" },
            "IPv4 · ${directFamily(facts, false)}", "IPv6 · ${directFamily(facts, true)}"
        ).joinToString("\n")

    const val RATE_UNKNOWN = "Скорость ещё не измерена"
    const val RATE_STALE = "Нет свежих данных о скорости"
    const val RATE_INACTIVE = "В выборке нет активных соединений"

    /** The total describes exactly the visible selection, including its coverage. */
    fun selectedRate(active: Int, fresh: Int, rates: List<FlowTrafficRate>, truncated: Boolean): String {
        if (active == 0) return RATE_INACTIVE
        if (fresh == 0) return RATE_STALE
        val total = FlowTrafficRate.total(rates) ?: return RATE_UNKNOWN
        val reading = eventsRate(total.upload, total.download, rates.size, active)
        return if (truncated) "В выборке · $reading" else reading
    }

    const val VOLUME_UNKNOWN = "Ядро не передало оба счётчика"

    fun volume(up: Long, down: Long, known: Boolean) = if (known) {
        "↑ ${TrafficUnits.bytes(up)} · ↓ ${TrafficUnits.bytes(down)}"
    } else {
        VOLUME_UNKNOWN
    }

    /** «↑ 1,5 КБ/с · ↓ 20 КБ/с»; «Скорость 2 из 3: …» when only some active connections are measured. */
    fun eventsRate(up: Long?, down: Long?, measured: Int = 0, active: Int = 0): String =
        if (up == null || down == null) {
            RATE_UNKNOWN
        } else {
            (if (measured in 1 until active) "Скорость $measured из $active: " else "") +
                "↑ ${TrafficUnits.rate(up)} · ↓ ${TrafficUnits.rate(down)}"
        }

    // «Конфиги» (решения 23.10 п.4)
    const val ALL_CONFIGS = "Все конфиги"
    const val ALL_CONFIGS_HINT = "Те же, что в режиме VPN. Их можно выбрать целью в схеме или положить в папку."
    const val SCHEME_USED = "Задействованные в схеме"
    const val SCHEME_USED_HINT = "Папки и выходы, куда схема уже направила трафик, со стратегией выбора."
    const val SCHEME_USED_EMPTY =
        "Пока схема никуда не направила трафик. Добавь правило или папку — здесь появятся задействованные конфиги."
    const val EXITS_EMPTY = "Конфигов пока нет"
    const val SLEEPING_ONLY = "Только спящие"
    const val SLEEPING_NONE = "Спящих конфигов нет. Сними фильтр, чтобы увидеть весь список."

    /** The phone said «внешний прокси», Windows «внешний выход»; the empty-page text speaks of a «выход». */
    const val EXTERNAL_ADD = "Добавить внешний выход"
    const val EXTERNAL_EDIT = "Изменить внешний выход"

    // «Защита и DNS»
    const val DNS_ROW = "DNS Эксперта"
    const val DNS_ROW_HINT = "Через какой выход и какие серверы спрашивать адреса сайтов"
    const val HEALTH_ROW = "Проверки связи"
    const val HEALTH_ROW_HINT = "Как часто и куда Эксперт проверяет выходы"

    /** The card of facts below the two rows; what it lists is platform-specific (Android settings, Windows guard). */
    const val SAFETY_TITLE = "Защита при отказе"
}
