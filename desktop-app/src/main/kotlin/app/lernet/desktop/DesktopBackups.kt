package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.policy.BackupHealth
import app.lernet.engine.policy.BackupReach
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.ReachRoute
import app.lernet.engine.policy.RecheckJitter
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** A candidate belongs to one intent, physical network, library revision and (for failover) proof. */
internal class ReserveCheck(
    private val liveSession: DesktopSession,
    val ticket: Long,
    val proof: Long? = null,
) {
    private val shelf = liveSession.shelf
    private val source = synchronized(shelf) { shelf.revision to shelf.state.value.saved }
    private val network = liveSession.measurements.generation
    val saved = source.second

    fun sameSession() = liveSession.wants(ticket) &&
        network == liveSession.measurements.generation &&
        (proof == null || proof == liveSession.proof.get())

    fun unchanged() = source.first == shelf.revision

    fun current() = unchanged() && sameSession() && liveSession.stillOnLink() && sameSession() && unchanged()
}

internal typealias StartBackup = (ReserveCheck, String, DesktopReplacement?) -> Boolean

/** Occasional samples only rank cassettes. Only a separate, successful path check can authorize a replacement. */
internal class DesktopBackups(
    private val liveSession: DesktopSession,
    private val runtimeFiles: DesktopCoreFiles,
    private val probePool: ExecutorService,
    private val penalties: ConfigPenalties,
    private val start: StartBackup,
) {
    private val tunnel = liveSession.tunnel
    private val shelf = liveSession.shelf
    private val state = liveSession.state
    private val mutable = shelf.mutable
    private val checks = liveSession.checks
    private val backupRotation = BackupRotation()

    private val backupChecking = AtomicBoolean(false)

    fun queue(sample: WindowsSimpleConnection) {
        if (!backupChecking.compareAndSet(false, true)) return
        val request = ReserveCheck(liveSession, sample.intentGeneration)
        probePool.submit {
            try {
                checkOneBackup(request, sample.profileId)
            } finally {
                backupChecking.set(false)
            }
        }
    }

    fun networkChanged() = backupRotation.reset()

    fun readings(saved: StoredState = state.value.saved): FolderReadings {
        val indexed = saved.profiles.associateBy { it.id }
        val now = System.currentTimeMillis()
        return liveSession.measurements.read(now) { indexed[it]?.selectedOutbound }.copy(resting = penalties.resting(now))
    }

    /** Folder configs that may be tried now: same folder with auto-switch, not this one, not resting. */
    fun candidates(saved: StoredState, failedId: String): List<StoredProfile> {
        val failed = saved.profiles.firstOrNull { it.id == failedId } ?: return emptyList()
        val folder = saved.groups.firstOrNull { it.id == failed.groupId && it.autoSwap } ?: return emptyList()
        val now = System.currentTimeMillis()
        val eligible = saved.profiles.filter { it.groupId == failed.groupId && !penalties.isResting(it.id, now) }.associateBy { it.id }
        return readings(saved).order(folder.connection, eligible.keys.toList(), failedId, now).mapNotNull(eligible::get)
    }

    private fun checkOneBackup(request: ReserveCheck, activeId: String) {
        if (tunnel.state.value.status != TunnelStatus.RUNNING || !request.current()) return
        val group = enabledFolder(request.saved, activeId) ?: return
        val members = request.saved.profiles.filter { it.groupId == group.id }
        val id = backupRotation.next(members.map { it.id }, activeId) ?: return
        members.firstOrNull { it.id == id }?.let { sampleBackup(request, it) }
    }

    private fun enabledFolder(saved: StoredState, profileId: String): StoredGroup? {
        val profile = saved.profiles.firstOrNull { it.id == profileId } ?: return null
        return saved.groups.firstOrNull { it.id == profile.groupId && it.autoSwap }
    }

    private fun sampleBackup(request: ReserveCheck, profile: StoredProfile) {
        if (!EndpointProbe.isTcp(profile)) return
        val check = liveSession.beginCheck(profile) ?: return
        val access = (AppTraffic.route as? AppTraffic.Route.Through)?.access
        val route = BackupReach.route(access != null, tcp = true, userAsked = false)
        val result = reach(profile, request, route, access) ?: return
        if (!request.current()) return
        shelf.withSession {
            if (request.unchanged() && request.sameSession()) {
                liveSession.measurements.server(
                    check,
                    BackupHealth(result.latencyMs != null, result.latencyMs, System.currentTimeMillis(), route == ReachRoute.TUNNEL)
                )
            }
        }
    }

    private fun reach(
        profile: StoredProfile,
        request: ReserveCheck,
        route: ReachRoute,
        access: LocalProxyAccess?,
    ): ProbeResult? = when (route) {
        ReachRoute.SKIP -> null
        ReachRoute.TUNNEL -> if (access != null && request.current() && liveSession.takeActiveBudget()) {
            EndpointProbe.checkThroughTunnel(profile, access, timeoutMs = 8_000)
        } else {
            null
        }
        ReachRoute.DIRECT -> if (takeCandidateBudget(profile, request) && request.current()) {
            EndpointProbe.check(profile, timeoutMs = 8_000, tlsHandshake = false)
        } else {
            null
        }
    }

    fun replace(failedId: String, request: ReserveCheck): Boolean {
        val group = enabledFolder(request.saved, failedId) ?: return false
        return Search(request, group, failedId).run()
    }

    private inner class Search(
        val request: ReserveCheck,
        val group: StoredGroup,
        val failedId: String,
    ) {
        private val saved = request.saved
        private val captions = saved.libraryLabels()
        private val groupName = captions.folders.getValue(group.id)
        private val from = captions.profiles.getValue(failedId)
        private val attempts = mutableListOf(
            FailoverAttempt(from, state.value.probes[failedId]?.let(::attemptReason) ?: "нет ответа", System.currentTimeMillis(), failedId)
        )

        fun run(): Boolean {
            for ((index, candidate) in candidates(saved, failedId).withIndex()) {
                if (index > 0 && !waitForNext()) return false
                if (!request.current()) return false
                val result = check(candidate) ?: continue
                val label = captions.profiles.getValue(candidate.id)
                if (result.tunnelLatencyMs != null) {
                    val replacement = DesktopReplacement(candidate.id, from, label, groupName)
                    return start(request, candidate.id, replacement)
                }
                attempts += FailoverAttempt(label, attemptReason(result), System.currentTimeMillis(), candidate.id)
            }
            if (request.current()) reportExhausted()
            return false
        }

        private fun waitForNext(): Boolean = try {
            Thread.sleep(LinkJudge.candidateGapMs())
            true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

        private fun check(candidate: StoredProfile): ProbeResult? {
            val check = liveSession.beginCheck(candidate) ?: return null
            if (!takeCandidateBudget(candidate, request) || !request.current()) return null
            val probe = measure(candidate) ?: return null
            return shelf.withSession {
                if (!request.unchanged() || !request.sameSession()) return@withSession null
                liveSession.measurements.path(check, probe.tunnelLatencyMs, System.currentTimeMillis())
                mutable.update { it.copy(probes = it.probes + (candidate.id to probe)) }
                if (probe.tunnelLatencyMs == null) penalties.fail(candidate.id, System.currentTimeMillis())
                probe
            }
        }

        private fun measure(candidate: StoredProfile): ProbeResult? {
            // Plain TCP does not spend the TLS handshake reserved for the real path check.
            val tcp = EndpointProbe.check(candidate, timeoutMs = LinkCheck.TIMEOUT_MS, tlsHandshake = false)
            if (!request.current()) return null
            val outbound = runtimeFiles.diagnose(candidate, saved)
            if (!request.current()) return null
            return tcp.copy(tunnelLatencyMs = outbound.latencyMs, tunnelMessage = outbound.message, pathMeasured = true)
        }

        private fun reportExhausted() {
            val now = System.currentTimeMillis()
            val members = saved.profiles.filter { it.groupId == group.id }.map { it.id }
            val wait = (penalties.nextFreeAt(members, now) ?: now) - now
            val label = RecheckJitter.label(wait.coerceAtLeast(RecheckJitter.MIN_MS))
            shelf.withSession {
                if (!request.unchanged() || !request.sameSession()) return
                mutable.update {
                    it.copy(
                        message = "В папке «$groupName» нет доступной замены · запасные снова проверим через $label",
                        tried = FailoverReport.merge(it.tried, groupName, attempts, label, group.id),
                    )
                }
            }
        }
    }

    /** A candidate check fits its server's budget now or after a short wait (≤ CANDIDATE_BUDGET_WAIT_MS), else it is skipped. */
    private fun takeCandidateBudget(candidate: StoredProfile, request: ReserveCheck): Boolean {
        val key = candidate.handshakeKey() ?: return true
        val wait = checks.handshakeBudget.waitMs(key, checks.elapsedMs())
        if (wait > LinkJudge.CANDIDATE_BUDGET_WAIT_MS) {
            tunnel.logDiagnostic("Конфиг «${candidate.name}» пропущен: лимит новых соединений к серверу")
            return false
        }
        if (wait > 0L) {
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return request.unchanged() && request.sameSession() && checks.handshakeBudget.tryTake(key, checks.elapsedMs())
    }

    private fun attemptReason(probe: ProbeResult): String = when {
        probe.latencyMs == null -> probe.message.ifBlank { "сервер не отвечает" }
        else -> probe.tunnelMessage.ifBlank { "сервер отвечает, но трафик через него не идёт" }
    }
}
