package app.lernet.engine

import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostOmissions
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficWindow
import app.lernet.engine.live.LiveConn
import kotlinx.coroutines.flow.update

/** Only observed user HTTPS can feed automatic Boost. A gap must not manufacture failed requests. */
internal class ConnectionBoostTraffic(private val owner: ConnectionController) {
    private val clock = owner.clock
    private val boost = owner.boost
    private val boostRuntime = boost.runtime
    private val traffic = BoostTrafficWindow()

    fun clear() = traffic.clear()
    fun beginSession() = traffic.beginSession()
    fun interrupt() = traffic.interrupt()

    private fun accepting(plan: BoostPlan?): Boolean {
        if (!owner.native.ready || plan?.automatic == null) return false
        return boost.enabled(plan.folderId) && boostRuntime?.activity?.value?.pauseReason == null && owner.underlayAvailable()
    }

    fun observe(plan: BoostPlan?, flows: List<LiveConn>, reset: Boolean) {
        if (!accepting(plan)) {
            traffic.clear()
            traffic.update(emptyList(), clock(), reset = reset)
            return
        }
        val now = clock()
        val omitted = BoostOmissions(now)
        traffic.update(
            flows.mapNotNull { flow ->
                BoostTraffic.userHttps(
                    flow.id,
                    BoostTraffic.Route(
                        flow.domain ?: flow.destHost, flow.destPort, flow.transport, flow.inbound, flow.outbound
                    ),
                    flow.createdAt, flow.closedAt, flow.uplink, flow.downlink, omitted
                )
            },
            now, reset = reset, excluded = omitted
        )
    }

    fun start() {
        owner.installed.pause?.let {
            boostRuntime?.reportPaused(it)
            return
        }
        val plan = owner.installed.boost ?: run {
            boostRuntime?.retireRoutes()
            return
        }
        val epoch = owner.intentEpoch
        boostRuntime?.attach(
            epoch, plan,
            BoostAccess(
                ownsSession = { owner.intentEpoch == epoch && owner.native.ready },
                enabled = { boost.enabled(plan.folderId) },
                pauseReason = { boost.pauseReason(plan) },
                network = boost.network,
                probe = { candidate, url ->
                    if (candidate.handshake?.let(owner.diagnostics::takeBudget) == false) {
                        null
                    } else {
                        owner.engine.probeBoost(candidate.tag, url, 5_000)
                    }
                },
                select = { selector, tag -> owner.engine.selectBoost(selector, tag) },
                traffic = { traffic.sample(clock) },
                networkRevision = { owner.diagnostics.measurements.generation },
            )
        )
    }
}
