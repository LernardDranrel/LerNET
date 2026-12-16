package app.lernet.ui.diag

import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveVia
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.TransferMark
import app.lernet.engine.site.observedRoute
import app.lernet.engine.site.transferMark
import app.lernet.engine.text.JournalWords

internal fun LiveConn.journalRoute() = observedRoute(
    routeChain, outbound,
    when (via) {
        LiveVia.DIRECT -> SiteRoute.DIRECT
        LiveVia.PROXY -> SiteRoute.VPN
        LiveVia.OTHER -> SiteRoute.UNKNOWN
    }
)

internal fun LiveConn.journalSilent() =
    transferMark(journalRoute(), observedOpen, uplink, downlink) == TransferMark.SILENT

private val LiveConn.observedOpen get() = (status == LiveConnStatus.OPEN).takeUnless { status == LiveConnStatus.UNOBSERVED }

internal fun LiveConn.siteObservation(): SiteObservation? {
    if (LocalListeners.isAppTraffic(inbound)) return null
    val address = SiteAddress.parse(domain?.takeIf(String::isNotBlank) ?: destHost) ?: return null
    val route = journalRoute()
    return SiteObservation(
        id, address, route, observedExit ?: outbound.takeIf(String::isNotBlank)?.let(JournalWords::kernel),
        rule?.takeIf(String::isNotBlank)?.let(JournalWords::kernel), createdAt.takeIf { it > 0L },
        uplink, downlink, observedOpen, (routeChain + outbound).filter(String::isNotBlank).distinct(),
        destPort.takeIf { it in 1..65535 }, transport?.takeIf(String::isNotBlank)?.uppercase(), observedExit
    )
}
