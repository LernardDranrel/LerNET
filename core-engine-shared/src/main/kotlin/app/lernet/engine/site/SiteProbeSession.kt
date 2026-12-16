package app.lernet.engine.site

import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.compile.SiteProbeAccounts
import app.lernet.engine.policy.HandshakeKey
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.policy.PolicySimulationInput
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class SiteExit(val id: String, val name: String, val country: String? = null)

data class SiteContext(
    val launch: Long,
    val network: BoostNetwork,
    val networkRevision: Long,
    val underlay: ConnectionNetworkFacts? = null,
)

interface SiteCheckSession {
    val context: SiteContext
    val primary: SiteExit
    val reserves: List<SiteExit>
    fun route(address: SiteAddress): SiteRoute
    fun canMeasure(address: SiteAddress, projected: SiteRoute = route(address)): Boolean = projected == SiteRoute.VPN
    fun current(exitId: String): Boolean

    /** Stage callbacks can arrive on the HTTP client's worker thread. */
    suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit = {}): SiteReading
}

/** Supplies capabilities tied to the installed config and its underlying network. */
class SiteProbeSession private constructor(
    override val context: SiteContext,
    override val primary: SiteExit,
    override val reserves: List<SiteExit>,
    private val routePolicy: SiteRoutePolicy,
    private val requestContext: PolicySimulationInput,
    private val paths: Map<String, Path>,
    private val isStillCurrent: (String) -> Boolean,
    private val takeBudget: (HandshakeKey) -> Boolean,
) : SiteCheckSession {
    override fun route(address: SiteAddress): SiteRoute {
        if (address.httpsUrl == null || !current(primary.id)) return SiteRoute.UNKNOWN
        return routePolicy.assess(requestContext.copy(domain = address.host))
    }

    override fun current(exitId: String): Boolean = (exitId == primary.id || exitId in paths) && isStillCurrent(exitId)

    override fun canMeasure(address: SiteAddress, projected: SiteRoute): Boolean =
        primary.id in paths && address.httpsUrl != null && current(primary.id) && projected == SiteRoute.VPN

    override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading = coroutineScope {
        val path = paths[exitId]
        if (path == null || !current(exitId) || !canMeasure(address)) {
            return@coroutineScope SiteReading(SiteProbeOutcome.UNAVAILABLE)
        }
        if (!takeBudget(path.server)) return@coroutineScope SiteReading(SiteProbeOutcome.DEFERRED)
        val request = async {
            if (current(exitId)) client.measure(path.access, address, onStage) else SiteReading(SiteProbeOutcome.UNAVAILABLE)
        }
        val invalidated = async {
            while (current(exitId)) delay(100)
            SiteReading(SiteProbeOutcome.UNAVAILABLE)
        }
        try {
            select {
                request.onAwait { reading -> if (current(exitId)) reading else SiteReading(SiteProbeOutcome.UNAVAILABLE) }
                invalidated.onAwait { reading -> reading }
            }
        } finally {
            request.cancel()
            invalidated.cancel()
        }
    }

    private data class Path(val access: LocalProxyAccess, val server: HandshakeKey)

    /** Values captured from the same running VPN. Never reconstruct probe routes from a newer library snapshot. */
    class InstalledVpn(
        val config: String,
        val mode: RunMode,
        val primaryTag: String,
        val primary: SiteExit,
        val boost: BoostPlan?,
        val reserveLabels: Map<String, String>,
    )

    companion object {
        private val client = SiteProbeClient()

        fun installed(
            vpn: InstalledVpn,
            context: SiteContext,
            isStillCurrent: (String) -> Boolean,
            takeBudget: (HandshakeKey) -> Boolean,
            processName: String? = null,
            packageName: String? = null,
        ): SiteProbeSession? {
            val primary = vpn.primary
            val server = mainServer(vpn.config, vpn.primaryTag) ?: return null
            val selectors = vpn.boost?.routes.orEmpty().mapTo(HashSet()) { it.selector }
            val policy = SiteRoutePolicy.read(vpn.config, vpn.mode, vpn.primaryTag, selectors) ?: return null
            val candidates = vpn.boost?.candidates.orEmpty().drop(1)
            val measurementTags = candidates.mapTo(hashSetOf(vpn.primaryTag)) { it.tag }
            val accounts = SiteProbeAccounts.fromInstalled(vpn.config, measurementTags)
            val paths = mutableMapOf<String, Path>()
            accounts[vpn.primaryTag]?.let { paths[primary.id] = Path(it, server) }
            val reserves = candidates.mapNotNull { candidate ->
                val label = vpn.reserveLabels[candidate.profileId] ?: return@mapNotNull null
                val login = accounts[candidate.tag]?.takeIf { primary.id in paths } ?: return@mapNotNull null
                val candidateServer = candidate.handshake ?: return@mapNotNull null
                if (candidate.profileId in paths) return@mapNotNull null
                paths[candidate.profileId] = Path(login, candidateServer)
                SiteExit(candidate.profileId, label, candidate.country)
            }
            val requestContext = PolicySimulationInput(
                processName = processName, packageName = packageName,
                network = "tcp", protocol = "tls", destinationPort = 443,
                connection = context.underlay ?: ConnectionNetworkFacts(), connectionObserved = context.underlay != null
            )
            return SiteProbeSession(context, primary, reserves, policy, requestContext, paths, isStillCurrent, takeBudget)
        }

        private fun mainServer(config: String, tag: String): HandshakeKey? {
            val root = runCatching { Json.parseToJsonElement(config) as? JsonObject }.getOrNull() ?: return null
            val outbound = (root["outbounds"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .singleOrNull { it["tag"] == JsonPrimitive(tag) } ?: return null
            return HandshakeKey.fromOutbound(outbound)
        }
    }
}
