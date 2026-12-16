package app.lernet.engine.net.observation

data class RowGuide(val summary: String, val interpretation: String)

/** Match the selected row to the interface captured with it, never a later snapshot. */
internal class ObservationRow(
    private val sourceId: String,
    private val row: EvidenceRow,
    private val snapshot: NetworkSnapshot?,
) {
    private fun value(vararg keys: String) = keys.firstNotNullOfOrNull { row.fields[it]?.takeIf(String::isNotBlank) }.orEmpty()
    private fun formatted(key: String) = ObservationGuide.fieldValue(key, value(key))

    private val index = value("InterfaceIndex", "ifIndex", "Номер интерфейса").toIntOrNull()
    private val adapter = snapshot?.adapters?.firstOrNull { it.index == index }
        ?: snapshot?.adapters?.firstOrNull { it.id == row.id || it.name == row.title }

    fun describe(): RowGuide = when (sourceId) {
        "wlan" -> wireless()
        "routes", "persistent-routes" -> route()
        "adapters" -> interfaceState()
        "vpn-user", "vpn-global" -> vpn()
        "connections" -> connection()
        "listeners", "udp-endpoints" -> listener()
        "processes", "services", "installed-apps" -> program()
        "firewall-rules", "wfp" -> filter()
        "adapter-counters" -> counters()
        "events", "trace-events" -> event()
        else -> unknown()
    }

    private fun wireless(): RowGuide {
        val signal = value("Сигнал").takeIf { it.isNotBlank() && it != "Не передан" }?.let { "Сигнал $it" }
        val frequency = value("Частота").takeIf { it.isNotBlank() && it != "Не передана" }
        val summary = listOfNotNull(frequency, signal).joinToString(" · ").ifBlank { row.title }
        val meaning = when {
            row.id == "wifi" && "Имя сети" in row.fields ->
                "Здесь показана связь с точкой доступа. Даже при сильном сигнале связь с сайтом может прерываться дальше по пути."
            row.id == "cellular" && "Тип передачи данных" in row.fields ->
                "Сведения о SIM, через которую телефон передавал данные в момент снимка. Уровень сигнала сам по себе не " +
                    "измеряет скорость."
            else -> inspection()
        }
        return RowGuide(summary, meaning)
    }

    private fun route(): RowGuide {
        val prefix = value("DestinationPrefix").ifBlank { row.title }
        val gateway = value("NextHop", "Следующий узел", "Шлюз")
        val name = value("InterfaceAlias", "Интерфейс").ifBlank { adapter?.name ?: "интерфейс ${index ?: "не указан"}" }
        val target = if (prefix in setOf("0.0.0.0/0", "::/0")) {
            "Общий путь для адресов без более точного правила"
        } else {
            "Путь к адресам $prefix"
        }
        val hop = if (gateway in setOf("0.0.0.0", "::", "на интерфейсе")) {
            "без отдельного шлюза, на интерфейсе"
        } else {
            "через $gateway"
        }
        return RowGuide(
            "$target · $name · $hop",
            if (value("Действие").contains("отклоняется")) {
                "Android сообщил отклоняющий маршрут: он не передаёт пакеты к этому назначению."
            } else if (value("Действие").contains("Продолжить поиск")) {
                "Android передаёт дальнейший выбор другой таблице. Эта запись не задаёт конечный интерфейс и не доказывает отказ."
            } else if (adapter?.up == false) {
                "Адаптер «${adapter.name}» отключён в этом снимке. Запись требует проверки для нужного адреса; " +
                    "её наличие не доказывает, что Windows выбирает именно этот путь."
            } else if (sourceId == "persistent-routes") {
                "Это сохранённое правило. Проверьте, есть ли оно в текущей таблице, прежде чем считать его действующим."
            } else {
                "Запись описывает направление передачи. Доступность шлюза и ответ сайта этим снимком не проверялись."
            }
        )
    }

    private fun interfaceState(): RowGuide = RowGuide(
        adapter?.let {
            "${it.name} · ${if (it.up) "интерфейс включён" else "интерфейс отключён"} · ${it.description}"
        } ?: "${row.title} · ${value("Status", "Подключение")}",
        if (value("InterfaceDescription").contains("WAN Miniport", true)) {
            "Штатный виртуальный компонент Windows. Его присутствие и статус Up не означают, что VPN подключён."
        } else {
            "Сопоставьте этот интерфейс с маршрутом проблемного адреса. Включение интерфейса не подтверждает работу интернета."
        }
    )

    private fun vpn(): RowGuide = RowGuide(
        "${row.title} · ${value("TunnelType")} · ${formatted("ConnectionStatus")}",
        if (value("ConnectionStatus").equals("Disconnected", true)) {
            "Профиль сохранён, но Windows сообщает, что это подключение отключено. Работа службы VPN не меняет этот факт."
        } else {
            "Состояние относится к встроенному VPN Windows. Доступность ресурса через него нужно проверить отдельно."
        }
    )

    private fun connection(): RowGuide = RowGuide(
        listOf(row.socketTitle(sourceId), formatted("State"))
            .filter(String::isNotBlank).joinToString(" · "),
        when (value("State")) {
            "Established" ->
                "TCP-соединение установлено. Ответ HTTP, VPN-маршрут и работоспособность приложения этим не подтверждены."
            "TimeWait" -> "Недавно закрытое соединение временно сохраняется системой. Обычно это нормально."
            "Bound" -> "Программа выделила локальный сокет; это не установленное соединение с сервером."
            "SynSent" ->
                "Отправлен запрос установки TCP, ответа ещё нет. Только повторные снимки покажут, задержалось ли соединение."
            else -> "Состояние относится к одному TCP-сокету в момент чтения. Для вывода о сбое нужно время и результат запроса."
        }
    )

    private fun listener(): RowGuide = RowGuide(row.socketTitle(sourceId), inspection())

    private fun program(): RowGuide = RowGuide(
        "${row.title} · ${value("ExecutablePath", "InstallLocation", "ProcessId").ifBlank { "путь не предоставлен" }}",
        "Наличие программы или процесса не назначает его владельцем VPN. Сопоставьте PID, путь, родителя и сетевые соединения."
    )

    private fun filter(): RowGuide = RowGuide(
        "${row.title} · ${formatted("Action")} · ${formatted("Direction")}",
        "Для срабатывания должны совпасть условия правила. Одно слово Block не доказывает, что остановлен именно ваш запрос."
    )

    private fun counters(): RowGuide = RowGuide(
        "Накопленные счётчики · ${row.title}",
        "Большое число байтов нормально. Ищите рост ошибок и отбросов между двумя снимками того же адаптера."
    )

    private fun event(): RowGuide = RowGuide(
        "${row.title} · ${value("Время UTC", "TimeCreated")}",
        "Сопоставьте время, программу " +
            "и адрес с воспроизведением проблемы. Старая запись не объясняет нынешнее состояние автоматически."
    )

    private fun unknown(): RowGuide = RowGuide(row.title, inspection())

    private fun inspection() = ObservationGuide.source(sourceId, snapshot?.platform.orEmpty()).inspect
}
