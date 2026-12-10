package app.lernet.desktop

import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.text.JournalWords

internal fun LiveConnection.siteObservation(): SiteObservation? {
    if (LocalListeners.isAppTraffic(inbound)) return null
    val destinationHost = destination.removeSuffix(":$port").takeIf { port in 1..65535 } ?: destination
    val address = SiteAddress.parse(host.ifBlank { destinationHost }) ?: return null
    val route = when {
        chains.isEmpty() -> SiteRoute.UNKNOWN
        journalRoute(this) == JournalRoute.DIRECT -> SiteRoute.DIRECT
        journalRoute(this) == JournalRoute.BLOCK -> SiteRoute.BLOCK
        else -> SiteRoute.VPN
    }
    return SiteObservation(id, address, route, chains.takeIf(List<String>::isNotEmpty)?.joinToString(" → ", transform = JournalWords::kernel),
        rule.takeIf(String::isNotBlank)?.let(JournalWords::kernel), startedAt.takeIf { it > 0L }, upload, download, active, chains)
}
