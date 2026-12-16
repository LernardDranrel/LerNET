package app.lernet.engine.net.observation

import app.lernet.engine.site.RequestEndpoint

internal fun NetworkSnapshot.inactiveRoutes() = routes.filter { route ->
    adapters.any { it.id == route.adapterId && !it.up && !ObservationGuide.isServiceRoute(route, it) }
}

internal fun NetworkSnapshot.splitDefaults() = routes.filter {
    it.store.equals("ActiveStore", ignoreCase = true) && it.prefix in setOf("0.0.0.0/1", "128.0.0.0/1", "::/1", "8000::/1")
}

internal fun NetworkSnapshot.blockEvents() = sources.filter { it.id in setOf("events", "trace-events") }.flatMap { source ->
    source.rows.filter { row ->
        row.fields["Event ID"] == "5157" && row.fields["Источник"] == "Microsoft-Windows-Security-Auditing"
    }.map { source.id to it }
}

object NetworkObservationAnalysis {
    fun analyze(snapshot: NetworkSnapshot, ownPids: Set<Long> = emptySet()): List<NetworkFinding> {
        val findings = NetworkDependencies.localDnsFindings(snapshot) + listOfNotNull(
            occupiedPort(snapshot, ownPids),
            missingProxy(snapshot),
            windowsBlock(snapshot),
            inactiveAdapters(snapshot),
            splitDefault(snapshot),
            virtualAdapters(snapshot),
            missingSources(snapshot),
        )
        return findings.map { ObservationFindingGuide.explain(snapshot, it) }
    }

    private fun occupiedPort(snapshot: NetworkSnapshot, ownPids: Set<Long>): NetworkFinding? {
        val occupied = snapshot.listeners.filter {
            it.port == 2080 && it.pid !in ownPids && it.address in setOf("0.0.0.0", "127.0.0.1", "::", "::1", "::ffff:127.0.0.1")
        }
        if (occupied.isEmpty()) return null
        return NetworkFinding(
            "proxy-port-occupied", "Порт прокси занят",
            "Другой процесс уже слушает порт 2080. Сверьте адрес и семейство IP перед подключением.",
            FindingKind.POTENTIAL_CONFLICT, listOf("listeners"), occupied.map { it.label() },
            relatedItems = occupied.map { it.evidence() }
        )
    }

    private fun missingProxy(snapshot: NetworkSnapshot): NetworkFinding? {
        val listenerSource = snapshot.sources.firstOrNull { it.id == "listeners" }
        if (listenerSource?.hasReadableContents() != true) return null
        val proxyRows = snapshot.sources.filter { it.id == "user-proxy" && it.state == SourceState.AVAILABLE }.flatMap { it.rows }
        val missingProxyEndpoints = proxyRows.filter { it.fields["ProxyEnable"] in setOf("1", "true", "True") }
            .flatMap { it.fields["ProxyServer"].orEmpty().split(';') }
            .mapNotNull { configuredLoopbackProxy(it.substringAfter('=')) }
            .distinct()
            .filter { (host, port) ->
                snapshot.listeners.none { listener ->
                    listener.port == port &&
                        when (host) {
                            "::1" -> listener.address in setOf("::1", "::")
                            // An IPv6 wildcard may be dual-stack; the snapshot does not expose IPV6_V6ONLY.
                            "127.0.0.1" -> listener.address in setOf("127.0.0.1", "0.0.0.0", "::", "::ffff:127.0.0.1")
                            else -> listener.address in setOf("127.0.0.1", "::1", "0.0.0.0", "::")
                        }
                }
            }
        if (missingProxyEndpoints.isEmpty()) return null
        return NetworkFinding(
            "loopback-proxy-no-listener", "Локальный прокси указан, но не найден",
            "Пользовательские настройки направляют запросы на этот компьютер. " +
                "В снимке не найден слушающий TCP-порт; программа " +
                "могла завершиться или ещё не запуститься. Снимок не атомарный, а прокси применяют не все приложения.",
            FindingKind.POTENTIAL_CONFLICT, listOf("user-proxy", "listeners"),
            missingProxyEndpoints.map { RequestEndpoint.format(it.first, it.second) }
        )
    }

    private fun windowsBlock(snapshot: NetworkSnapshot): NetworkFinding? {
        val blockedEvents = snapshot.blockEvents()
        if (blockedEvents.isEmpty()) return null
        return NetworkFinding(
            "windows-block-event", "Windows записала блокировку соединения",
            "В журнале есть событие WFP 5157. " +
                "Оно относится к указанному времени и программе, а не обязательно к текущему подключению. " +
                "ID фильтра может измениться после перезапуска; виновник не назначается по одному номеру.",
            FindingKind.FACT, blockedEvents.map { it.first }.distinct(),
            blockedEvents.take(8).map { (_, row) ->
                row.fields.filterKeys {
                    it in setOf("Время UTC", "Application", "ProcessId", "DestAddress", "DestPort", "FilterRTID")
                }.entries.joinToString(" · ") { "${it.key}: ${it.value}" }
            }
        )
    }

    private fun inactiveAdapters(snapshot: NetworkSnapshot): NetworkFinding? {
        val inactive = snapshot.inactiveRoutes()
        if (inactive.isEmpty()) return null
        return NetworkFinding(
            "inactive-route", "Есть маршруты через отключённый адаптер",
            "В таблице есть общие или целевые пути через интерфейс, который сейчас отключён. " +
                "Наличие записи не доказывает, что система " +
                "выбирает этот путь.",
            FindingKind.POTENTIAL_CONFLICT, listOf("routes", "adapters"),
            inactive.map { route ->
                val adapter = snapshot.adapters.first { it.id == route.adapterId }
                "${adapter.name} · отключён · ${route.prefix} → ${route.nextHop}"
            }
        )
    }

    private fun splitDefault(snapshot: NetworkSnapshot): NetworkFinding? {
        val splitDefaults = snapshot.splitDefaults()
        if (splitDefaults.isEmpty()) return null
        return NetworkFinding(
            "split-default", "Найдены маршруты с приоритетом перед шлюзом",
            "В одном сетевом контексте подходящий маршрут /1 имеет приоритет перед /0 независимо от метрики. " +
                "Так VPN может направлять " +
                "трафик, оставляя обычный шлюз в таблице. Какой путь выбран для конкретного адреса, нужно проверить отдельно.",
            FindingKind.FACT, listOf("routes"),
            splitDefaults.map {
                "${it.prefix} → ${it.nextHop} · интерфейс ${it.interfaceIndex}" +
                    if (it.compartment.isBlank()) "" else " · контекст ${it.compartment}"
            }
        )
    }

    private fun virtualAdapters(snapshot: NetworkSnapshot): NetworkFinding? {
        val virtual = snapshot.adapters.filter { it.virtual && it.up }
        if (virtual.isEmpty()) return null
        return NetworkFinding(
            "virtual-active", "Виртуальные каналы включены",
            "Это могут быть VPN, виртуальные машины или контейнеры. Включённый адаптер сам по себе не означает конфликт " +
                "или активный VPN.",
            FindingKind.FACT, listOf("adapters"), virtual.map { it.name + " · " + it.description }
        )
    }

    private fun missingSources(snapshot: NetworkSnapshot): NetworkFinding? {
        val missing = snapshot.sources.filter { it.id != "platform-limits" && !it.hasReadableContents() }
        if (missing.isEmpty()) return null
        return NetworkFinding(
            "partial-snapshot", "Некоторые данные недоступны",
            "Выводы относятся только к прочитанным источникам. " +
                "Пустой журнал или отсутствие прав не подтверждают отсутствие проблем.",
            FindingKind.INSUFFICIENT_DATA, missing.map { it.id }, missing.map { "${it.title}: ${it.availabilityDescription()}" }
        )
    }

    private fun configuredLoopbackProxy(value: String): Pair<String, Int>? {
        val match = Regex("^(?:https?://)?(127\\.0\\.0\\.1|localhost|\\[::1\\]):([0-9]{1,5})/?$", RegexOption.IGNORE_CASE)
            .matchEntire(value.trim().replace("[hidden]@", "")) ?: return null
        val port = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return match.groupValues[1].removeSurrounding("[", "]").lowercase() to port
    }

    fun compare(previous: NetworkSnapshot, current: NetworkSnapshot): List<SnapshotChange> =
        SnapshotComparison(previous, current).changes
}
