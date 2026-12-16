package app.lernet.engine.site

/** Aggregate only what survived the journal's active filters. Neither missing bytes nor silence imply failure. */
data class TrafficEntry(
    val id: String,
    val application: String,
    val destination: String,
    val route: String,
    val upload: Long,
    val download: Long,
    val active: Boolean?,
    val startedAtMs: Long?,
    val policyRevision: Long? = null,
    val failed: Boolean = false,
    val blocked: Boolean = false,
    val countersKnown: Boolean = true,
) {
    val total get() = if (countersKnown) sumBytes(upload, download) else 0
    val silent get() = !blocked && !failed && countersKnown && active == false && upload > 0 && download == 0L
    companion object {
        fun from(row: SiteObservation, application: String) = TrafficEntry(
            row.id, application, row.address.host,
            when (row.route) {
                SiteRoute.DIRECT -> "Напрямую"
                SiteRoute.VPN -> row.observedExit?.takeIf(String::isNotBlank) ?: "Через VPN"
                SiteRoute.BLOCK -> "Заблокировано"
                SiteRoute.UNKNOWN -> "Выход неизвестен"
            },
            row.upload, row.download, row.open, row.startedAtMs, blocked = row.route == SiteRoute.BLOCK,
        )
    }
}

enum class BreakdownBy { APPLICATION, DESTINATION, ROUTE, REVISION }

data class TrafficGroup(val label: String, val entries: List<TrafficEntry>) {
    val upload = entries.fold(0L) { total, row -> if (row.countersKnown) sumBytes(total, row.upload) else total }
    val download = entries.fold(0L) { total, row -> if (row.countersKnown) sumBytes(total, row.download) else total }
    val total = sumBytes(upload, download)
    val active = entries.count { it.active == true }
    val unknown = entries.count { it.active == null }
    val routes = entries.map { it.route }.distinct()
    val destinations = entries.map { it.destination }.distinct()
    val applications = entries.map { it.application }.distinct()
    val missingCounters = entries.count { !it.countersKnown }
    val sentWithoutIncoming = entries.count { !it.blocked && it.countersKnown && it.upload > 0 && it.download == 0L }
    val silent = entries.count { it.silent }
    val failures = entries.count { it.failed && !it.blocked }
    val blocks = entries.count { it.blocked }
    val dimensions get() = BreakdownBy.entries.filter { by ->
        by != BreakdownBy.REVISION || entries.any { it.policyRevision != null }
    }

    fun groups(by: BreakdownBy): List<TrafficGroup> = entries.groupBy { row ->
        when (by) {
            BreakdownBy.APPLICATION -> row.application.trim().ifEmpty { "Программа неизвестна" }
            BreakdownBy.DESTINATION -> row.destination.trim().lowercase().removeSuffix(".").ifEmpty { "Адрес неизвестен" }
            BreakdownBy.ROUTE -> row.route.trim().ifEmpty { "Выход неизвестен" }
            BreakdownBy.REVISION -> row.policyRevision?.let { "Версия $it" } ?: "Версия неизвестна"
        }
    }.map { (key, rows) -> TrafficGroup(key, rows) }
        .sortedWith(compareByDescending<TrafficGroup> { it.total }.thenByDescending { it.entries.size }.thenBy { it.label })
}

private fun sumBytes(a: Long, b: Long): Long {
    val left = a.coerceAtLeast(0)
    return left + b.coerceIn(0, Long.MAX_VALUE - left)
}
