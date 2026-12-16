package app.lernet.engine.net.observation

/** Distinguish a missing reading from a value withheld by the operating system. */
enum class Collected(val mark: String) { YES("●"), UNAVAILABLE("◐"), HIDDEN("✕") }

data class NetworkParam(
    val name: String,
    val value: String,
    val usual: String = "",
    val unusual: Boolean = false,
    val collected: Collected = Collected.YES,
)

data class NetworkParamSection(val title: String, val rows: List<NetworkParam>)

/**
 * "Parameter | Value | Usual" tables for the one-tap network analysis (v2 mockups 08/09).
 * Only values LerNET actually read are judged; free fields (names, addresses, DNS servers) get
 * no verdict. Nothing is invented: what the OS hides or the snapshot lacks is marked so.
 */
object NetworkTable {
    private fun NetworkSnapshot.isAndroid() = platform.equals("Android", ignoreCase = true)

    private fun NetworkSnapshot.activeId(): String? = if (isAndroid()) {
        sources.firstOrNull { it.id == "adapters" }?.rows?.singleOrNull {
            it.fields["Путь приложений"] == "Сеть по умолчанию для LerNET"
        }?.id
    } else {
        null
    }

    private fun NetworkSnapshot.defaults(): List<ObservedRoute> {
        val android = isAndroid()
        return routes.filter {
            it.prefix.endsWith("/0") &&
                IpPrefix.parse(it.prefix)?.bits == 0 &&
                (android || it.store.equals("ActiveStore", true) && it.compartment in setOf("", "1"))
        }.sortedWith(
            compareBy<ObservedRoute> { !it.metricsKnown || it.metric < 0 || it.interfaceMetric < 0 }
                .thenBy { it.metric.toLong() + it.interfaceMetric }.thenBy { it.adapterId }
        )
    }

    /** Picks a useful starting view. This is not a route lookup for a particular destination. */
    fun preferredAdapter(snapshot: NetworkSnapshot): ObservedAdapter? {
        val connected = snapshot.adapters.filter { it.up }
        val active = snapshot.activeId()
        connected.singleOrNull { it.id == active }?.let { return it }
        val candidates = connected.associateBy { it.id }
        return snapshot.defaults().firstNotNullOfOrNull { candidates[it.adapterId] }
            ?: connected.firstOrNull { !it.virtual } ?: connected.firstOrNull()
    }

    fun build(snapshot: NetworkSnapshot, adapterId: String? = null): List<NetworkParamSection> =
        Table(snapshot, adapterId).sections()

    private class Table(private val snapshot: NetworkSnapshot, private val adapterId: String?) {
        private val android = snapshot.isAndroid()
        private val main = if (adapterId == null) {
            preferredAdapter(snapshot)
        } else {
            snapshot.adapters.singleOrNull { it.id == adapterId }
        }
        private val mine = snapshot.defaults().filter { it.adapterId == main?.id }

        private fun source(id: String) = snapshot.sources.firstOrNull { it.id == id }

        private fun field(sourceId: String, name: String) =
            source(sourceId)?.rows?.singleOrNull { it.id == main?.id }?.fields?.get(name)

        private fun status(id: String) = source(id)?.takeUnless { it.hasReadableContents() }?.availabilityDescription()

        fun sections(): List<NetworkParamSection> = listOf(
            NetworkParamSection("Подключение", connection()),
            NetworkParamSection("IP-адреса", addresses()),
            NetworkParamSection("DNS", dns()),
            NetworkParamSection("Маршруты", routes()),
            NetworkParamSection("Прокси", proxy()),
            NetworkParamSection(if (android) "VPN на устройстве" else "Встроенные VPN Windows", vpn()),
            NetworkParamSection(if (android) "Wi-Fi и мобильная сеть" else "Wi-Fi", wifi()),
        ).filter { it.rows.isNotEmpty() }

        private fun connection(): List<NetworkParam> = buildList {
            add(
                NetworkParam(
                    if (main != null && snapshot.activeId() == main.id) "Сеть LerNET по умолчанию" else "Интерфейс в таблице",
                    main?.let { listOf(it.description, it.name).filter(String::isNotBlank).distinct().joinToString(" · ") }
                        ?: status("adapters")
                        ?: if (adapterId == null) "Нет активного интерфейса в снимке" else "Выбранный интерфейс отсутствует в снимке",
                    collected = if (main == null) Collected.UNAVAILABLE else Collected.YES
                )
            )
            if (main != null) {
                val state = if (main.up) "Подключён" else "Не подключён"
                add(NetworkParam("Состояние", if (main.virtual) "$state · виртуальный" else state))
            }
            field("adapters", "Системная проверка интернета")?.let { value ->
                val available = "недоступн" !in value
                add(
                    NetworkParam(
                        "Проверка интернета", value, "Android подтвердил доступ", unusual = available && "не подтвердил" in value,
                        collected = if (available) Collected.YES else Collected.UNAVAILABLE
                    )
                )
            }
        }

        private fun addresses(): List<NetworkParam> = buildList {
            val list = main?.addresses.orEmpty()
            for (v6 in listOf(false, true)) {
                val family = if (v6) "IPv6" else "IPv4"
                val ips = list.filter { (':' in it) == v6 }
                add(
                    NetworkParam(
                        family, ips.joinToString().ifBlank { status("addresses") ?: "Не виден" },
                        collected = if (ips.isEmpty()) Collected.UNAVAILABLE else Collected.YES
                    )
                )
                val gateways = mine.filter { (':' in it.prefix) == v6 }.map {
                    if (it.nextHop in setOf("", "0.0.0.0", "::", "0:0:0:0:0:0:0:0")) "На интерфейсе" else it.nextHop
                }.distinct()
                if (gateways.isNotEmpty()) add(NetworkParam("Шлюз $family", gateways.joinToString()))
            }
            val typical = main?.up == true && !main.virtual
            main?.mtu?.takeIf { it > 0 }?.let { mtu ->
                add(NetworkParam("MTU", "$mtu байт", if (typical) "1500" else "", unusual = typical && mtu < 1500))
            } ?: add(NetworkParam("MTU", "Не передан", collected = Collected.UNAVAILABLE))
        }

        private fun dns(): List<NetworkParam> = buildList {
            val servers = main?.dns.orEmpty().distinct()
            add(
                NetworkParam(
                    "DNS-серверы", servers.joinToString().ifBlank { status("dns") ?: "Не переданы" },
                    collected = if (servers.isEmpty()) Collected.UNAVAILABLE else Collected.YES
                )
            )
            field("dns", "Частный DNS")?.let { add(NetworkParam("Частный DNS", it)) }
        }

        private fun routes(): List<NetworkParam> = buildList {
            val incomplete = status("routes") ?: status("interfaces") ?: status("adapters")
            val missing = mine.isEmpty() && incomplete == null && main?.up == true && !main.virtual
            add(
                NetworkParam(
                    "Маршрут по умолчанию",
                    mine.joinToString { "${it.prefix} через ${it.nextHop.ifBlank { "интерфейс" }}" }.ifBlank { incomplete ?: "Не виден" },
                    if (missing) "Есть путь для IPv4 или IPv6" else "", unusual = missing,
                    collected = if (mine.isEmpty() && incomplete != null) Collected.UNAVAILABLE else Collected.YES
                )
            )
            if (android) {
                add(NetworkParam("Полная таблица и метрики", "Android не раскрывает", collected = Collected.HIDDEN))
            } else {
                add(NetworkParam("Всего маршрутов в снимке", snapshot.routes.size.toString()))
            }
        }

        private fun proxy(): List<NetworkParam> = buildList {
            field("dns", "Прокси")?.let { value ->
                val set = !value.startsWith("Не указан")
                add(NetworkParam("HTTP-прокси сети", value, "Не задан", unusual = set))
            }
        }

        private fun vpn(): List<NetworkParam> = buildList {
            if (android) {
                val vpn = source("vpn")
                val rows = vpn?.rows.orEmpty()
                val value = rows.joinToString { row -> listOfNotNull(row.title, row.fields["Владелец"]).joinToString(" · ") }
                add(
                    NetworkParam(
                        "Видимые VPN", value.ifBlank { status("vpn") ?: if (vpn == null) "Нет данных" else "Не видны" },
                        collected = if (vpn == null ||
                            rows.isEmpty() &&
                            !vpn.hasReadableContents()
                        ) {
                            Collected.UNAVAILABLE
                        } else {
                            Collected.YES
                        }
                    )
                )
            } else {
                // A virtual switch or a VM adapter alone cannot establish that Windows has an active VPN.
                for (id in listOf("vpn-user", "vpn-global")) {
                    source(id)?.let { profiles ->
                        val connected = profiles.rows.filter { it.fields["ConnectionStatus"].equals("Connected", true) }
                        val text = connected.joinToString { it.fields["Name"] ?: it.title }
                        add(
                            NetworkParam(
                                profiles.title, text.ifBlank { status(id) ?: "Подключений нет" },
                                collected = if (text.isEmpty() && !profiles.hasReadableContents()) Collected.UNAVAILABLE else Collected.YES
                            )
                        )
                    }
                }
            }
        }

        private fun wifi(): List<NetworkParam> {
            val wlan = source("wlan")
            val radioRows = wlan?.rows?.filter { it.id == "wifi" || it.id == "cellular" }.orEmpty()
            return radioRows.flatMap { row ->
                row.fields.entries.map { (name, value) ->
                    NetworkParam(
                        if (radioRows.size > 1) "${row.title} · $name" else name, value,
                        collected = when {
                            value.startsWith("Скрыто") -> Collected.HIDDEN
                            value.startsWith("Не передан") || value.startsWith("Android не сообщил") -> Collected.UNAVAILABLE
                            else -> Collected.YES
                        }
                    )
                }
            }.ifEmpty {
                when {
                    wlan != null && !wlan.hasReadableContents() -> listOf(
                        NetworkParam(
                            "Доступ к данным", wlan.availabilityDescription(),
                            collected = if (wlan.state == SourceState.ACCESS_DENIED) Collected.HIDDEN else Collected.UNAVAILABLE
                        )
                    )
                    android && wlan == null -> listOf(
                        NetworkParam("Источник", "Не прочитан в этом снимке", collected = Collected.UNAVAILABLE)
                    )
                    else -> emptyList()
                }
            }
        }
    }

    fun unusualCount(sections: List<NetworkParamSection>): Int = sections.sumOf { section -> section.rows.count { it.unusual } }

    /** Copy the visible table and the scope of its per-device readings. */
    fun copyText(snapshot: NetworkSnapshot, sections: List<NetworkParamSection>, header: String): String = buildString {
        appendLine(header)
        if (snapshot.adapters.size > 1) appendLine("Таблица выбранного интерфейса · VPN и радиосвязь по всему устройству")
        appendLine("Необычных значений: ${unusualCount(sections)}")
        sections.forEach { section ->
            appendLine()
            appendLine(section.title)
            section.rows.forEach { row ->
                append("${row.collected.mark} ${row.name}: ${row.value}")
                if (row.usual.isNotBlank()) append(" (обычно: ${row.usual})")
                if (row.unusual) append(" — необычно")
                appendLine()
            }
        }
    }.trimEnd()
}
