package app.lernet.ui.controls

/** The vocabulary never contains the user's server addresses, account names or passwords. */
enum class SettingsPlatform { ANDROID, WINDOWS }

private fun SettingPanel.terms(platform: SettingsPlatform): List<String> {
    val android = platform == SettingsPlatform.ANDROID
    return when (this) {
        SettingPanel.RUNTIME -> listOf("Режим работы", "Полный VPN", "Локальный прокси по умолчанию", "Подключение")
        SettingPanel.DEFAULTS -> listOf(
            "Адрес прямого DNS", "Куда отправлять DNS", "IPv4", "MTU туннеля", "Размер пакета",
            "XHTTP · один канал", "TLS · разделение первой записи", "Reality · обмен ключами", "Гибридный ключ",
        )
        SettingPanel.PROXY -> listOf("Логин и пароль", "Локальный адрес и порт", "Доступ к прокси", "Учётные данные")
        SettingPanel.PROTECTION -> if (android) listOf("Блокировать соединения без VPN", "Постоянная VPN", "Настройки Android")
            else listOf("Защита от утечек", "Трафик мимо VPN", "Не пускать DNS-запросы мимо VPN", "Строгий маршрут")
        SettingPanel.APPS -> listOf("Исключения", "Приложения напрямую", "Обход VPN", "Список программ")
        SettingPanel.RECOVERY -> listOf("Анализ сети", "Переподключение") + if (android) listOf(
            "Попытки перед сменой сервера", "Пауза без трафика", "Задержка между попытками", "Журнал запросов",
        ) else listOf("Адрес проверки связи", "Проверочный URL", "Проверка HTTPS")
        SettingPanel.LOGGING -> listOf(
            "Сохранить журнал", "Размер журнала", "Отладка", "Подробность", "Предупреждения", "Записи для разработчика",
        )
        SettingPanel.INTEGRATION -> listOf("Автозапуск", "Поверх экрана", "Сигнал у края экрана", "Быстрая проверка")
        SettingPanel.APPEARANCE -> listOf(
            "Размер надписей", "Шрифт", "Масштаб", "Уменьшить анимацию", "Механика органов управления",
            "Учебный пульт", "Барабаны и катушки",
        )
        SettingPanel.UPDATES -> listOf("Версия ядра", "О программе", "Скопировать версию", "Проверить обновления", "GitHub")
    }
}

private val splitWords = Regex("[^а-яa-z0-9]+")
private val aliases = mapOf(
    "днс" to "dns", "впн" to "vpn", "мту" to "mtu", "тлс" to "tls", "proxy" to "прокси",
    "пароли" to "парол", "пароль" to "парол", "лог" to "журнал", "логи" to "журнал",
    "размеры" to "размер", "шрифта" to "шрифт", "анимации" to "анимаци", "анимация" to "анимаци",
    "приложение" to "приложени", "приложений" to "приложени", "исключить" to "исключен",
    "reality" to "reality", "реалити" to "reality", "автостарт" to "автозапуск",
)
private fun words(raw: String): List<String> =
    splitWords.split(raw.lowercase().replace('ё', 'е')).filter { it.isNotBlank() }.map { aliases[it] ?: it }

internal data class SettingHit(val panel: SettingPanel, val matches: String)

internal fun settingHits(raw: String, platform: SettingsPlatform): List<SettingHit> {
    val query = words(raw).distinct()
    if (raw.isNotBlank() && query.isEmpty()) return emptyList()
    return SettingPanel.entries.mapNotNull { panel ->
        val terms = panel.terms(platform)
        val heading = words(panel.title + " " + panel.description)
        val index = terms.map(::words)
        fun score(tokens: List<String>) = query.count { needle -> tokens.any { it.startsWith(needle) } }
        if (score(heading + index.flatten()) != query.size) return@mapNotNull null
        val best = index.indices.maxByOrNull { score(index[it]) }
        val hint = if (best != null && score(index[best]) > 0) terms[best] else panel.description
        SettingHit(panel, hint)
    }
}
