package app.lernet.desktop

import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.site.RequestEndpoint
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.TransferMark
import app.lernet.engine.site.observedExitName
import app.lernet.engine.site.observedRoute
import app.lernet.engine.site.transferMark
import app.lernet.engine.text.JournalWords

internal fun journalRoute(row: LiveConnection) = observedRoute(
    row.chains,
    known = if (row.primaryViaVpn) SiteRoute.VPN else SiteRoute.UNKNOWN
)

/** An internal selector can be present in a chain that ended directly or at a reject rule. */
internal fun LiveConnection.atLaunch(session: WindowsSimpleConnection, mainTag: String?): LiveConnection {
    val external = !LocalListeners.isAppTraffic(inbound) &&
        when (journalRoute(this)) {
            SiteRoute.DIRECT, SiteRoute.BLOCK -> false
            SiteRoute.UNKNOWN, SiteRoute.VPN -> true
        }
    val primary = external && !mainTag.isNullOrBlank() && mainTag in chains
    val fallback = if (primary) session.names[session.profileId] else null
    val name = if (external) observedExitName(session.boostNames, chains, fallback) else null
    return copy(id = "${session.nativeAttempt}:$id", primaryViaVpn = primary, observedExit = name)
}

internal fun journalSilent(row: LiveConnection) =
    transferMark(journalRoute(row), row.active.takeUnless { row.observationEnded }, row.upload, row.download) == TransferMark.SILENT

internal fun LiveConnection.siteObservation(): SiteObservation? {
    if (LocalListeners.isAppTraffic(inbound)) return null
    val endpoint = RequestEndpoint.fromCore(destination)
    val address = SiteAddress.parse(host.ifBlank { endpoint.host }) ?: return null
    val route = journalRoute(this)
    return SiteObservation(
        id, address, route,
        observedExit
            ?: chains.takeIf(List<String>::isNotEmpty)?.joinToString(" → ", transform = JournalWords::kernel),
        rule.takeIf(String::isNotBlank)?.let(JournalWords::kernel), startedAt.takeIf { it > 0L }, upload, download,
        active.takeUnless { observationEnded }, chains, port.takeIf { it in 1..65535 } ?: endpoint.port.takeIf { it > 0 },
        network.takeIf(String::isNotBlank)?.uppercase(), observedExit
    )
}
