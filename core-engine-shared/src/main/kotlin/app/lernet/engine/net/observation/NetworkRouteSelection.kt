package app.lernet.engine.net.observation

import app.lernet.routing.IpLiteral

/** A table-based explanation, not a replacement for the operating system's route lookup. */
data class RouteSelection(
    val destination: String,
    val candidates: List<ObservedRoute>,
    val selected: ObservedRoute? = candidates.singleOrNull(),
    val error: String = "",
)

internal fun NetworkSnapshot.incompletePathSource() = sources.firstOrNull {
    it.id in setOf("routes", "interfaces", "adapters") && !it.hasReadableContents()
}

object NetworkRouteSelection {
    fun isNumericAddress(value: String): Boolean = IpLiteral.parse(value) != null

    /**
     * Never resolves a hostname or sends a packet. Persistent configuration and other
     * compartments are excluded: neither necessarily participates in this process's route.
     * Equal-cost results are retained because a snapshot cannot establish the OS tie-break.
     */
    fun select(
        snapshot: NetworkSnapshot,
        destination: String,
        currentCompartment: String = "1",
    ): RouteSelection {
        val address = IpLiteral.parse(destination)?.routingAddress()
            ?: return RouteSelection(
                destination,
                emptyList(),
                error = "Введите числовой IPv4 или IPv6. Имена сайтов здесь не разрешаются через DNS."
            )
        snapshot.incompletePathSource()?.let {
            return RouteSelection(
                destination, emptyList(),
                error = "Источник «${it.title}» прочитан не полностью или недоступен. " +
                    "Нельзя определить приоритет пути по неполному снимку."
            )
        }
        val eligible = snapshot.routes.mapNotNull { route ->
            if (!route.store.equals("ActiveStore", ignoreCase = true)) return@mapNotNull null
            if (route.compartment.isNotBlank() && route.compartment != currentCompartment) return@mapNotNull null
            val prefix = IpPrefix.parse(route.prefix) ?: return@mapNotNull null
            if (!prefix.contains(address)) return@mapNotNull null
            // An absent adapter is incomplete evidence; a known down adapter is ineligible.
            if (snapshot.adapters.any { it.id == route.adapterId && !it.up }) return@mapNotNull null
            route to prefix.bits
        }
        val longest = eligible.maxOfOrNull { it.second }
            ?: return RouteSelection(
                destination,
                emptyList(),
                error = "В прочитанной активной таблице нет подходящего маршрута. Это не подтверждает недоступность адреса."
            )
        val specific = eligible.filter { it.second == longest }.map { it.first }
        if (snapshot.sources.any { it.id == "adapters" } &&
            specific.any { route ->
                snapshot.adapters.singleOrNull { it.id == route.adapterId }?.index != route.interfaceIndex
            }
        ) {
            return RouteSelection(
                destination, specific, selected = null,
                error = "Интерфейс подходящего маршрута не удалось однозначно найти в снимке. Проверьте раздел адаптеров."
            )
        }
        if (specific.any { !it.metricsKnown || it.metric < 0 || it.interfaceMetric < 0 }) {
            return RouteSelection(
                destination, specific, selected = null,
                error = "Метрики некоторых интерфейсов недоступны. Самый точный префикс найден, но сравнить равнозначные пути " +
                    "по снимку нельзя."
            )
        }
        val lowest = specific.minOf { totalMetric(it) }
        val candidates = specific.filter { totalMetric(it) == lowest }
            .sortedWith(compareBy({ it.adapterId }, { it.nextHop }, { it.interfaceIndex }))
        return RouteSelection(destination, candidates)
    }

    private fun totalMetric(route: ObservedRoute): Long = route.metric.toLong() + route.interfaceMetric.toLong()
}

internal data class IpPrefix(val address: IpLiteral, val bits: Int) {
    fun contains(target: IpLiteral): Boolean = target.sharesPrefix(address, bits)

    companion object {
        fun parse(text: String): IpPrefix? {
            if ('/' !in text) return null
            val address = IpLiteral.parse(text.substringBefore('/')) ?: return null
            val bits = address.prefixLength(text.substringAfter('/')) ?: return null
            return IpPrefix(address, bits)
        }
    }
}
