package app.lernet.engine.net.observation

/** Explain the snapshot only. Android's unicast records cannot establish a system route or rule priority. */
data class PathEvidence(val route: ObservedRoute, val adapter: String, val reason: PathReason)
enum class PathReason { PREFERRED, TIE, VISIBLE, UNKNOWN, BROADER, HIGHER_COST, DOWN, STORED, OTHER_CONTEXT }

data class SnapshotPath(val rows: List<PathEvidence>, val note: String, val reliable: Boolean) {
    companion object {
        fun inspect(snapshot: NetworkSnapshot, destination: String): SnapshotPath {
            val mobile = snapshot.platform.equals("Android", true)
            val ip = NumericIpAddress.parse(destination)?.routingAddress()
                ?: return SnapshotPath(emptyList(), "Введите IPv4 или IPv6 без схемы и порта.", false)
            val source = snapshot.sources.firstOrNull { it.id == "routes" }
            val partial = source != null && (!source.complete || source.state !in setOf(SourceState.AVAILABLE, SourceState.EMPTY))
            val interfaces = snapshot.adapters.associateBy { it.id }
            val selected = if (mobile || partial) null else NetworkRouteSelection.select(snapshot, destination)
            val winners = selected?.candidates.orEmpty()
            val bits = winners.firstOrNull()?.prefix?.let { IpPrefix.parse(it)?.bits }
            val evidence = snapshot.routes.mapNotNull { route ->
                val prefix = IpPrefix.parse(route.prefix)?.takeIf { it.contains(ip) } ?: return@mapNotNull null
                val adapter = interfaces[route.adapterId]
                val reason = when {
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
                PathEvidence(route, adapter?.name?.takeIf { it.isNotBlank() } ?: "Интерфейс №" + route.interfaceIndex, reason)
            }.sortedWith(compareBy<PathEvidence> { it.reason.ordinal }
                .thenByDescending { IpPrefix.parse(it.route.prefix)?.bits ?: 0 }.thenBy { it.adapter })
            val note = when {
                partial -> "Снимок неполный. Определить приоритет путей по нему нельзя."
                mobile && evidence.isEmpty() -> "В видимой части таблицы нет подходящих путей. Android может скрывать другие записи."
                mobile -> "Показаны совпадения по адресу в доступных сетях. Android скрывает метрики и часть правил. Какой путь выберет приложение, неизвестно."
                !selected?.error.isNullOrBlank() -> selected?.error.orEmpty()
                winners.size > 1 -> "Несколько путей с равным приоритетом. Окончательный выбор Windows неизвестен."
                else -> "Сначала выбирается самая узкая сеть, затем наименьшая сумма метрик. Расчёт для основного сетевого контекста Windows."
            }
            return SnapshotPath(evidence, note, evidence.any { it.reason == PathReason.PREFERRED })
        }
    }
}
