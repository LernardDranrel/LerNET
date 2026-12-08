package app.lernet.engine.boost

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class BoostPhase { CHECKING, ONLINE, RESERVE, DEGRADED, BLOCKED, SWITCH_ERROR, PAUSED }

data class BoostServiceStatus(
    val profileId: String?,
    val phase: BoostPhase,
    val previousCountry: String? = null,
    val country: String? = null,
)

data class BoostActivity(
    val folderId: String? = null,
    val network: BoostNetwork? = null,
    val services: Map<String, BoostServiceStatus> = emptyMap(),
    val pauseReason: String? = null,
)

/** Adapters return null for a skipped or unavailable check, and true only after the core confirms a switch. */
data class BoostAccess(
    val ownsSession: () -> Boolean,
    val enabled: () -> Boolean,
    val network: () -> BoostNetwork?,
    val probe: suspend (BoostCandidate, String) -> BoostProbe?,
    val select: suspend (String, String) -> Boolean,
)

/** One serial scheduler per running core. Flow payloads and DNS policy stay in the native engine. */
class BoostRuntime(
    private val scope: CoroutineScope,
    val journal: BoostJournal = BoostJournal(),
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutableActivity = MutableStateFlow(BoostActivity())
    val activity = mutableActivity.asStateFlow()
    private var job: Job? = null
    @Volatile private var owner: Any? = null

    @Synchronized
    fun attach(identity: Any, plan: BoostPlan?, access: BoostAccess) {
        if (owner == identity && job?.isActive == true) return
        job?.cancel()
        val ticket = Any()
        owner = if (plan == null) null else identity
        token = ticket
        mutableActivity.value = BoostActivity()
        job = plan?.let { scope.launch(dispatcher) { run(ticket, plan, access) } }
    }

    @Synchronized
    fun detach() {
        owner = null
        token = null
        job?.cancel()
        job = null
        mutableActivity.value = BoostActivity()
    }

    @Synchronized
    fun reportPaused(pause: BoostPause) {
        detach()
        mutableActivity.value = BoostActivity(folderId = pause.folderId, pauseReason = pause.reason)
    }

    @Volatile private var token: Any? = null

    private suspend fun run(ticket: Any, plan: BoostPlan, access: BoostAccess) {
        val paths = plan.routes.map { ServicePath(it, plan) }
        var network: BoostNetwork? = null
        var paused = false
        fun owns() = token === ticket && access.ownsSession()
        fun publish() = publish(ticket, BoostActivity(plan.folderId, network,
            paths.associate { it.route.service.id to it.status }))
        try {
            while (owns()) {
                val current = access.network()
                if (!access.enabled()) {
                    // Revert new flows to the installed primary, even when the network is down.
                    for (path in paths) {
                        if (!owns()) return
                        if (path.selected?.tag == plan.primary.tag || access.select(path.route.selector, plan.primary.tag)) path.pause()
                        else path.switchError()
                    }
                    network = current
                    paused = true
                    publish()
                    delay(IDLE_MS)
                    continue
                }
                if (current == null) {
                    network = null
                    publish()
                    delay(IDLE_MS)
                    continue
                }
                if (current != network || paused) {
                    paths.forEach { it.newNetwork(now()) }
                    network = current
                    paused = false
                    publish()
                }
                val at = now()
                val path = paths.minByOrNull { it.nextAt } ?: return
                if (path.nextAt > at) {
                    delay((path.nextAt - at).coerceAtMost(IDLE_MS))
                    continue
                }
                val ranked = path.ranked(journal.observations.value, current, at)
                val check = path.nextCheck(ranked, at)
                val result = access.probe(check.candidate, path.route.service.probeUrl)
                coroutineContext.ensureActive()
                if (!owns() || !access.enabled() || access.network() != current) continue
                val heard = now()
                if (result == null) {
                    path.waitForBudget(heard)
                } else {
                    val target = path.consume(check, result, ranked, heard)
                    journal.record(BoostObservation(plan.folderId, path.route.service.id, path.route.service.probeUrl,
                        check.candidate.profileId, current, heard, result.outcome, result.delayMs, check.candidate.fingerprint))
                    if (target != null && owns() && access.enabled() && access.network() == current) {
                        val accepted = access.select(path.route.selector, target.tag)
                        coroutineContext.ensureActive()
                        if (!owns()) return
                        if (accepted) path.accept(target, heard) else path.switchError()
                    }
                }
                publish()
                delay(BETWEEN_REQUESTS_MS)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            publish(ticket, BoostActivity())
        }
    }

    @Synchronized private fun publish(ticket: Any, state: BoostActivity) {
        if (token === ticket) mutableActivity.value = state
    }

    private companion object {
        const val IDLE_MS = 1_000L
        const val BETWEEN_REQUESTS_MS = 2_500L
    }
}

internal class ServicePath(val route: BoostServiceRoute, private val plan: BoostPlan) {
    data class Check(val candidate: BoostCandidate, val kind: Kind)
    enum class Kind { ACTIVE, BACKUP, RECOVERY }
    data class Selection(val tag: String, val candidate: BoostCandidate?)

    var selected: BoostCandidate? = plan.primary
        private set
    private var anchor = plan.primary
    private var previousCountry: String? = null
    private var phase = BoostPhase.CHECKING
    private var misses = 0
    private var recovery = false
    private val tried = HashSet<String>()
    private var scoutAt = 0L
    private var scoutCursor = 0
    var nextAt = 0L
        private set
    val status get() = BoostServiceStatus(selected?.profileId, phase, previousCountry, selected?.country)

    fun ranked(history: List<BoostObservation>, network: BoostNetwork, at: Long): List<BoostCandidate> {
        val fresh = BoostJournal.recent(history, at).filter {
            it.folderId == plan.folderId && it.serviceId == route.service.id &&
                it.probeUrl == route.service.probeUrl && it.network.id == network.id
        }.groupBy { it.profileId to it.fingerprint }
        val stats = plan.candidates.associateWith { BoostCounts.of(fresh[it.profileId to it.fingerprint].orEmpty()) }
        return plan.candidates.sortedWith(compareBy<BoostCandidate> {
            plan.preferSameCountry && anchor.country != null && it.country != anchor.country
        }.thenByDescending {
            val counts = stats.getValue(it)
            if (counts.attempts >= 5) counts.replies.toDouble() / counts.attempts else 0.5
        }.thenBy { stats.getValue(it).medianMs ?: Int.MAX_VALUE })
    }

    fun newNetwork(now: Long) {
        misses = 0
        tried.clear()
        recovery = selected == null
        phase = if (recovery) BoostPhase.BLOCKED else BoostPhase.CHECKING
        scoutAt = now + 15_000L
        nextAt = now
    }

    fun pause() {
        selected = plan.primary
        anchor = plan.primary
        previousCountry = null
        phase = BoostPhase.PAUSED
    }

    fun nextCheck(ranked: List<BoostCandidate>, now: Long): Check {
        if (recovery) return Check(ranked.firstOrNull { it.tag !in tried } ?: ranked.first(), Kind.RECOVERY)
        val active = requireNotNull(selected)
        val backups = plan.candidates.filter { it != active }
        if (misses == 0 && phase != BoostPhase.CHECKING && now >= scoutAt && backups.isNotEmpty()) {
            return Check(backups[scoutCursor % backups.size], Kind.BACKUP)
        }
        return Check(active, Kind.ACTIVE)
    }

    fun waitForBudget(now: Long) { nextAt = now + 4_000L }

    fun consume(check: Check, probe: BoostProbe, ranked: List<BoostCandidate>, now: Long): Selection? {
        val reply = probe.outcome == BoostOutcome.REPLY
        return when (check.kind) {
            Kind.BACKUP -> {
                scoutCursor++
                scoutAt = now + 120_000L
                nextAt = now + 3_000L
                null
            }
            Kind.ACTIVE -> {
                if (reply) {
                    misses = 0
                    phase = if (selected == plan.primary) BoostPhase.ONLINE else BoostPhase.RESERVE
                    nextAt = now + 30_000L
                } else {
                    misses++
                    phase = BoostPhase.DEGRADED
                    if (misses >= 2) {
                        recovery = true
                        tried.clear()
                        tried += check.candidate.tag
                    }
                    nextAt = now + 3_000L
                }
                null
            }
            Kind.RECOVERY -> when {
                reply -> {
                    nextAt = now + 3_000L
                    Selection(check.candidate.tag, check.candidate)
                }
                else -> {
                    tried += check.candidate.tag
                    val exhausted = ranked.all { it.tag in tried }
                    nextAt = now + if (exhausted) 30_000L else 3_000L
                    if (exhausted) tried.clear()
                    if (exhausted && selected != null) Selection(plan.blockedTag, null) else null
                }
            }
        }
    }

    fun accept(selection: Selection, at: Long) {
        val candidate = selection.candidate
        if (candidate == null) {
            selected = null
            phase = BoostPhase.BLOCKED
            recovery = true
        } else {
            previousCountry = anchor.country
            selected = candidate
            anchor = candidate
            phase = if (candidate == plan.primary) BoostPhase.ONLINE else BoostPhase.RESERVE
            recovery = false
        }
        tried.clear()
        misses = 0
        nextAt = at + 30_000L
    }

    fun switchError() { phase = BoostPhase.SWITCH_ERROR }
}
