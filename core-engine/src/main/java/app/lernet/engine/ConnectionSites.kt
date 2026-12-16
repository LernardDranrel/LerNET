package app.lernet.engine

import app.lernet.config.model.Profile
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteExitNames
import app.lernet.engine.site.SiteProbeSession
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.withLock

/** Site probes are issued only for a live engine and a stable underlying network. */
class ConnectionSites internal constructor(private val owner: ConnectionController) {
    private val launches = AtomicLong()

    internal fun onStarted() {
        launches.incrementAndGet()
    }

    private fun running(snapshot: ConnectionSnapshot): Boolean =
        owner.native.startedIntent == owner.intentEpoch &&
            snapshot.state == ConnectionState.CONNECTED

    fun context(): SiteContext? {
        val current = owner.snapshot.value
        if (!owner.native.ready || !running(current) || current.cleanup != EngineCleanup.NONE || current.waitingForNetwork) return null
        val network = owner.boost.network() ?: return null
        val platform = owner.platform
        val revision = platform.siteNetworkRevision() ?: return null
        val underlay = platform.siteUnderlay()
        return SiteContext(launches.get(), network, revision, underlay).takeIf {
            platform.siteNetworkRevision() == revision
        }
    }

    fun exitNames(profiles: List<Profile>): SiteExitNames? {
        val current = owner.snapshot.value
        val session = owner.installed
        val launched = current.runningSinceEpochMs
        val id = current.activeProfileId ?: return null
        val tag = session.proxyTag
        if (tag == null || launched == null || !running(current)) return null
        val byId = profiles.associateBy(Profile::id)
        val mainName = owner.names.launchName(id, session) ?: byId[id]?.name ?: return null
        val boostNames = session.boost?.candidates.orEmpty().mapNotNull { candidate ->
            val label = session.labels[candidate.tag] ?: byId[candidate.profileId]
                ?.takeIf { candidate.matches(it.selectedOutbound()) }?.let(owner.names::displayName)
            label?.let { candidate.tag to it }
        }.toMap()
        return SiteExitNames(launched, tag, mainName, boostNames)
    }

    private fun enabled(plan: BoostPlan) = owner.boost.enabled(plan.folderId) && owner.boost.pauseReason(plan) == null

    suspend fun probeSession(profiles: () -> List<Profile>): SiteProbeSession? = owner.mutex.withLock {
        val session = owner.installed
        val current = owner.snapshot.value
        val origin = context() ?: return@withLock null
        val config = current.compiledJson ?: return@withLock null
        val tag = session.proxyTag ?: return@withLock null
        val primaryId = current.activeProfileId ?: return@withLock null
        val plan = session.boost?.takeIf(::enabled)
        val byId = profiles().associateBy(Profile::id)
        val primary = SiteExit(primaryId, owner.names.launchName(primaryId, session) ?: byId[primaryId]?.name ?: "Конфиг VPN")
        val labels = plan?.candidates.orEmpty().mapNotNull { candidate ->
            byId[candidate.profileId]?.takeIf { candidate.matches(it.selectedOutbound()) }?.let {
                it.id to (session.labels[candidate.tag] ?: owner.names.displayName(it))
            }
        }.toMap()
        val candidates = plan?.candidates.orEmpty().associateBy { it.profileId }
        fun available(id: String): Boolean {
            if (context() != origin) return false
            if (id == primaryId) return true
            if (plan == null || !enabled(plan)) return false
            return candidates[id]?.matches(profiles().firstOrNull { it.id == id }?.selectedOutbound()) == true
        }
        SiteProbeSession.installed(
            SiteProbeSession.InstalledVpn(config, current.mode, tag, primary, session.boost, labels),
            origin,
            isStillCurrent = ::available,
            takeBudget = owner.diagnostics::takeBudget,
            packageName = owner.platform.sitePackageName,
        )
    }
}
