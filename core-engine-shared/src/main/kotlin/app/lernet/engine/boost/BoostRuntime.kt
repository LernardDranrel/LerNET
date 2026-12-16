package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderConnection
import java.nio.file.Path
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class BoostPhase { OBSERVING, CHECKING, ONLINE, RESERVE, DEGRADED, BLOCKED, NO_RESERVE, SWITCH_ERROR, PAUSED }

data class BoostServiceStatus(
    val profileId: String?,
    val phase: BoostPhase,
    val previousCountry: String? = null,
    val country: String? = null,
    val waiting: Boolean = false,
)

/** Snapshot of effective preferences. No credentials or native control identifiers. */
data class BoostInstallation(
    val services: List<BoostService>,
    val automatic: Boolean,
    val preferSameCountry: Boolean,
    val countries: Map<String, String?>,
    val memberIds: Set<String> = emptySet(),
    val fingerprints: Map<String, String> = emptyMap(),
    val primaryId: String? = null,
) {
    fun matches(settings: FolderConnection, currentIds: Set<String>? = null) =
        settings.boost.enabled &&
            automatic == settings.boost.discoversDomains &&
            (currentIds == null || memberIds.isEmpty() || memberIds == currentIds) &&
            services == settings.boost.services &&
            preferSameCountry == settings.boost.preferSameCountry &&
            countries.all { (id, country) -> settings.countries[id] == country }
}

data class BoostActivity(
    val folderId: String? = null,
    val network: BoostNetwork? = null,
    val services: Map<String, BoostServiceStatus> = emptyMap(),
    val pauseReason: String? = null,
    val discovered: List<BoostService> = emptyList(),
    val traffic: BoostTrafficCounts? = null,
    val coverage: BoostCoverage? = null,
    val installed: BoostInstallation? = null,
    val resetFailed: Boolean = false,
    val expiredChecks: Long = 0,
    val skippedChecks: Long = 0,
) {
    val serviceSummary: BoostServiceSummary get() = BoostServiceSummary(services.values)

    /** A notification never needs browsing destinations, network names or profile identifiers. */
    fun summary(): String? = when {
        folderId == null -> null
        resetFailed -> "Boost · не снято прежнее правило"
        pauseReason != null -> "Boost приостановлен"
        network == null -> "Boost · ждём сеть"
        else -> runningSummary()
    }

    private fun runningSummary(): String {
        val group = serviceSummary
        val notice = group.description
        return when {
            notice != null -> "Boost · $notice"
            coverage?.feed == BoostFeedState.SUBSCRIBING -> "Boost · подключаем счётчик"
            coverage?.feed == BoostFeedState.RESTORING -> "Boost · восстанавливаем наблюдение"
            traffic != null && traffic.evaluated > 0 -> "Boost · с ответом ${traffic.replied} из ${traffic.evaluated}"
            group.allOnline -> "Boost · сервисы отвечают"
            else -> "Boost · наблюдаем"
        }
    }
}

/** Adapters return null for a skipped or unavailable check, and true only after the core confirms a switch. */
data class BoostAccess(
    val ownsSession: () -> Boolean,
    val enabled: () -> Boolean,
    val network: () -> BoostNetwork?,
    val probe: suspend (BoostCandidate, String) -> BoostProbe?,
    val select: suspend (String, String) -> Boolean,
    val traffic: () -> BoostTrafficSample = { BoostTrafficSample(emptyList()) },
    val networkRevision: () -> Long = { 0L },
    val pauseReason: () -> String? = { null },
)

/** One serial scheduler per running core. Flow payloads and DNS policy stay in the native engine. */
class BoostRuntime(
    private val scope: CoroutineScope,
    journal: BoostJournal? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ruleDirectory: Path? = null,
) {
    val journal: BoostJournal = journal ?: BoostJournal(now = now)
    private val files = ruleDirectory?.let(::BoostRuleStorage)
    private val mutableActivity = MutableStateFlow(BoostActivity())
    val activity = mutableActivity.asStateFlow()
    val history = BoostTrafficHistory()
    val inspection = BoostTrafficInspection(now, dispatcher)
    fun nowMs(): Long = now()

    suspend fun forgetHistory(folderId: String): Boolean = withContext(dispatcher) {
        if (!journal.clear(folderId)) return@withContext false
        // Hide pending connections first so a delayed verdict cannot recreate a cleared minute.
        inspection.forget(folderId)
        history.clear(folderId)
        true
    }
    private data class AutomaticNetwork(val routes: BoostAutoPlan, val id: String, val generation: Long)

    // A native call can outlive cancellation. Serialise retries and retirement even
    // when several intermediate observers are cancelled before acquiring the lock.
    private val observer = Mutex()
    private var automaticNetwork: AutomaticNetwork? = null
    private var job: Job? = null

    @Volatile private var owner: Any? = null

    @Synchronized
    fun attach(identity: Any, plan: BoostPlan?, access: BoostAccess) {
        if (owner == identity && job?.isActive == true) return
        job?.cancel()
        val ticket = Any()
        owner = if (plan == null) null else identity
        token = ticket
        inspection.close()
        mutableActivity.value = BoostActivity()
        if (plan != null) {
            job = scope.launch(dispatcher) {
                observer.withLock {
                    if (token !== ticket || !access.ownsSession()) return@withLock
                    files?.replace(plan.automatic, now())
                    Observation(ticket, plan, access).run()
                }
            }
        }
    }

    /** A terminal stop or an acknowledged non-Boost launch. A native retry uses detach() only. */
    @Synchronized
    fun retireRoutes(): Job? {
        detach()
        val storage = files ?: return null
        val ticket = Any()
        token = ticket
        val cleanup = scope.launch(dispatcher) {
            observer.withLock {
                if (token === ticket) {
                    automaticNetwork = null
                    storage.replace(null, now())
                }
            }
        }
        job = cleanup
        return cleanup
    }

    @Synchronized
    fun detach() {
        owner = null
        token = null
        job?.cancel()
        inspection.close()
        mutableActivity.value = BoostActivity()
    }

    @Synchronized
    fun reportPaused(pause: BoostPause) {
        retireRoutes()
        mutableActivity.value = BoostActivity(folderId = pause.folderId, pauseReason = pause.reason)
    }

    @Volatile private var token: Any? = null

    private enum class ReplyEffect { NONE, UPDATED, SWITCH_CANCELLED }

    /** All mutable path and network state belongs to this one serialized native attachment. */
    private inner class Observation(private val ticket: Any, private val plan: BoostPlan, private val access: BoostAccess) {
        private val configured = plan.routes.map { ServicePath(it, plan) }
        private val learned = LinkedHashMap<String, ServicePath>()
        private val auto = plan.automatic
        private val routes = auto?.let(::BoostAutoRoutes)
        private val installed = BoostInstallation(
            plan.routes.map { it.service }, auto != null, plan.preferSameCountry,
            plan.candidates.associate { it.profileId to it.country }, plan.memberIds,
            plan.candidates.associate { it.profileId to it.fingerprint }, plan.candidates.firstOrNull()?.profileId,
        )
        private val exits = plan.candidates.associate { it.tag to BoostRevision(it.profileId, it.fingerprint) }.toMutableMap()
        private var detector: BoostTrafficFailures? = null
        private var network: BoostNetwork? = null
        private var revision: Long? = null
        private var pausedFor: String? = null
        private var resetFailed = false
        private var expiredChecks = 0L
        private var skippedChecks = 0L

        suspend fun run() {
            var failure: String? = null
            try {
                restore()
                while (owns()) poll()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = "Наблюдение прервано. Переподключитесь, чтобы возобновить проверки."
            } finally {
                publish(ticket, failure?.let { BoostActivity(folderId = plan.folderId, pauseReason = it) } ?: BoostActivity())
            }
        }

        private fun restore() {
            if (automaticNetwork?.routes != auto) automaticNetwork = null
            if (auto != null) exits[auto.ordinaryTag] = exits.getValue(plan.primary.tag)
            routes?.selections()?.forEach { (domain, tag) ->
                plan.candidates.firstOrNull { it.tag == tag }?.let { candidate ->
                    learned[domain] = automaticPath(domain).apply { accept(ServicePath.Selection(tag, candidate), 0L) }
                }
            }
        }

        private fun automaticPath(domain: String): ServicePath {
            val service = BoostService("auto-${boostFingerprint(domain)}", domain, listOf(domain), "https://$domain/")
            return ServicePath(BoostServiceRoute(service, ""), plan, automatic = true)
        }

        private fun owns() = token === ticket && access.ownsSession()
        private fun reason() = if (!access.enabled()) BoostSource.OFF else access.pauseReason()
        private fun stillHere() = owns() && reason() == null && access.network() == network && access.networkRevision() == revision

        private fun report(checking: ServicePath? = null) {
            val running = pausedFor == null && !resetFailed && network != null
            val reason = if (resetFailed) {
                "Прежний маршрут может оставаться активным. Повторяем сброс. Чтобы снять все правила Boost сразу, переподключитесь."
            } else {
                pausedFor
            }
            publish(
                ticket,
                BoostActivity(
                    plan.folderId, network,
                    (configured + learned.values).associate { path ->
                        val status = path.status
                        val pending = path.automatic && path !== checking && status.phase == BoostPhase.CHECKING
                        path.route.service.id to if (pending) status.copy(waiting = true) else status
                    },
                    pauseReason = reason, discovered = learned.values.map { it.route.service },
                    traffic = detector?.counts?.takeIf { running }, coverage = detector?.coverage?.takeIf { running },
                    installed = installed, resetFailed = resetFailed,
                    expiredChecks = expiredChecks, skippedChecks = skippedChecks,
                ),
                detector, exits,
            )
        }

        private suspend fun poll() {
            val current = access.network()
            val generation = access.networkRevision()
            val invalid = reason()
            when {
                invalid != null -> {
                    pause(current, invalid)
                    delay(IDLE_MS)
                }
                current == null -> {
                    // Remove the override while offline, before user traffic can resume.
                    resetFailed = !clearLearned()
                    network = null
                    detector = null
                    report()
                    delay(IDLE_MS)
                }
                !enter(current, generation) -> delay(IDLE_MS)
                else -> checkNext(current)
            }
        }

        private fun clearLearned(): Boolean {
            if (routes?.clear() == false) {
                learned.values.forEach(ServicePath::switchError)
                return false
            }
            learned.clear()
            expiredChecks = 0
            skippedChecks = 0
            automaticNetwork = null
            return true
        }

        private suspend fun pause(current: BoostNetwork?, invalid: String) {
            if (!resetFailed && pausedFor == invalid && network == current) return
            resetFailed = false
            for (path in configured) {
                if (!owns()) return
                if (path.selected?.tag == plan.primary.tag || select(path.route.selector, plan.primary.tag)) {
                    path.pause()
                } else {
                    path.switchError()
                    resetFailed = true
                }
            }
            if (!clearLearned()) resetFailed = true
            network = current
            detector = null
            pausedFor = invalid
            report()
        }

        private fun enter(current: BoostNetwork, generation: Long): Boolean {
            if (current == network && generation == revision && pausedFor == null && !resetFailed) return true
            val since = now()
            // The same native retry can retain a rule file, but the underlay may have changed.
            val next = auto?.let { AutomaticNetwork(it, current.id, generation) }
            if (resetFailed || automaticNetwork?.let { it != next } == true) {
                resetFailed = !clearLearned()
                if (resetFailed) {
                    network = current
                    detector = null
                    report()
                    return false
                }
            }
            automaticNetwork = next
            configured.forEach { it.resetChecks(since) }
            learned.values.forEach { it.resetChecks(since) }
            detector = auto?.let {
                BoostTrafficFailures(since, access.traffic().state) { tag, at, reply ->
                    exits[tag]?.let { exit -> history.count(plan.folderId, current, exit, at, reply) }
                }
            }
            revision = generation
            network = current
            pausedFor = null
            report()
            return true
        }

        private fun suspect(domain: String, at: Long) {
            val path = learned[domain]
            if (path != null) {
                path.suspect(at)
                return
            }
            if (learned.size >= MAX_DETECTED_DOMAINS) {
                val idle = learned.entries.firstOrNull { it.value.isIdle && routes?.selected(it.key) == null }
                if (idle != null) learned.remove(idle.key)
            }
            if (learned.size < MAX_DETECTED_DOMAINS) {
                learned[domain] = automaticPath(domain).apply { suspect(at) }
            } else {
                skippedChecks++
            }
        }

        private fun belongsToAutomatic(domain: String, outbound: String): Boolean {
            if (outbound != (routes?.selected(domain) ?: auto?.ordinaryTag)) return false
            return configured.none { path -> path.route.service.domains.any { domain == it || domain.endsWith(".$it") } }
        }

        /** Re-read on a successful reserve check. Replies can arrive while a probe is suspended. */
        private fun inspectTraffic(switching: ServicePath? = null): Boolean {
            val tracker = detector ?: return false
            val fallback = auto?.ordinaryTag ?: return false
            val before = tracker.counts
            val coverage = tracker.coverage
            val startedAt = now()
            val sample = access.traffic()
            val at = now()
            // The listener and the underlying network update independently. Discard a batch that straddled a handover.
            if (!stillHere()) return false
            // Include replies that arrived during the read, without adding the read latency to unconfirmed silence.
            val confirmed = if (sample.confirmedThrough == null && at > startedAt) sample.copy(confirmedThrough = startedAt) else sample
            val domains = tracker.detect(confirmed, at, ::belongsToAutomatic)
            val expired = expireChecks(at, switching)
            for (domain in domains) suspect(domain, at)
            val replies = reconsiderReplies(tracker, fallback, at, switching)
            val active = network
            if (active != null) history.observe(plan.folderId, active, at, tracker.coverage, tracker.gapAtPoll)
            history.flush(at)
            val measurementsChanged = before != tracker.counts || coverage != tracker.coverage
            val checksChanged = expired || domains.isNotEmpty() || replies != ReplyEffect.NONE
            if (switching == null && (measurementsChanged || checksChanged)) report()
            return replies == ReplyEffect.SWITCH_CANCELLED
        }

        /** A reply can cancel the pending switch. Reconcile all the other domains in the same sample too. */
        private fun reconsiderReplies(
            tracker: BoostTrafficFailures,
            fallback: String,
            at: Long,
            switching: ServicePath?,
        ): ReplyEffect {
            var effect = ReplyEffect.NONE
            for ((domain, path) in learned) {
                val tag = routes?.selected(domain) ?: fallback
                val first = tracker.replyingSince(domain, tag) ?: continue
                if (path.reconsider(first, at)) {
                    if (path === switching) effect = ReplyEffect.SWITCH_CANCELLED
                    if (effect == ReplyEffect.NONE) effect = ReplyEffect.UPDATED
                }
            }
            return effect
        }

        private fun expireChecks(at: Long, switching: ServicePath? = null): Boolean {
            val entries = learned.entries.iterator()
            var changed = false
            while (entries.hasNext()) {
                val (domain, path) = entries.next()
                if (path === switching || !path.expireCheck(at)) continue
                expiredChecks++
                changed = true
                if (routes?.selected(domain) == null) entries.remove()
            }
            return changed
        }

        private suspend fun checkNext(current: BoostNetwork) {
            inspectTraffic()
            val at = now()
            val path = duePath(at) ?: return
            journal.ensureLoaded()
            if (expireChecks(now())) {
                report()
                return
            }
            if (!stillHere()) return
            measure(path, current, at)
        }

        private suspend fun duePath(at: Long): ServicePath? {
            val path = (configured + learned.values).minByOrNull { it.nextAt }
            if (path != null && path.nextAt <= at) return path
            delay(path?.let { (it.nextAt - at).coerceAtMost(IDLE_MS) } ?: IDLE_MS)
            return null
        }

        private suspend fun measure(path: ServicePath, current: BoostNetwork, at: Long) {
            val ranked = path.ranked(journal.observations.value, current, at)
            val check = path.nextCheck(ranked, at)
            if (!stillHere()) return
            if (path.automatic && path.status.phase == BoostPhase.CHECKING && !path.status.waiting) report(path)
            journal.beginMeasurement(plan.folderId).use { measurement ->
                val result = probe(check.candidate, path.route.service.probeUrl)
                coroutineContext.ensureActive()
                if (!stillHere()) return
                val heard = now()
                if (result == null) {
                    path.waitForBudget(heard)
                } else {
                    val target = path.consume(check, result, ranked, heard)
                    measurement.commit(
                        BoostObservation(
                            plan.folderId, path.route.service.id, path.route.service.probeUrl,
                            check.candidate.profileId, current, heard, result.outcome, result.delayMs, check.candidate.fingerprint,
                            automaticDomain = path.route.service.name.takeIf { path.automatic },
                            issue = result.issue.takeIf { result.outcome == BoostOutcome.ERROR },
                        )
                    )
                    if (target != null && stillHere()) applySelection(path, target)
                }
            }
            if (stillHere()) {
                report()
                delay(BETWEEN_REQUESTS_MS)
            }
        }

        private suspend fun probe(candidate: BoostCandidate, url: String): BoostProbe? = try {
            access.probe(candidate, url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            BoostProbe(BoostOutcome.ERROR)
        }

        // Retain the last confirmed assignment if the native selector refused a new command.
        private suspend fun select(selector: String, tag: String): Boolean = try {
            owns() && access.select(selector, tag)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

        private suspend fun applySelection(path: ServicePath, target: ServicePath.Selection) {
            val accepted = if (path.automatic && routes != null) {
                if (inspectTraffic(path) || !stillHere()) return
                routes.select(path.route.service.name, target.tag.takeUnless { target.candidate == plan.primary })
            } else {
                select(path.route.selector, target.tag)
            }
            coroutineContext.ensureActive()
            if (!owns()) return
            val at = now()
            if (accepted) {
                path.accept(target, at)
            } else {
                if (path.automatic && routes?.selected(path.route.service.name) == null) {
                    path.accept(ServicePath.Selection(plan.primary.tag, plan.primary), at)
                }
                path.switchError()
            }
        }
    }

    @Synchronized private fun publish(
        ticket: Any,
        state: BoostActivity,
        tracker: BoostTrafficFailures? = null,
        exits: Map<String, BoostRevision> = emptyMap(),
    ) {
        if (token !== ticket) return
        inspection.offer(state, tracker, exits)
        mutableActivity.value = state
    }

    private companion object {
        const val IDLE_MS = 1_000L
        const val BETWEEN_REQUESTS_MS = 2_500L
        const val MAX_DETECTED_DOMAINS = 128
    }
}
