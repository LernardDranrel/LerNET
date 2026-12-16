package app.lernet.engine

import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveVia
import app.lernet.engine.site.SiteProbeTraffic
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.observedExitName
import app.lernet.engine.site.observedRoute

/** Classify a whole native delta against one launch, including the names installed with it. */
internal class ConnectionTraffic(
    private val primary: String?,
    private val name: String?,
    private val labels: Map<String, String>,
) {
    val main = mutableListOf<LiveConn>()

    fun describe(row: LiveConn): LiveConn? {
        if (SiteProbeTraffic.isConnection(row.inbound, row.outbound, row.routeChain)) return null
        return when {
            row.usesPrimary(primary) -> {
                val exit = if (labels.isEmpty()) name else observedExitName(labels, row.routeChain + row.outbound, name)
                row.copy(via = LiveVia.PROXY, observedExit = exit).also { main += it }
            }
            labels.isEmpty() || row.via == LiveVia.DIRECT -> row
            observedRoute(row.routeChain, row.outbound) in setOf(SiteRoute.DIRECT, SiteRoute.BLOCK) -> row
            else -> {
                val label = observedExitName(labels, row.routeChain + row.outbound)
                if (label == null) row else row.copy(via = LiveVia.PROXY, observedExit = label)
            }
        }
    }
}

internal fun LiveConn.usesPrimary(tag: String?): Boolean {
    if (LocalListeners.isAppTraffic(inbound) || via == LiveVia.DIRECT) return false
    if (outbound.startsWith(LiveVia.STANDBY_TAG_PREFIX) && outbound != tag) return false
    if (tag.isNullOrBlank()) return via == LiveVia.PROXY
    val matches = outbound == tag || tag in routeChain
    return matches && observedRoute(routeChain, outbound) !in setOf(SiteRoute.DIRECT, SiteRoute.BLOCK)
}
