package app.lernet.desktop

import app.lernet.engine.policy.LinkDecision
import app.lernet.engine.policy.LinkFailure
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.RestartLog
import app.lernet.engine.policy.SilentNetworkBackoff
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A failed process and a live process with an unresponsive path need different remedies. */
internal class DesktopRecovery(
    private val liveSession: DesktopSession,
    private val paths: DesktopPathChecks,
    private val backups: DesktopBackups,
    private val retry: DesktopRetry,
    private val network: DesktopNetworkChanges,
    private val start: StartBackup,
) {
    private val tunnel = liveSession.tunnel
    private val checks = liveSession.checks
    private val state = liveSession.state
    private val mutable = liveSession.shelf.mutable
    private val penalties = retry.penalties
    private val silentRounds = retry.silentRounds
    private val failoverRunner = FailoverRunner()

    fun coreFailed(sample: WindowsSimpleConnection, observedTunnel: TunnelSnapshot) {
        if (sample.intentGeneration != liveSession.generation.get()) return
        if (observedTunnel.failure == TunnelFailure.TUN_PERMISSION) liveSession.desired = false
        val failure = observedTunnel.failure
        val failMessage = observedTunnel.message
        val ticket = sample.intentGeneration
        val searching = failoverRunner.launch { recoverProcess(sample, observedTunnel) }
        if (!searching && SimpleRecovery.retries(liveSession.desired, failure, swapped = false)) {
            retry.schedule(failMessage, ticket)
        }
    }

    private fun recoverProcess(sample: WindowsSimpleConnection, observedTunnel: TunnelSnapshot) {
        val failure = observedTunnel.failure
        val failMessage = observedTunnel.message
        val failedId = sample.profileId
        val ticket = sample.intentGeneration
        if (!liveSession.wants(ticket) || SimpleRecovery.isTerminal(failure)) return
        if (network.pauseIfOffline(ticket)) {
            retry.schedule(failMessage, ticket)
            return
        }
        // Same rule as Android: the core is started again after a pause; the second failure in a
        // row (or the end of the quick tries) looks for a checked replacement in the folder.
        val attempt = retry.nextAttempt
        val review = ReserveCheck(liveSession, ticket, liveSession.proof.get())
        val switch = coreFailureSwitches(failedId, attempt)
        if (switch) {
            penalties.fail(failedId, System.currentTimeMillis())
        } else if (SimpleRecovery.exhausted(attempt, state.value.saved.quickAttempts)) {
            penalties.fail(failedId, System.currentTimeMillis())
            silentRounds.incrementAndGet()
        }
        val swapped = switch && backups.replace(failedId, review)
        if (!liveSession.wants(ticket)) return
        if (switch && !swapped && review.current()) silentRounds.incrementAndGet()
        if (SimpleRecovery.retries(liveSession.desired, failure, swapped)) {
            retry.schedule(failMessage, ticket)
        }
    }

    private fun msSinceNetworkChange(): Long =
        liveSession.networkChangedAt?.let { (checks.elapsedMs() - it).coerceAtLeast(0L) } ?: Long.MAX_VALUE

    /** Same rule as Android: a failed core switches on its second failure in a row, or after the quick tries. */
    private fun coreFailureSwitches(failedId: String, attempt: Int): Boolean {
        val hasFree = backups.candidates(state.value.saved, failedId).isNotEmpty()
        if (!hasFree) return false
        if (SimpleRecovery.exhausted(attempt, state.value.saved.quickAttempts)) return true
        return LinkJudge.decide(
            !state.value.waitingForNetwork, LinkFailure.ENGINE_ERROR, attempt,
            msSinceNetworkChange(), hasFree
        ) == LinkDecision.SWITCH_NOW
    }

    fun pathFailed(sample: WindowsSimpleConnection, failure: LinkFailure, detail: String, proof: Long) {
        failoverRunner.launch {
            val request = ReserveCheck(liveSession, sample.intentGeneration, proof)
            if (request.current()) actOnLinkFailure(request, sample.profileId, failure, detail)
        }
    }

    private fun actOnLinkFailure(request: ReserveCheck, failedId: String, failure: LinkFailure, detail: String) {
        val saved = request.saved
        if (saved.profiles.none { it.id == failedId }) return
        val hasAlternative = backups.candidates(saved, failedId).isNotEmpty()
        if (network.pauseIfOffline(request.ticket) || !request.current()) return
        val since = msSinceNetworkChange()
        // The schedule already confirmed two unanswered checks.
        when (LinkJudge.decide(true, failure, 2, since, hasAlternative)) {
            LinkDecision.WAIT_FOR_NETWORK ->
                // A failed probe is not evidence that ingress is dead: keep the guard and routes.
                mutable.update { it.copy(healthMessage = LinkJudge.message(LinkDecision.WAIT_FOR_NETWORK), waitingForNetwork = true) }
            LinkDecision.HOLD -> if (since in 0 until LinkJudge.SETTLE_MS) {
                // The network appeared a moment ago: nothing is blamed on the config yet.
                holdJammed()
                paths.hold(LinkJudge.SETTLE_RECHECK_MS)
            } else {
                penalties.fail(failedId, System.currentTimeMillis())
                silentRound(request, failedId, detail)
            }
            LinkDecision.SWITCH_NOW -> seekReplacement(request, failedId, detail)
            LinkDecision.RETRY_SAME ->
                mutable.update { it.copy(healthMessage = "$detail · повторим проверку соединения") }
        }
    }

    private fun seekReplacement(request: ReserveCheck, failedId: String, detail: String) {
        // The core and its live connections stay until a checked replacement answered.
        penalties.fail(failedId, System.currentTimeMillis())
        holdJammed()
        mutable.update { it.copy(healthMessage = LinkJudge.message(LinkDecision.SWITCH_NOW)) }
        if (backups.replace(failedId, request) || !request.sameSession()) return
        if (request.unchanged()) {
            silentRound(request, failedId, "$detail · другой рабочий конфиг в папке не найден")
        } else {
            liveSession.shelf.withSession {
                if (request.sameSession()) {
                    paths.hold(LinkJudge.SETTLE_RECHECK_MS)
                    mutable.update { it.copy(healthMessage = "Настройки папки изменились. Проверим связь ещё раз.") }
                }
            }
        }
    }

    private fun holdJammed() {
        mutable.update {
            if (it.hold == LinkHold.ALL_SILENT) {
                it
            } else {
                it.copy(
                    healthMessage = LinkJudge.holdMessage(LinkHold.JAMMED), hold = LinkHold.JAMMED,
                )
            }
        }
    }

    private fun silentRound(request: ReserveCheck, failedId: String, detail: String) {
        if (!request.current()) return
        val rounds = silentRounds.incrementAndGet()
        val hold = if (rounds >= LinkJudge.ALL_SILENT_ROUNDS) LinkHold.ALL_SILENT else LinkHold.JAMMED
        val now = checks.elapsedMs()
        if (rounds == LinkJudge.STALE_CORE_ROUND && now - retry.lastRestartAt >= LinkJudge.STALE_CORE_GAP_MS && liveSession.desired) {
            // A core that kept a broken pool is started once more, at most every 10 min.
            tunnel.logDiagnostic(RestartLog.line("stale-core", rounds, 0L, "profile=$failedId"))
            mutable.update { it.copy(hold = hold, healthMessage = LinkJudge.holdMessage(hold)) }
            if (request.saved.selectedProfileId == failedId) start(request, failedId, null)
            return
        }
        val delay = SilentNetworkBackoff.delayMs(rounds)
        tunnel.logDiagnostic("hold: core and live connections kept, next look in ${delay}ms · $detail")
        paths.hold(delay)
        mutable.update { it.copy(hold = hold, healthMessage = LinkJudge.holdMessage(hold, RecheckJitter.label(delay))) }
    }
}
