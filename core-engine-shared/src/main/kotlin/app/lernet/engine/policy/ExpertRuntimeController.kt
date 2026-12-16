package app.lernet.engine.policy

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.ProgramRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Shared orchestration. Platform code supplies permissions, durable storage and actual native operations. */
class ExpertRuntimeController(
    initial: NetworkPolicy,
    initialInventory: PolicyInventory,
    private val platform: RoutePlatform,
    private val backend: ExpertRuntimeBackend,
    persistence: ExpertPolicyPersistence,
    private val scope: CoroutineScope,
    initialDraft: NetworkPolicy = initial,
    onDiagnostic: (String) -> Unit = {},
    private val timing: ExpertRuntimeTiming = ExpertRuntimeTiming(),
) {
    private val mutex = Mutex()
    private val session = PolicyApplySession(initial, platform).also { it.edit(initialDraft) }
    private val report = ExpertRuntimeReport(
        ExpertRuntimeState(capabilities = backend.capabilities, saved = session.saved, draft = session.draft),
        timing, onDiagnostic,
    )
    private val editor = ExpertRuntimeEditor(session, platform, persistence, initialInventory, report)
    private val network = ExpertNetworkEvents(report)

    /** Keep the exact inventory accepted by the backend, even if a newer edit arrives in flight. */
    private class Rules(val policy: NetworkPolicy, val inventory: PolicyInventory, val program: PolicyProgram)

    private var active: Rules? = null
    private var starting: Rules? = null
    private val lostDuringStart = mutableSetOf<TunIdentity>()
    private var shutdownUnconfirmed = false
    private val exits = ExpertExitRuntime(
        mutex, backend, scope, report, timing,
        policy = { active?.policy ?: starting?.policy ?: session.saved },
        inventory = { active?.inventory ?: editor.inventory },
        publish = ::publish,
    )
    private val history = ExpertConnectionLedger(mutex, backend, report, exits, timing)
    val state: StateFlow<ExpertRuntimeState> = report.state

    init {
        publish()
        scope.launch { backend.events.collect { event -> onBackendEvent(event) } }
    }

    fun dispatch(intent: ExpertIntent): Job = scope.launch { handle(intent) }

    suspend fun handle(intent: ExpertIntent) = handle(intent, null)

    suspend fun handle(intent: ExpertIntent, expected: ExpertEditorVersion?) {
        when (intent) {
            ExpertIntent.Start -> start()
            ExpertIntent.Stop -> stop()
            is ExpertIntent.Workspace -> mutex.withLock {
                editor.handle(intent, expected)
                publish()
            }
            ExpertIntent.ApplySaved -> applySaved(expected)
            is ExpertIntent.WakeExit -> exits.wakeExplicit(intent.key, expected)
            is ExpertIntent.SleepExit -> exits.sleepExplicit(intent.key, expected)
            ExpertIntent.NetworkChanged -> mutex.withLock {
                exits.networkChanged()
                publish()
            }
            ExpertIntent.Tick -> exits.tick()
            ExpertIntent.ClearConnectionHistory -> history.clear(expected)
        }
    }

    suspend fun prepareVpnHandover(expected: NetworkPolicy, target: PolicyTarget.Profile): Boolean = mutex.withLock {
        editor.prepareVpnHandover(expected, target).also { publish() }
    }

    /** Resume the acknowledged policy while the editor keeps its selected template. The host verifies the persisted fingerprint. */
    suspend fun restore(policy: NetworkPolicy) = start(policy)

    /** Native first-flow admission calls this before opening a physical exit. It must never bypass a Blocked result. */
    suspend fun requestExit(rule: ProgramRule, flowId: String): ExpertExitResolution =
        requestExit(rule.target, flowId, rule.protected)

    suspend fun requestExit(exit: PolicyExit, flowId: String, protected: Boolean = true): ExpertExitResolution =
        exits.admission.requestExit(exit, flowId, protected)

    private suspend fun prepareStart(attempt: Long, restoredPolicy: NetworkPolicy?): PolicyProgram? {
        val capabilities = backend.negotiateCapabilities()
        return mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (report.generation != attempt || report.value.phase != ExpertSessionPhase.STARTING) return@withLock null
            report.value = report.value.copy(capabilities = capabilities)
            if (!capabilities.supportsAtomicApply) {
                report.value = report.value.copy(
                    phase = ExpertSessionPhase.STOPPED, desiredEnabled = false,
                    errors = report.errorsWithPersistence(listOf("Ядро не подтвердило постоянный TUN и независимые выходы.")),
                )
                report.reason(ExpertReasonLevel.ERROR, "Эксперт недоступен: перезапуск обычного VPN не сохраняет общий TUN.")
                report.note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to "capabilities")
                return@withLock null
            }
            val policy = restoredPolicy ?: session.saved
            val program = PolicyProgramCompiler.compile(policy, editor.inventory, platform)
            if (!program.isValid) {
                report.value = report.value.copy(
                    phase = ExpertSessionPhase.STOPPED, desiredEnabled = false,
                    errors = report.errorsWithPersistence(program.errors.map { it.message }),
                )
                report.note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to "compile")
                return@withLock null
            }
            report.value = report.value.copy(
                phase = ExpertSessionPhase.STARTING, desiredEnabled = true, networkReason = null, networkRecovering = false,
                errors = report.errorsWithPersistence(emptyList()),
            )
            report.reason(ExpertReasonLevel.INFO, "Создаём общий TUN. Подтверждение работающей схемы ожидается от ядра.")
            lostDuringStart.clear()
            starting = Rules(policy, editor.inventory, program)
            program
        }
    }

    /** The editor can hold the lock when an operation fails. Finish its state transition even if the caller goes away. */
    private suspend fun finishIfCurrent(attempt: Long, action: () -> Unit) = withContext(NonCancellable) {
        mutex.withLock {
            if (report.generation == attempt) action()
        }
    }

    private suspend fun start(restoredPolicy: NetworkPolicy? = null) {
        val attempt = mutex.withLock {
            if (report.value.phase !in setOf(ExpertSessionPhase.STOPPED, ExpertSessionPhase.FAILED)) return
            if (report.value.tun != null || shutdownUnconfirmed) {
                report.reason(ExpertReasonLevel.ERROR, "Сначала останови прежний обработчик сети.")
                return
            }
            report.value = report.value.copy(
                phase = ExpertSessionPhase.STARTING, desiredEnabled = true, networkReason = null, networkRecovering = false,
                errors = report.errorsWithPersistence(emptyList()),
            )
            report.nextGeneration()
        }
        val program = try {
            prepareStart(attempt, restoredPolicy) ?: return
        } catch (cancelled: CancellationException) {
            cancelStartup(attempt)
            throw cancelled
        } catch (failure: Exception) {
            finishIfCurrent(attempt) {
                report.value = report.value.copy(phase = ExpertSessionPhase.FAILED)
                report.note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to "capabilities")
                report.reportFailure("Не удалось подготовить запуск ядра", failure)
            }
            return
        }
        try {
            currentCoroutineContext().ensureActive()
            val ack = backend.start(program)
            val accepted = mutex.withLock { acceptStart(attempt, ack) }
            if (!accepted) releaseRejectedStart(attempt, ack)
        } catch (cancelled: CancellationException) {
            cancelStartup(attempt)
            throw cancelled
        } catch (failure: ExpertStateUncertainException) {
            startFailed(attempt, failure, uncertain = true)
        } catch (failure: Exception) {
            startFailed(attempt, failure, uncertain = false)
        }
    }

    private fun acceptStart(attempt: Long, ack: ExpertTunnelAck): Boolean {
        if (report.generation != attempt || report.value.phase != ExpertSessionPhase.STARTING) return false
        val candidate = requireNotNull(starting)
        val earlyStop = ack.identity in lostDuringStart
        if (earlyStop || ack.revision != candidate.program.revision || !session.tunnelStarted(ack.identity, ack.revision)) {
            rejectedStart(ack.identity, earlyStop)
            return false
        }
        lostDuringStart.clear()
        active = candidate
        starting = null
        report.value = history.started(ack.identity, candidate.policy).copy(
            phase = ExpertSessionPhase.RUNNING,
            tun = ack.identity,
            runningSinceEpochMs = timing.wallClockMs(),
            directNetwork = null,
        )
        report.reason(ExpertReasonLevel.INFO, "Общий TUN запущен. Ядро подтвердило версию ${ack.revision}.")
        report.note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "ready", "code" to ack.revision.toString())
        report.reportInactiveProtections(candidate.program)
        publish()
        exits.beginMaintenance()
        return true
    }

    private fun rejectedStart(tun: TunIdentity, earlyStop: Boolean) {
        shutdownUnconfirmed = true
        val error = if (earlyStop) {
            "Туннель остановился во время запуска."
        } else {
            "Ядро подтвердило другую версию схемы или не сообщило идентификатор TUN."
        }
        val identity = tun.takeIf { it.instanceId.isNotBlank() && it.interfaceId?.isBlank() != true }
        report.value = report.value.copy(
            phase = ExpertSessionPhase.FAILED, tun = identity, errors = report.errorsWithPersistence(listOf(error)),
        )
        report.reason(ExpertReasonLevel.ERROR, error)
        report.note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to if (earlyStop) "stopped" else "revision")
        publish()
    }

    private suspend fun releaseRejectedStart(attempt: Long, ack: ExpertTunnelAck) {
        backend.stop(ack.identity)
        mutex.withLock {
            if (report.generation == attempt && shutdownUnconfirmed) {
                shutdownUnconfirmed = false
                starting = null
                report.value = report.value.copy(tun = null)
                publish()
            }
        }
    }

    private suspend fun startFailed(attempt: Long, failure: Exception, uncertain: Boolean) {
        finishIfCurrent(attempt) {
            starting = null
            lostDuringStart.clear()
            if (uncertain) shutdownUnconfirmed = true
            report.value = report.value.copy(phase = ExpertSessionPhase.FAILED)
            report.reportFailure(
                if (shutdownUnconfirmed) "Состояние TUN не подтверждено; повтори «Остановить»" else "Общий TUN не запущен",
                failure,
            )
            report.note(
                DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail",
                "code" to if (shutdownUnconfirmed) "uncertain" else "start",
            )
            publish()
        }
    }

    private suspend fun cancelStartup(attemptGeneration: Long) = withContext(NonCancellable) {
        val owned = mutex.withLock {
            val stillStarting = report.value.phase == ExpertSessionPhase.STARTING ||
                report.value.phase == ExpertSessionPhase.FAILED &&
                starting != null
            if (report.generation != attemptGeneration || !stillStarting) {
                false
            } else {
                shutdownUnconfirmed = true
                starting = null
                session.tunnelStopped()
                report.value = report.value.copy(phase = ExpertSessionPhase.STOPPING)
                report.reason(ExpertReasonLevel.WARNING, "Запуск прерван. Освобождаем созданный обработчик сети.")
                report.note(DiagEvent.START_CANCEL, DiagKind.EDGE, "outcome" to "cancel")
                publish()
                true
            }
        }
        if (!owned) return@withContext
        try {
            backend.stop(null)
            mutex.withLock {
                if (report.generation == attemptGeneration) {
                    clearSession()
                    publish()
                }
            }
        } catch (failure: Exception) {
            mutex.withLock {
                if (report.generation == attemptGeneration) {
                    report.value = report.value.copy(phase = ExpertSessionPhase.FAILED)
                    report.reportFailure("Остановка прерванного запуска не подтверждена; нажми «Остановить»", failure)
                    publish()
                }
            }
        }
    }

    private suspend fun stop() {
        val operation = mutex.withLock {
            report.value = report.value.copy(desiredEnabled = false, networkReason = null, networkRecovering = false)
            if (report.value.phase == ExpertSessionPhase.STOPPED || report.value.phase == ExpertSessionPhase.STOPPING) return
            val identity = report.value.tun
            // The data path is no longer observed. Ownership remains until the backend confirms closure.
            withdrawSession(ExpertSessionPhase.STOPPING)
            publish()
            report.generation to identity
        }
        try {
            backend.stop(operation.second)
            finishIfCurrent(operation.first) {
                clearSession()
                report.value = report.value.copy(errors = report.errorsWithPersistence(emptyList()))
                report.reason(ExpertReasonLevel.INFO, "Эксперт остановлен. Общий TUN освобождён.")
                publish()
            }
        } catch (cancelled: CancellationException) {
            finishIfCurrent(operation.first) {
                if (report.value.phase == ExpertSessionPhase.STOPPING) {
                    report.value = report.value.copy(phase = ExpertSessionPhase.FAILED)
                    report.reportFailure("Остановка прервана. Состояние TUN не подтверждено, повтори «Остановить».", cancelled)
                    publish()
                }
            }
            throw cancelled
        } catch (failure: Exception) {
            finishIfCurrent(operation.first) {
                report.value = report.value.copy(phase = ExpertSessionPhase.FAILED)
                report.reportFailure("Не удалось подтвердить остановку TUN", failure)
                publish()
            }
        }
    }

    private class Application(
        val generation: Long,
        val tun: TunIdentity,
        val ticket: PolicyApplyTicket,
        val rules: Rules,
    )

    private fun requestApplication(expected: ExpertEditorVersion?): Application? {
        expected?.requireCurrent(report.value)
        val tun = report.value.tun
        if (report.value.phase != ExpertSessionPhase.RUNNING || tun == null) {
            report.reason(ExpertReasonLevel.WARNING, "Для применения сначала включи Эксперт.")
            return null
        }
        val inventory = editor.inventory
        return when (val candidate = session.requestApply(inventory, report.value.capabilities, tun)) {
            is PolicyApplyRequest.Rejected -> {
                report.value = report.value.copy(errors = report.errorsWithPersistence(candidate.reasons))
                null
            }
            is PolicyApplyRequest.Ready -> {
                val rules = Rules(session.saved, inventory, candidate.program)
                publish()
                Application(report.generation, tun, candidate.ticket, rules)
            }
        }
    }

    private suspend fun applySaved(expected: ExpertEditorVersion?) {
        val request = mutex.withLock { requestApplication(expected) } ?: return
        try {
            val ack = backend.apply(request.rules.program, request.tun)
            finishIfCurrent(request.generation) {
                when {
                    ack.revision != request.ticket.revision ->
                        unconfirmedApply("Ядро сообщило другую версию. Работающая схема не подтверждена.")
                    !session.acknowledge(request.ticket, ack.identity) || ack.identity != request.tun ->
                        unconfirmedApply(session.state.error ?: "Ядро не подтвердило текущую схему.")
                    else -> acceptApplication(request)
                }
                publish()
            }
        } catch (cancelled: CancellationException) {
            finishIfCurrent(request.generation) {
                unconfirmedApply("Применение прервано. Активная версия ядра не подтверждена.")
                publish()
            }
            throw cancelled
        } catch (failure: ExpertStateUncertainException) {
            finishIfCurrent(request.generation) {
                unconfirmedApply("Ответ ядра неоднозначен. Активная версия не подтверждена. ${safeExpertMessage(failure)}")
                publish()
            }
        } catch (failure: Exception) {
            finishIfCurrent(request.generation) {
                session.acknowledge(request.ticket, request.tun, safeExpertMessage(failure))
                report.reportFailure("Схема не применена. Прежняя версия сохранена в ядре", failure)
                publish()
            }
        }
    }

    private fun acceptApplication(request: Application) {
        val next = request.rules
        val preserveSchedule = !report.value.capabilities.nativeHealthRecovery &&
            active?.program?.rules == next.program.rules &&
            active?.inventory == next.inventory
        active = next
        report.value = report.value.copy(
            policyHistory = report.value.policyHistory.acknowledged(request.tun, next.policy),
        )
        report.reportInactiveProtections(next.program)
        exits.rulesApplied(preserveSchedule)
        report.value = report.value.copy(errors = report.errorsWithPersistence(emptyList()))
        report.reason(ExpertReasonLevel.INFO, "Новые правила применены без замены общего TUN.")
    }

    private fun unconfirmedApply(cause: String) {
        withdrawSession(ExpertSessionPhase.FAILED)
        val message = "$cause Нажми «Остановить» перед новым запуском."
        report.value = report.value.copy(errors = report.errorsWithPersistence(listOf(message)))
        report.reason(ExpertReasonLevel.ERROR, message)
    }

    suspend fun onBackendEvent(event: ExpertBackendEvent) = mutex.withLock {
        if (event is ExpertBackendEvent.TunnelLost &&
            report.value.phase == ExpertSessionPhase.STARTING &&
            starting != null
        ) {
            lostDuringStart += event.identity
            return@withLock
        }
        if (report.value.phase != ExpertSessionPhase.RUNNING) return@withLock
        if (event.identity != null && event.identity != report.value.tun) return@withLock
        if (event.revision != null && event.revision != session.state.appliedRevision) return@withLock
        acceptEvent(event)
        publish()
    }

    private fun acceptEvent(event: ExpertBackendEvent) {
        when (event) {
            is ExpertBackendEvent.NetworkStatus -> network.status(event)
            is ExpertBackendEvent.DirectNetworkSnapshot -> network.observe(event)
            is ExpertBackendEvent.UserTraffic -> exits.traffic(event.key, event.flowId)
            is ExpertBackendEvent.FlowClosed -> {
                report.note(DiagEvent.FLOW_KEEP, DiagKind.EDGE, "outcome" to "close")
                exits.closed(event.key, event.flowId)
            }
            is ExpertBackendEvent.Health -> exits.updateHealth(event.key, event.result)
            is ExpertBackendEvent.NetworkChanged -> if (network.changed(event.epoch)) exits.networkChanged()
            is ExpertBackendEvent.TunnelLost -> lostTunnel(event)
            is ExpertBackendEvent.Observation -> history.merge(listOf(event.connection))
            is ExpertBackendEvent.ObservationHistory -> history.merge(event.connections, event)
            is ExpertBackendEvent.ExitStatus -> exits.recordNativeExit(event.state)
            is ExpertBackendEvent.ExitsSnapshot -> exits.recordSnapshot(event)
            is ExpertBackendEvent.FolderSelectionsSnapshot -> exits.recordSelections(event.selections)
            is ExpertBackendEvent.RetiredCleanupSnapshot -> network.recordRetiredCleanup(event.failures)
        }
    }

    /** Losing the data path says nothing about descriptor closure or revocation of system permissions. */
    private fun lostTunnel(event: ExpertBackendEvent.TunnelLost) {
        if (event.identity != report.value.tun) return
        withdrawSession(ExpertSessionPhase.FAILED)
        val message = "Туннель прерван. Перед новым запуском нажмите «Остановить»."
        report.value = report.value.copy(
            phase = ExpertSessionPhase.FAILED,
            tun = event.identity,
            networkReason = message,
            networkRecovering = false,
            directNetwork = null,
            errors = report.errorsWithPersistence(listOf(message)),
        )
        report.reason(ExpertReasonLevel.ERROR, "Общий TUN потерян: ${event.reason}")
    }

    private fun publish() {
        val state = editor.snapshot(report.value)
        val applied = active
        val snapshot = state.copy(
            appliedRevision = session.state.appliedRevision,
            appliedPolicy = applied?.policy,
            appliedProgram = applied?.program,
            directNetwork = state.directNetwork.takeIf { applied?.program === state.appliedProgram },
            applying = session.state.phase == PolicyApplyPhase.APPLYING,
        )
        report.value = exits.snapshot(snapshot)
    }

    private fun withdrawSession(phase: ExpertSessionPhase) {
        report.nextGeneration()
        session.tunnelStopped()
        clearSession(phase)
    }

    private fun clearSession(phase: ExpertSessionPhase = ExpertSessionPhase.STOPPED) {
        exits.stop()
        network.reset()
        active = null
        starting = null
        lostDuringStart.clear()
        shutdownUnconfirmed = phase != ExpertSessionPhase.STOPPED
        // We cannot infer a closing time for flows that were active in the last confirmed sample.
        val current = report.value
        report.value = current.copy(
            phase = phase, tun = current.tun.takeIf { shutdownUnconfirmed },
            appliedRevision = null, appliedPolicy = null, appliedProgram = null, applying = false,
            runningSinceEpochMs = null, networkReason = null, networkRecovering = false, directNetwork = null,
            connections = current.connections.map { if (it.active == true) it.copy(active = null) else it },
            policyHistory = current.policyHistory.afterClear(null, current.connections),
            exits = emptyList(), actualFolderSelections = emptyMap(), selectedFolderProfiles = emptyMap(),
            admittedFolderExits = emptySet(),
            retiredCleanupFailures = if (shutdownUnconfirmed) current.retiredCleanupFailures else emptyList(),
        )
    }
}
