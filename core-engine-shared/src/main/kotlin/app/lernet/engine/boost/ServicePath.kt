package app.lernet.engine.boost

internal class ServicePath(val route: BoostServiceRoute, private val plan: BoostPlan, val automatic: Boolean = false) {
    data class Check(val candidate: BoostCandidate, val kind: Kind)
    enum class Kind { ACTIVE, BACKUP, RECOVERY }
    data class Selection(val tag: String, val candidate: BoostCandidate?)

    var selected: BoostCandidate? = plan.primary
        private set
    private val addressKey = boostFingerprint(route.service.probeUrl)
    private var anchor = plan.primary
    private var previousCountry: String? = null
    private var phase = BoostPhase.CHECKING
    private var misses = 0
    private var recovery = false
    private val tried = HashSet<String>()
    private var scoutAt = 0L
    private var scoutCursor = 0
    private var waiting = false
    private var evidenceAfter = Long.MAX_VALUE
    private var rechecking = false
    private var requestedAt = 0L
    var nextAt = if (automatic) Long.MAX_VALUE else 0L
        private set
    val isIdle: Boolean get() = nextAt == Long.MAX_VALUE
    val status get() = BoostServiceStatus(selected?.profileId, phase, previousCountry, selected?.country, waiting)

    fun ranked(history: List<BoostObservation>, network: BoostNetwork, at: Long): List<BoostCandidate> {
        val fresh = BoostJournal.recent(history, at).filter {
            it.folderId == plan.folderId &&
                it.serviceId == route.service.id &&
                it.addressKey == addressKey &&
                it.network.id == network.id
        }.groupBy { it.profileId to it.fingerprint }
        val stats = plan.candidates.associateWith { BoostCounts.of(fresh[it.profileId to it.fingerprint].orEmpty()) }
        return plan.candidates.sortedWith(
            compareBy<BoostCandidate> {
                plan.preferSameCountry && anchor.country != null && it.country != anchor.country
            }.thenByDescending {
                val counts = stats.getValue(it)
                if (counts.attempts >= 5) counts.replies.toDouble() / counts.attempts else 0.5
            }.thenBy { stats.getValue(it).medianMs ?: Int.MAX_VALUE }
        )
    }

    fun resetChecks(now: Long) {
        evidenceAfter = Long.MAX_VALUE
        rechecking = false
        waiting = false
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
        if (!automatic) return
        requestedAt = now
        if (!isIdle) return
        evidenceAfter = now
        rechecking = false
        phase = BoostPhase.CHECKING
        misses = 0
        tried.clear()
        recovery = false
        nextAt = now
    }

    /** Unsent automatic work must not outlive the incident. Installed routes stay in place. */
    fun expireCheck(now: Long): Boolean {
        if (!automatic || isIdle || requestedAt in (now - BOOST_OBSERVATION_MS)..now) return false
        resetChecks(now)
        return true
    }

    /**
     * Two new replies are sufficient to retire a passive suspicion, but are not an HTTPS success.
     * If a real check already failed, verify this exit once before changing the user's IP.
     */
    fun reconsider(firstReplyAt: Long, now: Long): Boolean {
        if (!automatic || firstReplyAt <= evidenceAfter) return false
        val verifyAgain = phase == BoostPhase.DEGRADED && !rechecking
        val quiet = phase == BoostPhase.NO_RESERVE || phase == BoostPhase.CHECKING && !rechecking
        if (!verifyAgain && !quiet) return false

        recovery = false
        misses = 0
        tried.clear()
        waiting = false
        evidenceAfter = Long.MAX_VALUE
        rechecking = verifyAgain
        phase = when {
            verifyAgain -> BoostPhase.CHECKING
            selected == plan.primary -> BoostPhase.OBSERVING
            else -> BoostPhase.RESERVE
        }
        if (verifyAgain) requestedAt = now
        nextAt = if (verifyAgain) now else Long.MAX_VALUE
        return true
    }

    fun pause() {
        waiting = false
        selected = plan.primary
        anchor = plan.primary
        previousCountry = null
        phase = BoostPhase.PAUSED
    }

    fun nextCheck(ranked: List<BoostCandidate>, now: Long): Check {
        if (recovery) return Check(ranked.firstOrNull { it.tag !in tried } ?: ranked.first(), Kind.RECOVERY)
        val active = requireNotNull(selected)
        val backups = plan.candidates.filter { it != active }
        val canScout = !automatic && misses == 0 && phase != BoostPhase.CHECKING
        if (canScout && now >= scoutAt && backups.isNotEmpty()) {
            return Check(backups[scoutCursor % backups.size], Kind.BACKUP)
        }
        return Check(active, Kind.ACTIVE)
    }

    fun waitForBudget(now: Long) {
        waiting = true
        nextAt = now + 4_000L
    }

    fun consume(check: Check, probe: BoostProbe, ranked: List<BoostCandidate>, now: Long): Selection? {
        waiting = false
        val reply = probe.outcome == BoostOutcome.REPLY
        return when (check.kind) {
            Kind.BACKUP -> {
                scoutCursor++
                scoutAt = now + 120_000L
                nextAt = now + 3_000L
                null
            }
            Kind.ACTIVE -> {
                recordActive(check.candidate, reply, now)
                null
            }
            Kind.RECOVERY -> testedReserve(check.candidate, reply, ranked, now)
        }
    }

    private fun recordActive(candidate: BoostCandidate, reply: Boolean, now: Long) {
        if (reply) {
            misses = 0
            phase = if (selected == plan.primary) BoostPhase.ONLINE else BoostPhase.RESERVE
            nextAt = if (automatic) Long.MAX_VALUE else now + 30_000L
            evidenceAfter = Long.MAX_VALUE
        } else {
            misses++
            phase = BoostPhase.DEGRADED
            if (automatic || misses >= 2) {
                recovery = true
                tried.clear()
                tried += candidate.tag
            }
            requestedAt = now
            evidenceAfter = now
            nextAt = now + 3_000L
        }
    }

    private fun testedReserve(
        candidate: BoostCandidate,
        reply: Boolean,
        ranked: List<BoostCandidate>,
        now: Long,
    ): Selection? {
        if (reply) {
            nextAt = now + 3_000L
            return Selection(candidate.tag, candidate)
        }
        tried += candidate.tag
        val exhausted = ranked.all { it.tag in tried }
        if (exhausted && automatic) {
            // A failed reserve says nothing about new replies on the still selected exit.
            phase = BoostPhase.NO_RESERVE
            recovery = false
            nextAt = Long.MAX_VALUE
            return null
        }
        nextAt = now + if (exhausted) 30_000L else 3_000L
        if (exhausted) tried.clear()
        return if (exhausted && selected != null) Selection(plan.blockedTag, null) else null
    }

    fun accept(selection: Selection, at: Long) {
        evidenceAfter = Long.MAX_VALUE
        rechecking = false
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
