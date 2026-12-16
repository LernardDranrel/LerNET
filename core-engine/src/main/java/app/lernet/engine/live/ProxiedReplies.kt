package app.lernet.engine.live

import app.lernet.engine.policy.FlowSample
import app.lernet.engine.policy.ProxiedTraffic

/**
 * Counts replies that came back through the VPN exit only. Direct connections (sites the rules
 * send past the tunnel) never count: their bytes prove nothing about the config.
 */
class ProxiedReplies {
    private var counters = ProxiedTraffic()

    val total: Long get() = counters.receivedUpdates
    val uplinkTotal: Long get() = counters.uplink

    fun observe(reset: Boolean, rows: List<LiveConn>, baseline: Boolean = false): Boolean =
        observeSamples(reset, rows.map { it.trafficSample() }, baseline)

    internal fun observeSamples(reset: Boolean, samples: List<FlowSample>, baseline: Boolean): Boolean {
        val before = total
        counters.observe(samples, complete = reset, baseline = baseline)
        return total > before
    }

    fun clear() = counters.clear()

    fun newSession() {
        counters = ProxiedTraffic()
    }
}

internal fun LiveConn.trafficSample() = FlowSample(
    id, via == LiveVia.PROXY, uplink, downlink,
    status == LiveConnStatus.OPEN, createdAt
)
