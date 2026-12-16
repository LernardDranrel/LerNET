package app.lernet.ui.controls

import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.RouteTestSeries

/** Scope this to the board owner. Neither destinations nor compiled rules go to disk. */
class PcbProbeMemory {
    internal var text = ""
    internal var country = ""
    internal var transport = ""
    internal var owner = ""
    internal var network: ConnectionNetworkSelector? = null
    internal var last: Map<PolicySimulationInput, PolicyRoutePreview> = emptyMap()
    internal var labels: Map<PolicySimulationInput, String> = emptyMap()
    var selected: String? = null
        internal set

    internal fun parameters() = ProbeParameters(text, country, network, transport, owner)

    internal fun record(input: ProbeParameters, source: PcbProbeSource, list: List<RouteTestSeries.Result>) {
        text = input.destination
        country = input.country
        network = input.selector
        owner = if (source.platform == RoutePlatform.WINDOWS) input.owner else input.owner.trim()
        transport = input.transport
        last = list.associate { it.destination.input to it.preview }
        labels = list.associate { it.destination.input to probeStatus(it.preview, source.catalog) }
    }

    internal fun clear() {
        text = ""
        country = ""
        transport = ""
        owner = ""
        network = null
        last = emptyMap()
        labels = emptyMap()
        selected = null
    }
}
