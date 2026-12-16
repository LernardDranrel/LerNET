package app.lernet.engine

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.policy.BackupHealth
import app.lernet.engine.policy.FolderMeasurements
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.LinkCheck
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.withLock

/** All server and end-to-end samples use the same handshake budget and physical-network generation. */
class ConnectionDiagnostics internal constructor(private val owner: ConnectionController) {
    internal val measurements = FolderMeasurements()
    private val clock = owner.timing.clock
    private val underlayAvailable = owner.platform.underlayAvailable
    private val handshakeBudget = owner.handshakeBudget
    private val healthClockMs get() = owner.timing.monotonicMs()

    /** Server+SNI of every config this session knows, for the handshake budget. */
    internal val keys = ConcurrentHashMap<String, HandshakeKey>()

    /** How long until LerNET may open one more connection to the active server. */
    internal fun activeBudgetWaitMs(): Long = activeKey()?.let { handshakeBudget.waitMs(it, healthClockMs) } ?: 0L

    /** Takes one new connection to the active server from the budget; false = not now. */
    internal fun takeActiveBudget(): Boolean = activeKey()?.let { handshakeBudget.tryTake(it, healthClockMs) } ?: true

    /** How long [key]'s budget still forbids one more new connection (a check of another server). */
    fun budgetWaitMs(key: HandshakeKey): Long = handshakeBudget.waitMs(key, healthClockMs)

    /** Takes one new connection to [key]'s server from the budget; false = not now. */
    fun takeBudget(key: HandshakeKey): Boolean = handshakeBudget.tryTake(key, healthClockMs)

    internal fun activeKey(): HandshakeKey? = owner.snapshot.value.activeOutboundId?.let(keys::get)

    fun folderReadings(profiles: List<Profile>): FolderReadings {
        val indexed = profiles.associateBy { it.selectedOutboundId }
        return measurements.read(clock()) { indexed[it]?.selectedOutbound() }
            .copy(resting = owner.penalties.resting(clock())).remap(indexed.mapValues { it.value.id })
    }

    fun beginMeasurement(outbound: NormalizedOutbound) = measurements.begin(outbound.id, outbound)

    internal fun measuredPath(ticket: FolderMeasurements.Ticket, latencyMs: Long?) =
        underlayAvailable() && measurements.path(ticket, latencyMs, clock())

    /** A selection id can survive both an automatic restart and a credentials or DNS edit. */
    fun ownsLivePath(origin: SimplePathOrigin, source: String?): Boolean =
        origin.live &&
            owner.native.ready &&
            owner.native.startedIntent == origin.session.epoch &&
            owner.native.currentStart?.ticket == origin.session.attempt &&
            source != null &&
            owner.installed.sourceDigest == source &&
            owner.snapshot.value.pathOrigin(owner.intentEpoch) == origin &&
            measurements.generation == origin.network &&
            underlayAvailable()

    suspend fun recordLivePath(
        origin: SimplePathOrigin,
        source: String?,
        ticket: FolderMeasurements.Ticket,
        latencyMs: Long?,
        current: () -> Boolean,
    ): Boolean = owner.mutex.withLock {
        current() && ownsLivePath(origin, source) && measuredPath(ticket, latencyMs)
    }

    fun measuredServer(ticket: FolderMeasurements.Ticket, latencyMs: Long?) {
        if (underlayAvailable()) measurements.server(ticket, BackupHealth(latencyMs != null, latencyMs, clock(), false))
    }

    /** Called only by the explicit full check. The engine rechecks ownership under its own admission lock. */
    suspend fun diagnose(
        profile: Profile,
        defaults: EngineDefaults,
        healthUrl: String = HealthEndpoint.DEFAULT,
        current: () -> Boolean,
    ): Result<Long>? {
        val outbound = profile.selectedOutbound() ?: return null
        val epoch = owner.intentEpoch
        val network = measurements.generation
        fun allowed() = current() && idle(epoch, network)
        if (!allowed()) return null
        val check = beginMeasurement(outbound)
        val config = runCatching { ConfigAssembler.diagnostic(outbound, profile.dnsJson, profile.dnsPolicy, defaults) }
            .getOrElse { return Result.failure(it) }
        val result = HealthEndpoint.saved(healthUrl)?.let { target ->
            probeSample { owner.engine.probeIdle(config, target.url, LinkCheck.TIMEOUT_MS, ::allowed) }
        }
        return result?.takeIf { allowed() }?.map { it.toLong().coerceAtLeast(1L) }?.also { path ->
            measuredPath(check, path.getOrNull())
        }
    }

    private fun idle(epoch: Long, network: Long): Boolean {
        if (owner.intentEpoch != epoch || network != measurements.generation || !underlayAvailable()) return false
        val current = owner.snapshot.value
        return !owner.native.ready &&
            current.cleanup == EngineCleanup.NONE &&
            (current.state == ConnectionState.DISCONNECTED || current.state == ConnectionState.FAILED)
    }

    /** Re-resolve measured exits so editing a member invalidates its old rank. */
    internal suspend fun recentReadings(ids: List<String>, candidates: FolderCandidates): FolderReadings {
        val revisions = measurements.observedIds().intersect(ids.toSet()).associateWith { id ->
            candidates.profile(id)?.selectedOutbound()
        }
        return measurements.read(clock(), revisions::get)
    }
}
