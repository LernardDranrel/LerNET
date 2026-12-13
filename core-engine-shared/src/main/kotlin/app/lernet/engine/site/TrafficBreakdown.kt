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
) {
    val total get() = sumBytes(upload, download)
    companion object {
        fun from(row: SiteObservation, application: String) = TrafficEntry(
            row.id, application, row.address.host, when (row.route) {
                SiteRoute.DIRECT -> "Напрямую"
                SiteRoute.VPN -> "Через VPN"
                SiteRoute.BLOCK -> "Заблокировано"
                SiteRoute.UNKNOWN -> "Выход неизвестен"
            }, row.upload, row.download, row.open, row.startedAtMs,
        )
    }
}

enum class BreakdownBy { APPLICATION, DESTINATION, ROUTE }

data class TrafficGroup(val label: String, val entries: List<TrafficEntry>) {
    val upload = entries.fold(0L) { total, row -> sumBytes(total, row.upload) }
    val download = entries.fold(0L) { total, row -> sumBytes(total, row.download) }
    val total = sumBytes(upload, download)
    val active = entries.count { it.active == true }
    val unknown = entries.count { it.active == null }
    val routes = entries.map { it.route }.distinct()
    val destinations = entries.map { it.destination }.distinct()
    val applications = entries.map { it.application }.distinct()
    val sentWithoutIncoming = entries.count { it.upload > 0 && it.download == 0L }

    fun groups(by: BreakdownBy): List<TrafficGroup> = entries.groupBy { row ->
        when (by) {
            BreakdownBy.APPLICATION -> row.application.trim().ifEmpty { "Программа неизвестна" }
            BreakdownBy.DESTINATION -> row.destination.trim().lowercase().removeSuffix(".").ifEmpty { "Адрес неизвестен" }
            BreakdownBy.ROUTE -> row.route.trim().ifEmpty { "Выход неизвестен" }
        }
    }.map { (key, rows) -> TrafficGroup(key, rows) }
        .sortedWith(compareByDescending<TrafficGroup> { it.total }.thenByDescending { it.entries.size }.thenBy { it.label })
}

private fun sumBytes(a: Long, b: Long): Long {
    val left = a.coerceAtLeast(0)
    return left + b.coerceIn(0, Long.MAX_VALUE - left)
}
