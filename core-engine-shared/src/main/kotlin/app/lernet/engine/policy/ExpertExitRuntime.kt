package app.lernet.engine.policy

import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyInventory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** A replacement can cancel a shared operation without cancelling the caller waiting on it. */
private suspend fun <T : Any> Deferred<T>.awaitUnlessReplaced(): T? = try {
    await()
} catch (cancelled: CancellationException) {
    if (!currentCoroutineContext().isActive) throw cancelled
    null
}

/**
 * Physical commands share the controller's mutex. A backend call runs outside the lock and
 * its result is accepted only for the same tunnel, network generation and command ticket.
 */
internal class ExpertExitRuntime(
    private val mutex: Mutex,
    private val backend: ExpertRuntimeBackend,
    private val scope: CoroutineScope,
    private val report: ExpertRuntimeReport,
    private val timing: ExpertRuntimeTiming,
    private val policy: () -> NetworkPolicy,
    private val inventory: () -> PolicyInventory,
    private val publish: () -> Unit,
) {
    private val clockMs = timing.clockMs
    private val health = ExpertExitHealth(timing, report, policy)
    private var settingsFor = policy()
    private var exitSettings = PolicyExitSettings(settingsFor)
    private val nativeExits get() = health.native
    private var nativeSelections: Map<String, ExpertExitKey> = emptyMap()
    private var maintenance: Job? = null
    private var exitCommandOrder = 0L
    private val sleeping = mutableMapOf<ExpertExitKey, SleepRequest>()
    private var networkEpoch = 0L
    private val lifecycles = linkedMapOf<ExpertExitKey, ExitLifecycle>()
    private val wakes = mutableMapOf<ExpertExitKey, Deferred<WakeCompletion>>()
    private val probes = mutableMapOf<ExpertExitKey, Deferred<ExpertProbeResult>>()

    val admission = ExpertExitAdmission(this, mutex, report, health, ::settings, inventory, publish)

    private fun settings(): PolicyExitSettings {
        val current = policy()
        if (current !== settingsFor) {
            settingsFor = current
            exitSettings = PolicyExitSettings(current)
        }
        return exitSettings
    }

    fun snapshot(state: ExpertRuntimeState): ExpertRuntimeState {
        val local = lifecycles.filterKeys { it !in nativeExits }.map { (key, machine) -> health.state(key, machine.snapshot()) }
        val native = nativeExits.values.map {
            if (it.key in sleeping) it.copy(phase = ExitPhase.DRAINING) else it
        }
        return state.copy(
            exits = local + native,
            selectedFolderProfiles = health.selections(),
            admittedFolderExits = if (state.appliedProgram == null) emptySet() else health.admitted(),
            actualFolderSelections = nativeSelections,
        )
    }

    fun rulesApplied(preserveSchedule: Boolean) {
        invalidateOperations()
        invalidateSleeps()
        health.reset(preserveSchedule)
        if (!preserveSchedule) lifecycles.clear()
        nativeSelections = emptyMap()
    }

    fun networkChanged() {
        invalidateOperations()
        health.networkChanged()
        report.reason(ExpertReasonLevel.WARNING, "Сеть изменилась. Старые оценки выходов сброшены, активные пути проверяются заново.")
    }

    private fun invalidateOperations() {
        networkEpoch++
        cancelPending()
        lifecycles.values.forEach { it.invalidateStartup(clockMs()) }
    }

    private fun cancelPending() {
        probes.values.forEach { it.cancel() }
        probes.clear()
        wakes.values.forEach { it.cancel() }
        wakes.clear()
    }

    fun stop() {
        maintenance?.cancel()
        maintenance = null
        cancelPending()
        sleeping.clear()
        lifecycles.clear()
        health.reset(preserveSchedule = false)
        nativeSelections = emptyMap()
    }

    fun stamp() = AdmissionEpoch(report.generation, networkEpoch)

    private fun activeOwner(): ExpertTunnelAck {
        val state = report.value
        return ExpertTunnelAck(checkNotNull(state.tun), checkNotNull(state.appliedRevision))
    }

    private fun nextCommand() = ExpertExitCommand(activeOwner(), ++exitCommandOrder)

    fun current(stamp: AdmissionEpoch) =
        stamp.session == report.generation &&
            stamp.network == networkEpoch &&
            report.value.phase == ExpertSessionPhase.RUNNING

    fun abandon(claim: FlowClaim) {
        val at = clockMs()
        lifecycles.values.forEach { it.abandon(claim, at) }
        publish()
    }

    fun lifecyclePolicy(key: ExpertExitKey): ExitLifecyclePolicy = settings().lifecycle(key.channelId, key.folderId, key.profileId)

    fun traffic(key: ExpertExitKey, id: String, now: Long = clockMs()) {
        lifecycles[key]?.traffic(id, now)
    }

    fun closed(key: ExpertExitKey, id: String, now: Long = clockMs()) {
        lifecycles[key]?.closeFlow(id, now)
    }

    private fun machine(key: ExpertExitKey): ExitLifecycle = lifecycles.getOrPut(key) { ExitLifecycle(lifecyclePolicy(key), clockMs()) }

    suspend fun ensureReady(key: ExpertExitKey, claim: FlowClaim, stamp: AdmissionEpoch): Boolean {
        val (task, firstFlowTimeoutMs) = mutex.withLock {
            if (!current(stamp) || key in sleeping || key.profileId !in inventory().profileIds) {
                return false
            }
            val lifecycle = machine(key)
            lifecycle.resetFailed(clockMs())
            when (val admission = lifecycle.request(claim, clockMs())) {
                FlowAdmission.Ready -> {
                    publish()
                    return true
                }
                is FlowAdmission.Wake -> launchWake(key, admission.ticket)
                is FlowAdmission.Wait -> wakes[key]
                FlowAdmission.QueueFull, FlowAdmission.Unavailable -> null
            }.also { publish() }?.let { it to lifecyclePolicy(key).firstFlowTimeoutMs }
        } ?: return false
        val outcome = withTimeoutOrNull(firstFlowTimeoutMs) { task.awaitUnlessReplaced() }
        return mutex.withLock {
            if (outcome == null || !current(stamp)) {
                lifecycles[key]?.abandon(claim, clockMs())
                publish()
                false
            } else {
                claim.id in outcome.admittedFlowIds
            }
        }
    }

    suspend fun wakeExplicit(
        key: ExpertExitKey,
        expected: ExpertEditorVersion? = null,
        stamp: AdmissionEpoch? = null,
    ): Boolean {
        val decision = mutex.withLock {
            expected?.requireSameExit(report.value, key)
            prepareWake(key, stamp)
        }
        when (decision) {
            Wake.Ready -> return true
            Wake.Unavailable -> return false
            is Wake.Pending -> if (decision.task.awaitUnlessReplaced() == null) return false
        }
        return mutex.withLock { report.value.phase == ExpertSessionPhase.RUNNING && lifecycles[key]?.phase == ExitPhase.READY }
    }

    private sealed interface Wake {
        data object Ready : Wake
        data object Unavailable : Wake
        class Pending(val task: Deferred<WakeCompletion>) : Wake
    }

    private fun prepareWake(key: ExpertExitKey, stamp: AdmissionEpoch?): Wake {
        if (!mayWake(key, stamp)) return Wake.Unavailable
        val recovering = health.needsRecovery(key)
        if (nativeExits[key]?.phase == ExitPhase.READY && !recovering) return Wake.Ready
        wakes[key]?.let { return Wake.Pending(it) }
        val now = clockMs()
        return when {
            stamp != null && recovering && !health.canRetry(key, now) -> Wake.Unavailable
            machine(key).phase == ExitPhase.READY && !recovering -> Wake.Ready
            else -> beginWarmup(key, now).also { publish() }?.let { Wake.Pending(it) } ?: Wake.Unavailable
        }
    }

    private fun mayWake(key: ExpertExitKey, stamp: AdmissionEpoch?): Boolean {
        if (stamp != null && !current(stamp) || key in sleeping) return false
        if (key.profileId !in inventory().profileIds || report.value.phase != ExpertSessionPhase.RUNNING) return false
        val phase = nativeExits[key]?.phase
        return phase != ExitPhase.DRAINING && (phase != ExitPhase.STARTING || key in wakes)
    }

    /** Publish the shared task while the decision still owns the mutex. A new flow can join it immediately. */
    private fun beginWarmup(key: ExpertExitKey, now: Long): Deferred<WakeCompletion>? {
        val lifecycle = machine(key)
        if (health.needsRecovery(key)) lifecycle.health(false, now)
        return when (lifecycle.phase) {
            ExitPhase.STARTING -> wakes[key]
            ExitPhase.DRAINING, ExitPhase.READY -> null
            ExitPhase.DEGRADED, ExitPhase.FAILED, ExitPhase.SLEEPING -> {
                lifecycle.resetFailed(now)
                lifecycle.warm(now)?.let { launchWake(key, it) }
            }
        }
    }

    private class WakeRequest(
        val key: ExpertExitKey,
        val ticket: WakeTicket,
        val stamp: AdmissionEpoch,
        val command: ExpertExitCommand,
        val lifecycle: ExitLifecyclePolicy,
        val timeout: Long,
        val recovering: Boolean,
    )

    private fun launchWake(key: ExpertExitKey, ticket: WakeTicket): Deferred<WakeCompletion> {
        val request = WakeRequest(
            key, ticket, stamp(), nextCommand(), lifecyclePolicy(key), health.schedule().activeTimeoutMs, health.needsRecovery(key),
        )
        lateinit var task: Deferred<WakeCompletion>
        task = scope.async(start = CoroutineStart.LAZY) {
            val result = performWake(request)
            mutex.withLock {
                if (wakes[key] !== task || !current(request.stamp)) return@withLock WakeCompletion()
                finishWake(request, result)
            }
        }
        wakes[key] = task
        task.start()
        return task
    }

    private suspend fun performWake(request: WakeRequest): Result<ExpertProbeResult?> = try {
        val reply = withTimeout(request.lifecycle.startupTimeoutMs) {
            if (request.recovering) {
                backend.recoverExit(request.key, request.command, request.lifecycle)
                val response = withTimeout(request.timeout) {
                    backend.probeExit(request.key, request.timeout, request.command.owner)
                }
                check(response.healthy) { response.reason ?: "Восстановленный выход не подтвердил HTTPS через туннель." }
                response
            } else {
                backend.wakeExit(request.key, request.command, request.lifecycle)
                null
            }
        }
        Result.success(reply)
    } catch (timeout: TimeoutCancellationException) {
        Result.failure(IllegalStateException("Время запуска выхода истекло.", timeout))
    } catch (cancelled: CancellationException) {
        if (!currentCoroutineContext().isActive) throw cancelled
        // A backend can cancel its own operation while every waiting flow is still current.
        Result.failure(IllegalStateException("Запуск выхода прерван.", cancelled))
    } catch (problem: Exception) {
        Result.failure(problem)
    }

    private fun finishWake(request: WakeRequest, result: Result<ExpertProbeResult?>): WakeCompletion {
        val key = request.key
        val completed = machine(key).complete(request.ticket, result.isSuccess, clockMs())
        wakes.remove(key)
        health.reschedule(key)
        if (result.isSuccess && machine(key).phase == ExitPhase.READY) {
            health.ready(key)
            result.getOrNull()?.let { updateHealth(key, it) }
            health.wakeResult(key, null)
            report.reason(ExpertReasonLevel.INFO, "Выход ${key.profileId} готов. Общий TUN сохранён.")
        } else {
            val issue = result.exceptionOrNull()?.let(::safeExpertMessage) ?: "Время запуска выхода истекло."
            health.wakeResult(key, issue)
            report.reason(ExpertReasonLevel.WARNING, "Выход ${key.profileId} не готов: $issue")
        }
        publish()
        return completed
    }

    private class SleepRequest(
        val key: ExpertExitKey,
        val command: ExpertExitCommand,
        val ticket: WakeTicket?,
    )

    /** Only a lifecycle-created ticket may complete that lifecycle. A native
     * shutdown can also happen without a local machine or a local ticket. */
    private fun scheduleSleep(key: ExpertExitKey, ticket: WakeTicket?): SleepRequest {
        val request = SleepRequest(key, nextCommand(), ticket)
        sleeping[key] = request
        probes.remove(key)?.cancel()
        health.pendingSleep(key)
        return request
    }

    private fun invalidateSleeps() {
        sleeping.values.forEach { request ->
            request.ticket?.let { lifecycles[request.key]?.stopped(it, clockMs(), false) }
        }
        sleeping.clear()
    }

    suspend fun sleepExplicit(key: ExpertExitKey, expected: ExpertEditorVersion?) {
        val request = mutex.withLock {
            expected?.requireSameExit(report.value, key)
            if (report.value.phase != ExpertSessionPhase.RUNNING || key in sleeping || key in wakes) return
            val native = nativeExits[key]
            val local = lifecycles[key]
            val counts = local?.snapshot()
            val active = counts != null && counts.busy()
            val available = native == null || native.canSleep()
            val ticket = if (!active && available) local?.requestSleep(clockMs()) else null
            if (active || !available || native == null && ticket == null) {
                report.reason(ExpertReasonLevel.WARNING, "Выход не засыпает: есть соединения либо он ещё запускается.")
                publish()
                return
            }
            scheduleSleep(key, ticket).also { publish() }
        }
        executeSleep(request)
    }

    private fun ExitLifecycleSnapshot.busy() = activeFlows > 0 || pendingFlows > 0

    private fun ExpertExitState.canSleep() =
        activeFlows == 0 && pendingFlows == 0 && phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED)

    private suspend fun executeSleep(request: SleepRequest) {
        var failure: Exception? = null
        try {
            if (mutex.withLock { sleeping[request.key] !== request }) return
            backend.sleepExit(request.key, request.command)
        } catch (cancelled: CancellationException) {
            failure = IllegalStateException("Подтверждение остановки выхода прервано.", cancelled)
            throw cancelled
        } catch (problem: Exception) {
            failure = problem
        } finally {
            withContext(NonCancellable) {
                mutex.withLock { finishSleep(request, failure) }
            }
        }
    }

    private fun finishSleep(request: SleepRequest, failure: Exception?) {
        val key = request.key
        if (sleeping[key] !== request) return
        sleeping.remove(key)
        if (report.value.phase != ExpertSessionPhase.RUNNING || activeOwner() != request.command.owner) return
        request.ticket?.let { lifecycles[key]?.stopped(it, clockMs(), failure == null) }
        health.finishSleep(key, failure)
        if (failure != null) {
            report.reportFailure("Остановка выхода не подтверждена", failure)
        } else {
            report.reason(ExpertReasonLevel.INFO, "Выход ${key.profileId} уснул. Общий TUN продолжает работать.")
        }
        publish()
    }

    /** No observation when the backend abandoned just this request. A timeout is a different result. */
    private suspend fun readProbe(
        key: ExpertExitKey,
        timeoutMs: Long,
        owner: ExpertTunnelAck,
    ): ExpertProbeResult? = try {
        withTimeout(timeoutMs) { backend.probeExit(key, timeoutMs, owner) }
    } catch (_: TimeoutCancellationException) {
        ExpertProbeResult(null, "HTTPS через выход не ответил за $timeoutMs мс.")
    } catch (cancelled: CancellationException) {
        if (!currentCoroutineContext().isActive) throw cancelled
        null
    } catch (failure: Exception) {
        ExpertProbeResult(null, safeExpertMessage(failure))
    }

    suspend fun probe(key: ExpertExitKey, timeoutMs: Long, stamp: AdmissionEpoch): ExpertProbeResult {
        val task = mutex.withLock {
            if (!current(stamp) || key in sleeping) return ExpertProbeResult(null, "Подключение изменилось или выход засыпает.")
            val owner = activeOwner()
            probes[key]?.let { return@withLock it }
            lateinit var created: Deferred<ExpertProbeResult>
            created = scope.async(start = CoroutineStart.LAZY) {
                val result = readProbe(key, timeoutMs, owner)
                mutex.withLock {
                    if (probes[key] === created && current(stamp)) {
                        probes.remove(key)
                        if (result == null) {
                            health.reschedule(key)
                            report.reason(ExpertReasonLevel.INFO, "Проверка выхода ${key.profileId} прервана. Повторим по расписанию.")
                        } else {
                            updateHealth(key, result)
                        }
                        publish()
                    }
                }
                result ?: ExpertProbeResult(null, "Проверка выхода прервана.")
            }
            probes[key] = created
            created.start()
            created
        }
        return task.awaitUnlessReplaced()
            ?: ExpertProbeResult(null, "Проверка отменена при изменении сети или остановке.")
    }

    fun recordSnapshot(event: ExpertBackendEvent.ExitsSnapshot) {
        val keys = event.exits.mapTo(mutableSetOf()) { it.key }
        nativeExits.keys.filter { it !in keys }.forEach { key ->
            health.forget(key)
            sleeping.remove(key)
            lifecycles.remove(key)
            wakes.remove(key)?.cancel()
            probes.remove(key)?.cancel()
        }
        event.exits.forEach(::recordNativeExit)
        event.selections?.let(::recordSelections)
    }

    fun recordSelections(selections: Map<String, ExpertExitKey>) {
        nativeSelections = selections.toMap()
    }

    fun recordNativeExit(native: ExpertExitState) {
        // A fresh user flow or a native state change outranks an outstanding
        // reply. Never turn a later active snapshot into a sleeping exit.
        if (native.activeFlows > 0 ||
            native.pendingFlows > 0 ||
            native.phase !in setOf(ExitPhase.READY, ExitPhase.DEGRADED, ExitPhase.DRAINING)
        ) {
            sleeping.remove(native.key)?.ticket?.let { lifecycles[native.key]?.stopped(it, clockMs(), false) }
        }
        if (native.phase in setOf(ExitPhase.SLEEPING, ExitPhase.FAILED) && native.key !in wakes) {
            // The core may put an idle exit to sleep on its own. An earlier
            // successful warm-up is no longer evidence that it is available.
            val local = lifecycles[native.key]?.snapshot()
            if (local?.activeFlows == 0 && local.pendingFlows == 0) lifecycles.remove(native.key)
        }
        health.recordNative(native)
        if (native.phase !in setOf(ExitPhase.READY, ExitPhase.DEGRADED)) probes.remove(native.key)?.cancel()
    }

    fun updateHealth(key: ExpertExitKey, result: ExpertProbeResult) {
        val now = clockMs()
        val retryAt = health.update(key, result, now, lifecycles[key]) ?: return
        if (key in sleeping || key in wakes || key.profileId !in inventory().profileIds) return
        health.startedRecovery(key, retryAt)
        beginWarmup(key, now)
    }

    private class Work(val stops: List<SleepRequest>, val checks: List<ExpertExitKey>, val stamp: AdmissionEpoch)

    suspend fun tick() {
        val work = mutex.withLock {
            if (report.value.phase != ExpertSessionPhase.RUNNING) return
            val now = clockMs()
            val stops = mutableListOf<SleepRequest>()
            lifecycles.filterKeys { it !in nativeExits }.forEach { (key, lifecycle) ->
                val result = lifecycle.tick(now)
                result.cancelWakeTicket?.let { wakes.remove(key)?.cancel() }
                result.stopTicket?.let { stops += scheduleSleep(key, it) }
            }
            val checks = if (report.value.capabilities.nativeHealthRecovery) {
                emptyList()
            } else {
                health.due(now).filter { key ->
                    val phase = nativeExits[key]?.phase ?: lifecycles[key]?.phase
                    phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED) && key !in probes && key !in sleeping
                }
            }
            publish()
            Work(stops, checks, stamp())
        }
        work.stops.forEach { request -> scope.launch { executeSleep(request) } }
        work.checks.forEach { key -> scope.launch { probe(key, health.schedule().activeTimeoutMs, work.stamp) } }
    }

    fun beginMaintenance() {
        val interval = timing.maintenanceIntervalMs ?: return
        maintenance?.cancel()
        maintenance = scope.launch {
            while (true) {
                delay(interval)
                tick()
            }
        }
    }
}
