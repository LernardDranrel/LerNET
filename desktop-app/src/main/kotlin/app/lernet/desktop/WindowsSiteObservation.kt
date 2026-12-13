package app.lernet.desktop

import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.observedRoute
import app.lernet.engine.site.transferMark
import app.lernet.engine.site.TransferMark
import app.lernet.engine.text.JournalWords

internal fun journalRoute(row: LiveConnection) = observedRoute(row.chains,
    known = if (row.primaryViaVpn) SiteRoute.VPN else SiteRoute.UNKNOWN)

internal fun journalSilent(row: LiveConnection) =
    transferMark(journalRoute(row), row.active, row.upload, row.download) == TransferMark.SILENT

internal fun LiveConnection.siteObservation(): SiteObservation? {
    if (LocalListeners.isAppTraffic(inbound)) return null
    val destinationHost = destination.removeSuffix(":$port").takeIf { port in 1..65535 } ?: destination
    val address = SiteAddress.parse(host.ifBlank { destinationHost }) ?: return null
    val route = journalRoute(this)
    return SiteObservation(id, address, route, chains.takeIf(List<String>::isNotEmpty)?.joinToString(" → ", transform = JournalWords::kernel),
        rule.takeIf(String::isNotBlank)?.let(JournalWords::kernel), startedAt.takeIf { it > 0L }, upload, download, active, chains,
        port.takeIf { it in 1..65535 }, network.takeIf(String::isNotBlank)?.uppercase())
}
