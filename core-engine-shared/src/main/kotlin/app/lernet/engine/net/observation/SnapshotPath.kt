package app.lernet.engine.net.observation

import app.lernet.routing.IpLiteral

/** Explain the snapshot only. Android's unicast records cannot establish a system route or rule priority. */
data class PathEvidence(val route: ObservedRoute, val adapter: String, val reason: PathReason)
enum class PathReason { PREFERRED, TIE, VISIBLE, UNKNOWN, BROADER, HIGHER_COST, DOWN, STORED, OTHER_CONTEXT }

data class SnapshotPath(val rows: List<PathEvidence>, val note: String, val reliable: Boolean) {
    companion object {
        fun inspect(snapshot: NetworkSnapshot, destination: String): SnapshotPath {
            val mobile = snapshot.platform.equals("Android", true)
            val ip = IpLiteral.parse(destination)?.routingAddress()
                ?: return SnapshotPath(emptyList(), "Введите IPv4 или IPv6 без схемы и порта.", false)
            val partial = snapshot.incompletePathSource() != null
            val interfaces = snapshot.adapters.associateBy { it.id }
            val selected = if (mobile || partial) null else NetworkRouteSelection.select(snapshot, destination)
            val ranking = Ranking(mobile, partial, selected)
            val evidence = snapshot.routes.mapNotNull { route ->
                val prefix = IpPrefix.parse(route.prefix)?.takeIf { it.contains(ip) } ?: return@mapNotNull null
                val adapter = interfaces[route.adapterId]
                val reason = ranking.reason(route, adapter, prefix)
                PathEvidence(route, adapter?.name?.takeIf { it.isNotBlank() } ?: "Интерфейс №" + route.interfaceIndex, reason)
            }.sortedWith(
                compareBy<PathEvidence> { it.reason.ordinal }
                    .thenByDescending { IpPrefix.parse(it.route.prefix)?.bits ?: 0 }.thenBy { it.adapter }
            )
            return SnapshotPath(evidence, ranking.note(evidence.isEmpty()), evidence.any { it.reason == PathReason.PREFERRED })
        }
    }

    private class Ranking(
        private val mobile: Boolean,
        private val partial: Boolean,
        private val selected: RouteSelection?,
    ) {
        private val winners = selected?.candidates.orEmpty()
        private val bits = winners.firstOrNull()?.prefix?.let { IpPrefix.parse(it)?.bits }

        fun reason(route: ObservedRoute, adapter: ObservedAdapter?, prefix: IpPrefix): PathReason = when {
            !mobile && !route.store.equals("ActiveStore", true) -> PathReason.STORED
            !mobile && route.compartment !in setOf("", "1") -> PathReason.OTHER_CONTEXT
            adapter?.up == false -> PathReason.DOWN
            partial -> PathReason.UNKNOWN
            mobile -> PathReason.VISIBLE
            bits != null && prefix.bits < bits -> PathReason.BROADER
            selected == null || selected.error.isNotBlank() -> PathReason.UNKNOWN
            route !in winners -> PathReason.HIGHER_COST
            winners.size > 1 -> PathReason.TIE
            else -> PathReason.PREFERRED
        }

        fun note(noRoutes: Boolean): String = when {
            partial -> "Снимок неполный. Определить приоритет путей по нему нельзя."
            mobile && noRoutes -> "В видимой части таблицы нет подходящих путей. Android может скрывать другие записи."
            mobile ->
                "Показаны совпадения по адресу в доступных сетях. Android скрывает метрики и часть правил. " +
                    "Какой путь выберет приложение, неизвестно."
            !selected?.error.isNullOrBlank() -> selected.error
            winners.size > 1 -> "Несколько путей с равным приоритетом. Окончательный выбор Windows неизвестен."
            else ->
                "Сначала выбирается самая узкая сеть, затем наименьшая сумма метрик. Расчёт для основного сетевого контекста Windows."
        }
    }
}
