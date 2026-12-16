package app.lernet.desktop

import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.RestartLog
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update

/** Delay one restart per intent. A physical handover can shorten the pause or suspend it. */
internal class DesktopRetry(
    private val liveSession: DesktopSession,
    private val guard: SimpleTunnelGuard,
    val penalties: ConfigPenalties,
    private val restart: (Long) -> Unit,
) {
    private val state = liveSession.state
    private val checks = liveSession.checks
    private val mutable = liveSession.shelf.mutable
    private val tunnel = liveSession.tunnel
    private val recoveryTimer = RecoveryTimer()
    private val recoveryAttempt = AtomicInteger()

    val nextAttempt get() = recoveryAttempt.get() + 1

    /** Rounds in a row in which neither the active config nor any folder config answered. */
    val silentRounds = AtomicInteger(0)

    @Volatile var lastRestartAt = 0L

    fun reset() {
        recoveryAttempt.set(0)
        silentRounds.set(0)
    }

    fun cancel() = recoveryTimer.cancel()

    /** Replies came back through the config: it works, whatever was suspected before. */
    fun onConfigWorks(profileId: String) {
        recoveryAttempt.set(0)
        silentRounds.set(0)
        penalties.clear(profileId)
        mutable.update { it.copy(hold = null, reserveNotBeforeMs = null) }
    }

    fun networkReturned() {
        val due = recoveryTimer.pending?.dueAt ?: return
        due.updateAndGet { minOf(it, checks.elapsedMs() + NETWORK_RETURN_RETRY_MS) }
        mutable.update { it.copy(message = "Сеть изменилась · переподключаемся") }
    }

    fun schedule(reason: String, ticket: Long, remainingMs: Long? = null) {
        val timer = synchronized(liveSession.lock) {
            if (!liveSession.wants(ticket)) return
            val pending = recoveryTimer.reserve(ticket) ?: return
            plan(pending, remainingMs, reason)
            pending
        }
        thread(name = "lernet-windows-retry", isDaemon = true) {
            if (awaitDue(timer) && recoveryTimer.consume(timer) && liveSession.wants(ticket) &&
                tunnel.state.value.status in setOf(TunnelStatus.FAILED, TunnelStatus.STOPPED)
            ) {
                restart(ticket)
            }
        }
    }

    private fun awaitDue(timer: RecoveryTimer.Ticket): Boolean {
        while (liveSession.wants(timer.generation)) {
            val offline = state.value.waitingForNetwork
            val left = timer.dueAt.get() - checks.elapsedMs()
            if (!offline && left <= 0L) return true
            try {
                Thread.sleep(if (offline) 500L else left.coerceIn(1L, 500L))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    private fun plan(pending: RecoveryTimer.Ticket, remainingMs: Long?, reason: String) {
        val attempt = if (remainingMs != null) recoveryAttempt.get() else recoveryAttempt.incrementAndGet()
        val rounds = silentRounds.get()
        val settings = state.value.saved
        val selected = settings.profiles.firstOrNull { it.id == settings.selectedProfileId }
        val mode = liveSession.active?.mode
            ?: DesktopRunMode.effective(selected?.modeOverride ?: settings.mode, WindowsElevation.isElevated)
        val pause = remainingMs ?: SimpleRecovery.pauseMs(
            attempt, rounds, liveSession.activeBudgetWait(),
            attempts = settings.quickAttempts, capSeconds = settings.backoffCapSeconds
        )
        val tag = when {
            remainingMs != null -> "budget"
            SimpleRecovery.exhausted(attempt, settings.quickAttempts) || rounds > 0 -> "recheck"
            else -> "core-failed"
        }
        tunnel.logDiagnostic(RestartLog.line(tag, attempt, pause))
        val hold = if (rounds >= SimpleRecovery.ALL_SILENT_ROUNDS) LinkHold.ALL_SILENT else null
        pending.dueAt.set(checks.elapsedMs() + pause)
        mutable.update {
            it.copy(
                message = hold?.let { h -> LinkJudge.holdMessage(h, RecheckJitter.label(pause)) }
                    ?: SimpleRecovery.message(trafficBoundary(mode, guard.status.value), pause, reason),
                hold = hold, recoveryPending = true,
            )
        }
    }
}

/** A recovery retry that waited out a long pause starts this soon after the network changes (as on Android). */
private const val NETWORK_RETURN_RETRY_MS = 1_000L
