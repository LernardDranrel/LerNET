package app.lernet.engine.boost

import app.lernet.config.model.BoostService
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

enum class BoostPhase { OBSERVING, CHECKING, ONLINE, RESERVE, DEGRADED, BLOCKED, NO_RESERVE, SWITCH_ERROR, PAUSED }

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
    val discovered: List<BoostService> = emptyList(),
)

/** Adapters return null for a skipped or unavailable check, and true only after the core confirms a switch. */
data class BoostAccess(
    val ownsSession: () -> Boolean,
    val enabled: () -> Boolean,
    val network: () -> BoostNetwork?,
    val probe: suspend (BoostCandidate, String) -> BoostProbe?,
    val select: suspend (String, String) -> Boolean,
    val traffic: () -> List<BoostTraffic> = { emptyList() },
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
        val previous = job
        previous?.cancel()
        val ticket = Any()
        owner = if (plan == null) null else identity
        token = ticket
        mutableActivity.value = BoostActivity()
        if (plan != null) job = scope.launch(dispatcher) {
            previous?.join()
            run(ticket, plan, access)
        }
    }

    @Synchronized
    fun detach() {
        owner = null
        token = null
        job?.cancel()
        mutableActivity.value = BoostActivity()
    }

    @Synchronized
    fun reportPaused(pause: BoostPause) {
        detach()
        mutableActivity.value = BoostActivity(folderId = pause.folderId, pauseReason = pause.reason)
    }

    @Volatile private var token: Any? = null

    private suspend fun run(ticket: Any, plan: BoostPlan, access: BoostAccess) {
        val configured = plan.routes.map { ServicePath(it, plan) }
        val learned = LinkedHashMap<String, ServicePath>()
        val auto = plan.automatic
        val routes = auto?.let(::BoostAutoRoutes)
        fun automaticPath(domain: String): ServicePath {
            val service = BoostService("auto-${boostFingerprint(domain)}", domain, listOf(domain), "https://$domain/")
            return ServicePath(BoostServiceRoute(service, ""), plan, automatic = true)
        }
        routes?.selections()?.forEach { (domain, tag) ->
            plan.candidates.firstOrNull { it.tag == tag }?.let { candidate ->
                learned[domain] = automaticPath(domain).apply { accept(ServicePath.Selection(tag, candidate), 0L) }
            }
        }
        var detector: BoostTrafficFailures? = null
        var network: BoostNetwork? = null
        var paused = false
        fun owns() = token === ticket && access.ownsSession()
        fun publish() = publish(ticket, BoostActivity(plan.folderId, network,
            (configured + learned.values).associate { it.route.service.id to it.status },
            discovered = learned.values.map { it.route.service }))
        try {
            while (owns()) {
                val current = access.network()
                if (!access.enabled()) {
                    // Revert new flows to the installed primary, even when the network is down.
                    for (path in configured) {
                        if (!owns()) return
                        if (path.selected?.tag == plan.primary.tag || access.select(path.route.selector, plan.primary.tag)) path.pause()
                        else path.switchError()
                    }
                    if (routes?.clear() != false) learned.clear()
                    else learned.values.forEach(ServicePath::switchError)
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
                    val since = now()
                    configured.forEach { it.newNetwork(since) }
                    learned.values.forEach { it.newNetwork(since) }
                    detector = auto?.let { BoostTrafficFailures(since) }
                    network = current
                    paused = false
                    publish()
                }
                val at = now()
                if (auto != null && routes != null) {
                    val domains = detector?.detect(access.traffic(), at) { domain, outbound ->
                        outbound == (routes.selected(domain) ?: auto.ordinaryTag) &&
                            configured.none { path -> path.route.service.domains.any { domain == it || domain.endsWith(".$it") } }
                    }.orEmpty()
                    for (domain in domains) {
                        val existing = learned[domain]
                        if (existing != null) existing.suspect(at)
                        else {
                            if (learned.size >= MAX_DETECTED_DOMAINS) {
                                val idle = learned.entries.firstOrNull { it.value.isIdle && routes.selected(it.key) == null }
                                if (idle != null) learned.remove(idle.key)
                            }
                            if (learned.size >= MAX_DETECTED_DOMAINS) continue
                            learned[domain] = automaticPath(domain).apply { suspect(at) }
                        }
                    }
                    if (domains.isNotEmpty()) publish()
                }
                val path = (configured + learned.values).minByOrNull { it.nextAt }
                if (path == null || path.nextAt > at) {
                    delay(path?.let { (it.nextAt - at).coerceAtMost(IDLE_MS) } ?: IDLE_MS)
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
                        check.candidate.profileId, current, heard, result.outcome, result.delayMs, check.candidate.fingerprint,
                        automaticDomain = path.route.service.name.takeIf { path.automatic }))
                    if (target != null && owns() && access.enabled() && access.network() == current) {
                        val accepted = if (path.automatic && routes != null) {
                            routes.select(path.route.service.name, target.tag.takeUnless { target.candidate == plan.primary })
                        } else {
                            access.select(path.route.selector, target.tag)
                        }
                        coroutineContext.ensureActive()
                        if (!owns()) return
                        if (accepted) path.accept(target, heard)
                        else {
                            if (path.automatic && routes?.selected(path.route.service.name) == null) {
                                path.accept(ServicePath.Selection(plan.primary.tag, plan.primary), heard)
                            }
                            path.switchError()
                        }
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
        const val MAX_DETECTED_DOMAINS = 128
    }
}

internal class ServicePath(val route: BoostServiceRoute, private val plan: BoostPlan, val automatic: Boolean = false) {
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
    var nextAt = if (automatic) Long.MAX_VALUE else 0L
        private set
    val isIdle: Boolean get() = nextAt == Long.MAX_VALUE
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
        phase = when {
            automatic && selected != plan.primary -> BoostPhase.RESERVE
            automatic -> BoostPhase.OBSERVING
            recovery -> BoostPhase.BLOCKED
            else -> BoostPhase.CHECKING
        }
        scoutAt = now + 15_000L
        nextAt = if (automatic) Long.MAX_VALUE else now
    }

    fun suspect(now: Long) {
        if (!automatic || !isIdle) return
        phase = BoostPhase.CHECKING
        misses = 0
        tried.clear()
        recovery = false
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
        if (!automatic && misses == 0 && phase != BoostPhase.CHECKING && now >= scoutAt && backups.isNotEmpty()) {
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
                    nextAt = if (automatic) Long.MAX_VALUE else now + 30_000L
                } else {
                    misses++
                    phase = BoostPhase.DEGRADED
                    if (automatic || misses >= 2) {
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
                    if (exhausted && automatic) {
                        phase = BoostPhase.NO_RESERVE
                        recovery = false
                        nextAt = Long.MAX_VALUE
                        return null
                    }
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
        nextAt = if (automatic) Long.MAX_VALUE else at + 30_000L
    }

    fun switchError() {
        phase = BoostPhase.SWITCH_ERROR
        if (automatic) nextAt = Long.MAX_VALUE
    }
}
