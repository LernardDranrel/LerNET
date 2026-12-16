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
        SettingPanel.PROTECTION -> if (android) {
            listOf("Блокировать соединения без VPN", "Постоянная VPN", "Настройки Android")
        } else {
            listOf("Защита от утечек", "Трафик мимо VPN", "Не пускать DNS-запросы мимо VPN", "Строгий маршрут")
        }
        SettingPanel.APPS -> listOf("Исключения", "Приложения напрямую", "Обход VPN", "Список программ")
        SettingPanel.RECOVERY -> listOf(
            "Переподключение", "Смена сервера", "Попытки в короткой серии", "Пауза между попытками",
            "Задержка между попытками", "Адрес проверки связи", "Проверочный URL", "Проверка HTTPS",
            "Резерв при сбое", "Автоматическое восстановление",
        ) + if (android) listOf("Ожидание ответа", "Пауза без трафика", "Анализ сети", "Журнал запросов") else emptyList()
        SettingPanel.LOGGING -> listOf(
            "Размер журнала", "Отладка", "Подробность", "Предупреждения", "Записи для разработчика", "Сохранить журнал",
        ) + if (android) listOf("Старые копии в Загрузках", "Удалить копии Download LerNET") else emptyList()
        SettingPanel.INTEGRATION -> listOf("Автозапуск", "Поверх экрана", "Сигнал у края экрана", "Быстрая проверка") +
            if (android) {
                listOf("Вернуть VPN после перезагрузки", "Разрешение поверх окон")
            } else {
                listOf("Запускать при входе в систему")
            }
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
    "журнала" to "журнал", "перезагрузка" to "перезагруз", "перезагрузки" to "перезагруз",
    "копий" to "копи", "копии" to "копи", "загрузки" to "загруз", "попыток" to "попыт",
    "попытки" to "попыт", "проверка" to "проверк", "проверки" to "проверк", "рекавери" to "восстанов",
    "reality" to "reality", "реалити" to "reality", "автостарт" to "автозапуск",
)
private fun words(raw: String): List<String> =
    splitWords.split(raw.lowercase().replace('ё', 'е')).filter { it.isNotBlank() }.map { aliases[it] ?: it }

internal data class SettingHit(val panel: SettingPanel, val matches: String)

/** Only fixed labels from the UI belong here. Never index a value supplied by the user. */
internal fun settingHits(
    raw: String,
    platform: SettingsPlatform,
    fieldLabels: Map<SettingPanel, List<String>> = emptyMap(),
): List<SettingHit> {
    val query = words(raw).distinct()
    if (raw.isNotBlank() && query.isEmpty()) return emptyList()
    return SettingPanel.entries.mapNotNull { panel ->
        val terms = (panel.terms(platform) + fieldLabels[panel].orEmpty()).distinct()
        val title = panel.titleFor(platform)
        val heading = words("$title ${panel.title} ${panel.description}")
        val index = terms.map(::words)
        fun score(tokens: List<String>) = query.count { needle -> tokens.any { it.startsWith(needle) } }
        if (score(heading + index.flatten()) != query.size) return@mapNotNull null
        val best = index.indices.maxByOrNull { score(index[it]) }
        val hint = if (best != null && score(index[best]) > 0 && terms[best] != title) terms[best] else panel.description
        SettingHit(panel, hint)
    }
}
