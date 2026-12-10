package app.lernet.ui.diag

import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.text.JournalWords
import app.lernet.ui.routes.RouteTone

internal fun LiveConn.siteObservation(): SiteObservation? {
    if (LocalListeners.isAppTraffic(inbound)) return null
    val address = SiteAddress.parse(domain?.takeIf(String::isNotBlank) ?: destHost) ?: return null
    val route = when {
        outbound.isBlank() && routeChain.isEmpty() -> SiteRoute.UNKNOWN
        journalTone(this) == RouteTone.DIRECT -> SiteRoute.DIRECT
        journalTone(this) == RouteTone.BLOCK -> SiteRoute.BLOCK
        else -> SiteRoute.VPN
    }
    return SiteObservation(id, address, route, outbound.takeIf(String::isNotBlank)?.let(JournalWords::kernel),
        rule?.takeIf(String::isNotBlank)?.let(JournalWords::kernel), createdAt.takeIf { it > 0L },
        uplink, downlink, status == LiveConnStatus.OPEN, (routeChain + outbound).filter(String::isNotBlank).distinct())
}
