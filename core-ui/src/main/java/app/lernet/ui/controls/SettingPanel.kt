package app.lernet.ui.controls

import app.lernet.engine.text.SettingsWords

enum class SettingPanel(val screenId: String, val title: String, val description: String) {
    RUNTIME("runtime", "Способ работы", "VPN, прокси и владелец сеанса"),
    DEFAULTS("defaults", "Параметры ядра по умолчанию", "DNS, MTU, XHTTP и TLS"),
    PROXY("proxy", "Локальный прокси", "Адрес слушателя и доступ"),
    PROTECTION("protection", "Защита при сбое", "Поведение при остановке туннеля"),
    APPS("vpn-apps", "Программы через VPN", "Какие программы используют туннель"),
    RECOVERY("recovery", "Проверки и восстановление", "Проверка пути и повтор подключения"),
    LOGGING("logging", "Параметры журнала", "Уровень, размер и сохранение"),
    INTEGRATION("integration", "Системная интеграция", "Быстрая панель и запуск клиента"),
    APPEARANCE("appearance", "Оформление и ввод", "Размер интерфейса и движение"),
    UPDATES("updates", "Обновления", "Установленная версия и источник");

    fun titleFor(platform: SettingsPlatform): String =
        if (this == APPS && platform == SettingsPlatform.ANDROID) SettingsWords.APPS else title
}
