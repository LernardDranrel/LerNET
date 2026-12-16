package app.lernet.engine.policy

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.UserText
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasEditing
import app.lernet.routing.policy.PolicyDraftMerge
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.ProgramRule
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.routing.policy.normalizedFolderSelections
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** Shared orchestration. Platform code supplies permissions, durable storage and actual native operations. */
class ExpertRuntimeController(
    initial: NetworkPolicy,
    initialInventory: PolicyInventory,
    private val platform: RoutePlatform,
    private val backend: ExpertRuntimeBackend,
    private val persistence: ExpertPolicyPersistence,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    initialDraft: NetworkPolicy = initial,
    private val probeSchedule: ExpertProbeSchedule? = null,
    private val nextProbeIntervalMs: (() -> Long)? = null,
    /** Pause before an unavailable exit is looked at again; argument is the folder cooldown. */
    private val nextRecheckMs: (Long) -> Long = { atLeast -> RecheckJitter.nextMs(atLeastMs = atLeast) },
    private val maintenanceIntervalMs: Long? = 1_000,
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val onDiagnostic: (String) -> Unit = {},
) {
    private val mutex = Mutex()
    private val session = PolicyApplySession(initial, platform).also { it.edit(initialDraft) }
    private var inventory = initialInventory
    private var generation = 0L
    private var exitCommandOrder = 0L
    private val sleeping = mutableMapOf<ExpertExitKey, SleepRequest>()
    private var networkEpoch = 0L
    private var lastNativeNetworkEpoch: Long? = null
    private var reasonSequence = 0L
    private var maintenance: Job? = null
    private val lifecycles = linkedMapOf<ExpertExitKey, ExitLifecycle>()
    private val wakes = mutableMapOf<ExpertExitKey, Deferred<WakeCompletion>>()
    private val probes = mutableMapOf<ExpertExitKey, Deferred<ExpertProbeResult>>()

    // Last reply is a fact presented to the user. Selection can keep the earlier
    // healthy sample until the failure threshold and always runs on monotonic time.
    private data class ExitReading(
        val ranking: ExitHealthSample,
        val checkedAtEpochMs: Long,
        val latencyMs: Long?,
    )
    private val samples = mutableMapOf<ExpertExitKey, ExitReading>()
    private val failureCounts = mutableMapOf<ExpertExitKey, Int>()
    private val probeDue = mutableMapOf<ExpertExitKey, Long>()
    private val recoveryDue = mutableMapOf<ExpertExitKey, Long>()
    private val exitReasons = mutableMapOf<ExpertExitKey, String>()
    private val folderSelections = mutableMapOf<FolderKey, String>()
    private val recoveringFolders = mutableSetOf<FolderKey>()
    private val stability = mutableMapOf<ExpertExitKey, ExitStability>()
    private val nativeExits = linkedMapOf<ExpertExitKey, ExpertExitState>()
    private var nativeSelections: Map<String, ExpertExitKey> = emptyMap()
    private var compiledDraft: PolicyProgram? = PolicyProgramCompiler.compile(session.draft, inventory, platform)
    private var compiledPolicy: NetworkPolicy? = session.draft
    private var compiledInventory: PolicyInventory? = inventory
    private var deferredWorkspace: ExpertIntent.WorkspaceChanged? = null
    private var activePolicy: NetworkPolicy? = null
    private var activeProgram: PolicyProgram? = null
    private var activeInventory: PolicyInventory? = null
    private var startingSnapshot: Pair<NetworkPolicy, PolicyInventory>? = null

    // A native poll or VpnService callback may finish while start() is returning its identity.
    private val lostDuringStart = mutableSetOf<TunIdentity>()
    private var applyingSnapshot: Pair<NetworkPolicy, PolicyInventory>? = null
    private var shutdownUnconfirmed = false
    private var draftPersistenceError: String? = null
    private var nativeConnectionDroppedCount = 0L
    private var localConnectionDroppedCount = 0L
    private val clearedConnectionIds = linkedSetOf<Pair<TunIdentity?, String>>()
    private val historyMutex = Mutex()
    private val mutableState = MutableStateFlow(
        ExpertRuntimeState(
            capabilities = backend.capabilities, saved = session.saved, draft = session.draft,
            draftErrors = compiledDraft?.errors.orEmpty().map { it.message },
            inactiveNodeIds = compiledDraft?.inactiveNodeIds.orEmpty(),
            inactiveProtections = compiledDraft?.inactiveProtections.orEmpty(),
        ),
    )
    val state: StateFlow<ExpertRuntimeState> = mutableState.asStateFlow()

    init {
        require(maintenanceIntervalMs == null || maintenanceIntervalMs > 0)
        scope.launch { backend.events.collect { event -> onBackendEvent(event) } }
    }

    fun dispatch(intent: ExpertIntent): Job = scope.launch { handle(intent) }

    suspend fun handle(intent: ExpertIntent) = handle(intent, null)

    suspend fun handle(intent: ExpertIntent, expected: ExpertEditorVersion?) {
        when (intent) {
            ExpertIntent.Start -> start()
            ExpertIntent.Stop -> stop()
            is ExpertIntent.Edit -> mutex.withLock {
                session.edit(intent.policy)
                persistDraft()
                publish()
            }
            is ExpertIntent.EditChecked -> mutex.withLock {
                val updated = PolicyDraftMerge.merge(intent.base, intent.policy, session.draft)
                session.edit(updated)
                persistDraft()
                publish()
            }
            is ExpertIntent.UpdateLayout -> mutex.withLock {
                // Layout changes are merged independently of semantic rule edits.
                if (intent.clear) expected?.requireCurrent(mutableState.value)
                val updated = PolicyCanvasEditing.update(
                    session.draft, intent.scope, intent.points, intent.clear, inventory
                )
                session.edit(updated)
                persistDraft()
                publish()
            }
            ExpertIntent.SaveDraft -> mutex.withLock {
                expected?.requireCurrent(mutableState.value)
                if (!session.hasDraftChanges) {
                    if (draftPersistenceError != null) persistDraft()
                    publish()
                    return@withLock
                }
                try {
                    val errors = session.save(inventory) { persistence.persist(it, it) }
                    if (errors.isEmpty()) draftPersistenceError = null
                    mutableState.value = mutableState.value.copy(
                        errors = errorsWithPersistence(errors), draftPersistenceError = draftPersistenceError,
                    )
                    if (errors.isEmpty()) reason(ExpertReasonLevel.INFO, "Схема сохранена. Работающие правила меняются после применения.")
                } catch (failure: Exception) {
                    reportPersistenceFailure("Не удалось сохранить схему", failure)
                }
                publish()
            }
            ExpertIntent.DiscardDraft -> mutex.withLock {
                expected?.requireCurrent(mutableState.value)
                replaceDraft(session.saved)
                publish()
            }
            ExpertIntent.RestoreAppliedToDraft -> mutex.withLock {
                expected?.requireCurrent(mutableState.value)
                val applied = activePolicy
                if (applied != null) {
                    replaceDraft(applied)
                } else {
                    reason(ExpertReasonLevel.WARNING, "Работающая версия схемы не подтверждена.")
                }
                publish()
            }
            ExpertIntent.ApplySaved -> applySaved(expected)
            is ExpertIntent.InventoryChanged -> mutex.withLock {
                inventory = intent.inventory
                val candidate = PolicyProgramCompiler.compile(session.saved, inventory, platform)
                mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(candidate.errors.map { it.message }))
                publish()
            }
            is ExpertIntent.WorkspaceChanged -> mutex.withLock {
                if (session.replaceWorkspace(intent.saved, intent.draft)) {
                    inventory = intent.inventory
                    val candidate = PolicyProgramCompiler.compile(session.saved, inventory, platform)
                    mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(candidate.errors.map { it.message }))
                } else {
                    if (session.state.phase == PolicyApplyPhase.APPLYING && intent.saved.revision >= session.saved.revision) {
                        deferredWorkspace = intent
                    }
                    reason(ExpertReasonLevel.WARNING, "Обновление рабочей области отложено: применяется схема либо получена старая версия.")
                }
                publish()
            }
            is ExpertIntent.WakeExit -> wakeExplicit(intent.key, expected)
            is ExpertIntent.SleepExit -> sleepExplicit(intent.key, expected)
            ExpertIntent.NetworkChanged -> mutex.withLock {
                invalidateNetworkHealth()
                publish()
            }
            ExpertIntent.Tick -> tick()
            ExpertIntent.ClearConnectionHistory -> clearHistory(expected)
        }
    }

    private data class HistorySelection(
        val generation: Long,
        val owner: TunIdentity?,
        val revision: Long?,
        val keys: Set<Pair<TunIdentity?, String>>,
    )

    private suspend fun clearHistory(expected: ExpertEditorVersion?) {
        if (!historyMutex.tryLock()) return
        try {
            val selection = mutex.withLock {
                val state = mutableState.value
                expected?.requireSameHistory(state)
                if (state.tun != null && state.appliedRevision == null) {
                    mutableState.value = state.copy(historyClearIssue = "Перед очисткой истории нажмите «Остановить».")
                    return
                }
                val keys = state.connections.asSequence()
                    .filter { state.tun == null || it.identity != state.tun || it.active == false }
                    .map { it.identity to it.id }.toSet()
                if (keys.isEmpty()) {
                    // There may be an acknowledged revision and no rows after Stop,
                    // or the last completed row aged out while the dialog was open.
                    mutableState.value = state.copy(
                        historyClearIssue = null,
                        policyHistory = state.policyHistory.afterClear(activePolicy, state.connections),
                    )
                    return
                }
                mutableState.value = state.copy(historyClearing = true, historyClearIssue = null)
                HistorySelection(generation, state.tun, state.appliedRevision, keys)
            }
            // Never hold the controller mutex over I/O. Stop, Apply and fresh polls may finish first.
            var acknowledged = false
            try {
                val owner = selection.owner
                if (owner != null) {
                    val ids = selection.keys.filter { it.first == owner }.mapTo(linkedSetOf()) { it.second }
                    if (ids.isNotEmpty()) backend.clearClosed(owner, requireNotNull(selection.revision), ids)
                }
                acknowledged = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed or lost acknowledgement is retryable. Never show a native error body.
            } finally {
                withContext(NonCancellable) {
                    mutex.withLock { finishClear(selection, acknowledged) }
                }
            }
        } finally {
            historyMutex.unlock()
        }
    }

    private fun finishClear(selection: HistorySelection, acknowledged: Boolean) {
        val state = mutableState.value.copy(historyClearing = false)
        if (selection.generation != generation || selection.owner != state.tun) {
            mutableState.value = state
            return
        }
        if (!acknowledged) {
            val message = "Ядро не подтвердило очистку истории. Записи остались в списке. Повторите ещё раз."
            mutableState.value = state.copy(historyClearIssue = message)
            reason(ExpertReasonLevel.WARNING, message)
            return
        }
        // Keep a bounded memory of cleared IDs, even when a fresh empty poll is
        // followed by a delayed older poll. Native IDs never repeat within a TUN.
        if (state.tun != null) {
            clearedConnectionIds.addAll(selection.keys.filter { it.first == state.tun })
            while (clearedConnectionIds.size > 2 * MAX_CONNECTIONS) clearedConnectionIds.remove(clearedConnectionIds.first())
        }
        val retained = state.connections.filterNot { (it.identity to it.id) in selection.keys }
        mutableState.value = state.copy(
            connections = retained, historyClearIssue = null, historyChange = state.historyChange + 1,
            policyHistory = state.policyHistory.afterClear(activePolicy, retained),
        )
        reason(ExpertReasonLevel.INFO, "Завершённые соединения удалены из истории.")
    }

    /** Persist the confirmed VPN path before stopping Simple. A stale prompt never replaces newer user rules. */
    suspend fun prepareVpnHandover(expected: NetworkPolicy, target: PolicyTarget.Profile): Boolean = mutex.withLock {
        val current = mutableState.value
        if (current.phase !in setOf(ExpertSessionPhase.STOPPED, ExpertSessionPhase.FAILED) ||
            current.tun != null ||
            current.applying ||
            session.saved != expected ||
            !ExpertVpnHandover.available(session.saved, session.draft)
        ) {
            val message = "Схема изменилась. Проверь основной путь и повтори включение."
            mutableState.value = current.copy(errors = listOf(message))
            reason(ExpertReasonLevel.WARNING, message)
            return@withLock false
        }
        val next = expected.copy(
            revision = Math.addExact(expected.revision, 1),
            device = expected.device.copy(defaultTarget = target)
        )
        val program = PolicyProgramCompiler.compile(next, inventory, platform)
        if (!program.isValid) {
            mutableState.value = current.copy(errors = program.errors.map { it.message })
            return@withLock false
        }
        try {
            persistence.persist(next, next)
        } catch (failure: Exception) {
            reportPersistenceFailure("Не удалось сохранить основной VPN-путь", failure)
            publish()
            return@withLock false
        }
        check(session.replaceWorkspace(next, next)) { "Confirmed handover policy could not be adopted" }
        draftPersistenceError = null
        reason(ExpertReasonLevel.INFO, "Текущий VPN выбран основным путём Эксперта.")
        publish()
        true
    }

    /** Resume the acknowledged policy while the editor keeps its selected template. The host verifies the persisted fingerprint. */
    suspend fun restore(policy: NetworkPolicy) = start(policy)

    private suspend fun prepareStart(attempt: Long, restoredPolicy: NetworkPolicy?): PolicyProgram? {
        val capabilities = backend.negotiateCapabilities()
        return mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (generation != attempt || mutableState.value.phase != ExpertSessionPhase.STARTING) return@withLock null
            mutableState.value = mutableState.value.copy(capabilities = capabilities)
            if (!capabilities.preservesTun || !capabilities.atomicRules || !capabilities.independentExits) {
                mutableState.value = mutableState.value.copy(
                    phase = ExpertSessionPhase.STOPPED, desiredEnabled = false,
                    errors = errorsWithPersistence(listOf("Ядро не подтвердило постоянный TUN и независимые выходы.")),
                )
                reason(ExpertReasonLevel.ERROR, "Эксперт недоступен: перезапуск обычного VPN не сохраняет общий TUN.")
                note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to "capabilities")
                return@withLock null
            }
            val policy = restoredPolicy ?: session.saved
            val program = PolicyProgramCompiler.compile(policy, inventory, platform)
            if (!program.isValid) {
                mutableState.value = mutableState.value.copy(
                    phase = ExpertSessionPhase.STOPPED, desiredEnabled = false,
                    errors = errorsWithPersistence(program.errors.map { it.message }),
                )
                note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to "compile")
                return@withLock null
            }
            mutableState.value = mutableState.value.copy(
                phase = ExpertSessionPhase.STARTING, desiredEnabled = true, networkReason = null, networkRecovering = false,
                errors = errorsWithPersistence(emptyList()),
            )
            reason(ExpertReasonLevel.INFO, "Создаём общий TUN. Подтверждение работающей схемы ожидается от ядра.")
            lostDuringStart.clear()
            startingSnapshot = policy to inventory
            program
        }
    }

    /** The editor can hold the lock when an operation fails. Finish its state transition even if the caller goes away. */
    private suspend fun finishIfCurrent(attempt: Long, action: () -> Unit) = withContext(NonCancellable) {
        mutex.withLock {
            if (generation == attempt) action()
        }
    }

    private suspend fun start(restoredPolicy: NetworkPolicy? = null) {
        val attempt = mutex.withLock {
            if (mutableState.value.phase !in setOf(ExpertSessionPhase.STOPPED, ExpertSessionPhase.FAILED)) return
            if (mutableState.value.tun != null || shutdownUnconfirmed) {
                reason(ExpertReasonLevel.ERROR, "Сначала останови прежний обработчик сети.")
                return
            }
            mutableState.value = mutableState.value.copy(
                phase = ExpertSessionPhase.STARTING, desiredEnabled = true, networkReason = null, networkRecovering = false,
                errors = errorsWithPersistence(emptyList()),
            )
            ++generation
        }
        val program = try {
            prepareStart(attempt, restoredPolicy) ?: return
        } catch (cancelled: CancellationException) {
            cancelStartup(attempt)
            throw cancelled
        } catch (failure: Exception) {
            finishIfCurrent(attempt) {
                mutableState.value = mutableState.value.copy(phase = ExpertSessionPhase.FAILED)
                note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to "capabilities")
                reportFailure("Не удалось подготовить запуск ядра", failure)
            }
            return
        }
        try {
            currentCoroutineContext().ensureActive()
            val ack = backend.start(program)
            val accepted = mutex.withLock {
                if (generation != attempt || mutableState.value.phase != ExpertSessionPhase.STARTING) {
                    false
                } else if (ack.identity in lostDuringStart ||
                    ack.revision != program.revision ||
                    !session.tunnelStarted(ack.identity, ack.revision)
                ) {
                    shutdownUnconfirmed = true
                    val earlyStop = ack.identity in lostDuringStart
                    val error = if (earlyStop) {
                        "Туннель остановился во время запуска."
                    } else {
                        "Ядро подтвердило другую версию схемы или не сообщило идентификатор TUN."
                    }
                    val identity = ack.identity.takeIf { it.instanceId.isNotBlank() && it.interfaceId?.isBlank() != true }
                    mutableState.value = mutableState.value.copy(
                        phase = ExpertSessionPhase.FAILED, tun = identity, errors = errorsWithPersistence(listOf(error)),
                    )
                    reason(ExpertReasonLevel.ERROR, error)
                    note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail", "code" to if (earlyStop) "stopped" else "revision")
                    publish()
                    false
                } else {
                    lostDuringStart.clear()
                    activePolicy = startingSnapshot?.first
                    activeProgram = program
                    activeInventory = startingSnapshot?.second
                    startingSnapshot = null
                    nativeConnectionDroppedCount = 0
                    localConnectionDroppedCount = 0
                    clearedConnectionIds.clear()
                    mutableState.value = mutableState.value.copy(
                        phase = ExpertSessionPhase.RUNNING,
                        tun = ack.identity,
                        runningSinceEpochMs = wallClockMs(),
                        connections = emptyList(),
                        policyHistory = ExpertPolicyHistory.Empty.acknowledged(ack.identity, requireNotNull(activePolicy)),
                        connectionHistoryLimit = MAX_CONNECTIONS,
                        historyClearing = false, historyClearIssue = null,
                        historyChange = mutableState.value.historyChange + 1,
                        connectionHistoryTruncated = false,
                        connectionDroppedCount = 0,
                        directNetwork = null,
                    )
                    reason(ExpertReasonLevel.INFO, "Общий TUN запущен. Ядро подтвердило версию ${ack.revision}.")
                    note(DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "ready", "code" to ack.revision.toString())
                    reportInactiveProtections(program)
                    publish()
                    beginMaintenance()
                    true
                }
            }
            if (!accepted) {
                backend.stop(ack.identity)
                mutex.withLock {
                    if (generation == attempt && shutdownUnconfirmed) {
                        shutdownUnconfirmed = false
                        startingSnapshot = null
                        mutableState.value = mutableState.value.copy(tun = null)
                        publish()
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            cancelStartup(attempt)
            throw cancelled
        } catch (failure: Exception) {
            finishIfCurrent(attempt) {
                startingSnapshot = null
                lostDuringStart.clear()
                if (failure is ExpertStateUncertainException) shutdownUnconfirmed = true
                mutableState.value = mutableState.value.copy(phase = ExpertSessionPhase.FAILED)
                reportFailure(
                    if (shutdownUnconfirmed) "Состояние TUN не подтверждено; повтори «Остановить»" else "Общий TUN не запущен",
                    failure,
                )
                note(
                    DiagEvent.START_RESULT, DiagKind.EDGE, "outcome" to "fail",
                    "code" to if (shutdownUnconfirmed) "uncertain" else "start",
                )
                publish()
            }
        }
    }

    private suspend fun cancelStartup(attemptGeneration: Long) = withContext(NonCancellable) {
        val owned = mutex.withLock {
            val stillStarting = mutableState.value.phase == ExpertSessionPhase.STARTING ||
                mutableState.value.phase == ExpertSessionPhase.FAILED &&
                startingSnapshot != null
            if (generation != attemptGeneration || !stillStarting) {
                false
            } else {
                shutdownUnconfirmed = true
                startingSnapshot = null
                session.tunnelStopped()
                mutableState.value = mutableState.value.copy(phase = ExpertSessionPhase.STOPPING)
                reason(ExpertReasonLevel.WARNING, "Запуск прерван. Освобождаем созданный обработчик сети.")
                note(DiagEvent.START_CANCEL, DiagKind.EDGE, "outcome" to "cancel")
                publish()
                true
            }
        }
        if (!owned) return@withContext
        try {
            backend.stop(null)
            mutex.withLock {
                if (generation == attemptGeneration) {
                    clearExits()
                    publish()
                }
            }
        } catch (failure: Exception) {
            mutex.withLock {
                if (generation == attemptGeneration) {
                    mutableState.value = mutableState.value.copy(phase = ExpertSessionPhase.FAILED)
                    reportFailure("Остановка прерванного запуска не подтверждена; нажми «Остановить»", failure)
                    publish()
                }
            }
        }
    }

    private suspend fun stop() {
        val operation = mutex.withLock {
            mutableState.value = mutableState.value.copy(desiredEnabled = false, networkReason = null, networkRecovering = false)
            if (mutableState.value.phase == ExpertSessionPhase.STOPPED || mutableState.value.phase == ExpertSessionPhase.STOPPING) return
            val identity = mutableState.value.tun
            // The data path is no longer observed. Ownership remains until the backend confirms closure.
            withdrawSession(ExpertSessionPhase.STOPPING)
            publish()
            generation to identity
        }
        try {
            backend.stop(operation.second)
            finishIfCurrent(operation.first) {
                clearExits()
                mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(emptyList()))
                reason(ExpertReasonLevel.INFO, "Эксперт остановлен. Общий TUN освобождён.")
                publish()
            }
        } catch (cancelled: CancellationException) {
            finishIfCurrent(operation.first) {
                if (mutableState.value.phase == ExpertSessionPhase.STOPPING) {
                    mutableState.value = mutableState.value.copy(phase = ExpertSessionPhase.FAILED)
                    reportFailure("Остановка прервана. Состояние TUN не подтверждено, повтори «Остановить».", cancelled)
                    publish()
                }
            }
            throw cancelled
        } catch (failure: Exception) {
            finishIfCurrent(operation.first) {
                mutableState.value = mutableState.value.copy(phase = ExpertSessionPhase.FAILED)
                reportFailure("Не удалось подтвердить остановку TUN", failure)
                publish()
            }
        }
    }

    private suspend fun applySaved(expected: ExpertEditorVersion?) {
        val request = mutex.withLock {
            expected?.requireCurrent(mutableState.value)
            val tun = mutableState.value.tun
            if (mutableState.value.phase != ExpertSessionPhase.RUNNING || tun == null) {
                reason(ExpertReasonLevel.WARNING, "Для применения сначала включи Эксперт.")
                return
            }
            when (val candidate = session.requestApply(inventory, mutableState.value.capabilities, tun)) {
                is PolicyApplyRequest.Rejected -> {
                    mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(candidate.reasons))
                    return
                }
                is PolicyApplyRequest.Ready -> {
                    applyingSnapshot = session.saved to inventory
                    publish()
                    Triple(generation, tun, candidate)
                }
            }
        }
        try {
            val ack = backend.apply(request.third.program, request.second)
            finishIfCurrent(request.first) {
                if (ack.revision != request.third.ticket.revision) {
                    unconfirmedApply("Ядро сообщило другую версию. Работающая схема не подтверждена.")
                } else if (!session.acknowledge(request.third.ticket, ack.identity) || ack.identity != request.second) {
                    unconfirmedApply(session.state.error ?: "Ядро не подтвердило текущую схему.")
                } else {
                    val preserveSchedule = !mutableState.value.capabilities.nativeHealthRecovery &&
                        activeProgram?.rules == request.third.program.rules &&
                        activeInventory == applyingSnapshot?.second
                    activePolicy = applyingSnapshot?.first
                    activeProgram = request.third.program
                    activeInventory = applyingSnapshot?.second
                    mutableState.value = mutableState.value.copy(
                        policyHistory = mutableState.value.policyHistory.acknowledged(ack.identity, requireNotNull(activePolicy)),
                    )
                    reportInactiveProtections(request.third.program)
                    networkEpoch++
                    probes.values.forEach { it.cancel() }
                    probes.clear()
                    wakes.values.forEach { it.cancel() }
                    wakes.clear()
                    lifecycles.values.forEach { it.invalidateStartup(clockMs()) }
                    invalidateSleeps()
                    samples.clear()
                    failureCounts.clear()
                    recoveryDue.clear()
                    folderSelections.clear()
                    recoveringFolders.clear()
                    stability.clear()
                    // The previous generation can still own sockets. It cannot certify the
                    // new generation's selected member, first sample or direct families.
                    exitReasons.clear()
                    if (preserveSchedule) {
                        // Kotlin-managed health changes must probe the existing live resources
                        // immediately with the new budget, without reusing their measurements.
                        nativeExits.replaceAll { _, exit ->
                            exit.copy(
                                latencyMs = null, lastCheckMs = null, reason = null,
                                activeFlows = 0, pendingFlows = 0, drainingFlows = 0
                            )
                        }
                    } else {
                        nativeExits.clear()
                        lifecycles.clear()
                        probeDue.clear()
                    }
                    nativeSelections = emptyMap()
                    probeDue.keys.forEach { probeDue[it] = clockMs() }
                    applyingSnapshot = null
                    mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(emptyList()))
                    reason(ExpertReasonLevel.INFO, "Новые правила применены без замены общего TUN.")
                }
                publish()
            }
        } catch (cancelled: CancellationException) {
            finishIfCurrent(request.first) {
                unconfirmedApply("Применение прервано. Активная версия ядра не подтверждена.")
                publish()
            }
            throw cancelled
        } catch (failure: ExpertStateUncertainException) {
            finishIfCurrent(request.first) {
                unconfirmedApply("Ответ ядра неоднозначен. Активная версия не подтверждена. ${safeMessage(failure)}")
                publish()
            }
        } catch (failure: Exception) {
            finishIfCurrent(request.first) {
                applyingSnapshot = null
                session.acknowledge(request.third.ticket, request.second, safeMessage(failure))
                reportFailure("Схема не применена. Прежняя версия сохранена в ядре", failure)
                publish()
            }
        }
    }

    private fun unconfirmedApply(cause: String) {
        withdrawSession(ExpertSessionPhase.FAILED)
        val message = "$cause Нажми «Остановить» перед новым запуском."
        mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(listOf(message)))
        reason(ExpertReasonLevel.ERROR, message)
    }

    private data class AdmissionEpoch(val session: Long, val network: Long)

    private fun activeOwner(): ExpertTunnelAck {
        val state = mutableState.value
        return ExpertTunnelAck(checkNotNull(state.tun), checkNotNull(state.appliedRevision))
    }

    private fun nextCommand() = ExpertExitCommand(activeOwner(), ++exitCommandOrder)

    private fun current(stamp: AdmissionEpoch) =
        stamp.session == generation &&
            stamp.network == networkEpoch &&
            mutableState.value.phase == ExpertSessionPhase.RUNNING

    /** Native first-flow admission calls this before opening a physical exit. It must never bypass a Blocked result. */
    suspend fun requestExit(rule: ProgramRule, flowId: String): ExpertExitResolution =
        requestExit(rule.target, flowId, rule.protected)

    suspend fun requestExit(exit: PolicyExit, flowId: String, protected: Boolean = true): ExpertExitResolution {
        require(flowId.isNotBlank())
        val stamp = mutex.withLock {
            if (mutableState.value.phase != ExpertSessionPhase.RUNNING) {
                return ExpertExitResolution.Blocked("Общий TUN не работает.")
            }
            AdmissionEpoch(generation, networkEpoch)
        }
        val claim = FlowClaim(flowId)
        val budget = mutex.withLock { lifecyclePolicy(exit.budgetKey()).firstFlowTimeoutMs }
        return try {
            val result = withTimeoutOrNull(budget) { resolveExit(exit, claim, protected, stamp) }
            mutex.withLock {
                // A former rule's permissive fallback must never authorize a direct path in its successor.
                val valid = current(stamp)
                if (result == null || !valid) abandon(claim)
                when {
                    !valid -> ExpertExitResolution.Blocked("Пока ожидали выход, изменилась сеть или схема. Повторите соединение.")
                    result == null -> timedOut(exit.target, protected)
                    else -> result
                }
            }
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                mutex.withLock { abandon(claim) }
            }
            throw failure
        }
    }

    private fun PolicyExit.budgetKey(): ExpertExitKey = when (val choice = target) {
        is PolicyTarget.Profile -> ExpertExitKey(choice.id, channelId, physicalChannelPath)
        is PolicyTarget.Folder -> ExpertExitKey("", channelId, physicalChannelPath, choice.id)
        PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel ->
            ExpertExitKey("", channelId, physicalChannelPath)
    }

    private fun abandon(claim: FlowClaim) {
        val at = clockMs()
        lifecycles.values.forEach { it.abandon(claim, at) }
        publish()
    }

    private fun timedOut(target: PolicyTarget, protected: Boolean): ExpertExitResolution = when (target) {
        is PolicyTarget.Profile -> unavailable(target.fallback, protected)
        is PolicyTarget.Folder -> unavailable(target.fallback, protected)
        PolicyTarget.Direct -> if (protected) {
            ExpertExitResolution.Blocked("Защищённая ветка не может выйти напрямую.")
        } else {
            ExpertExitResolution.Direct
        }
        PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel ->
            ExpertExitResolution.Blocked("Время ожидания первого соединения истекло. Прямой путь не открыт.")
    }

    private suspend fun resolveExit(
        exit: PolicyExit,
        claim: FlowClaim,
        protected: Boolean,
        stamp: AdmissionEpoch,
    ): ExpertExitResolution = when (val target = exit.target) {
        PolicyTarget.Direct -> if (protected) {
            ExpertExitResolution.Blocked("Защищённая ветка не может выйти напрямую.")
        } else {
            ExpertExitResolution.Direct
        }
        PolicyTarget.Block -> ExpertExitResolution.Blocked("Ветка запрещает выход с устройства.")
        PolicyTarget.CurrentExit, is PolicyTarget.Channel -> ExpertExitResolution.Blocked("Цель не была разрешена компилятором.")
        is PolicyTarget.Profile -> {
            val key = ExpertExitKey(target.id, exit.channelId, exit.physicalChannelPath)
            if (ensureReady(key, claim, stamp)) ExpertExitResolution.Ready(key) else unavailable(target.fallback, protected)
        }
        is PolicyTarget.Folder -> {
            val key = resolveFolder(target.id, exit.channelId, exit.physicalChannelPath, claim, stamp)
            if (key != null) ExpertExitResolution.Ready(key) else unavailable(target.fallback, protected)
        }
    }

    private suspend fun resolveFolder(
        folderId: String,
        channelId: String?,
        channelPath: List<String>,
        claim: FlowClaim,
        stamp: AdmissionEpoch,
    ): ExpertExitKey? {
        val folder = FolderKey(folderId, channelId, channelPath)
        val policy = mutex.withLock {
            if (!current(stamp)) return null
            (activePolicy ?: session.saved).folderPolicies.firstOrNull { it.folderId == folderId } ?: FolderPolicy(folderId)
        }
        val selected = selectFolderMember(folder, policy, stamp)
        if (selected == null) {
            mutex.withLock {
                if (current(stamp)) reason(ExpertReasonLevel.WARNING, "Папка $folderId: доступный выход не подтверждён.")
            }
            return null
        }
        val key = ExpertExitKey(selected, channelId, channelPath, folderId)
        if (!ensureReady(key, claim, stamp)) return null
        mutex.withLock {
            if (!current(stamp)) return null
            folderSelections[folder] = selected
            recoveringFolders.remove(folder)
            publish()
        }
        return key
    }

    private suspend fun selectFolderMember(
        folder: FolderKey,
        policy: FolderPolicy,
        stamp: AdmissionEpoch,
    ): String? {
        val checked = mutableSetOf<String>()
        val recovered = mutableSetOf<String>()
        while (true) {
            // Recover a failed transport once before moving the folder. A warm wake alone does not reset a dead pool.
            val retry = mutex.withLock {
                if (!current(stamp)) return null
                folderSelections[folder]?.takeIf { folder in recoveringFolders && recovered.add(it) }
            }
            if (retry != null) {
                checked += retry
                wakeExplicit(folder.exit(retry), stamp = stamp)
            }
            val decision = mutex.withLock {
                if (!current(stamp)) return null
                val members = (activeInventory ?: inventory).folderMembers[folder.folderId].orEmpty()
                FolderExitSelection.select(
                    policy, members, members.mapNotNull { samples[folder.exit(it)]?.ranking }, clockMs(),
                    folderSelections[folder], folder in recoveringFolders,
                ) { id -> stability[folder.exit(id)]?.history.orEmpty() }
            }
            when (decision) {
                is FolderExitDecision.Selected -> return decision.profileId
                is FolderExitDecision.CheckRequired -> {
                    val candidates = decision.profileIds.filter(checked::add)
                    if (candidates.isEmpty()) return null
                    checkFolderCandidates(policy, candidates, folder.channelId, folder.channelPath, stamp)
                }
                FolderExitDecision.Unavailable -> return null
            }
        }
    }

    private suspend fun checkFolderCandidates(
        policy: FolderPolicy,
        candidates: List<String>,
        channelId: String?,
        channelPath: List<String>,
        stamp: AdmissionEpoch,
    ) {
        val ordered = if (policy.selection == FolderSelection.PREFERRED) {
            candidates.sortedBy { if (it == policy.preferredProfileId) 0 else 1 }
        } else {
            candidates
        }
        for (group in ordered.chunked(MAX_PARALLEL_CANDIDATES)) {
            if (!mutex.withLock { current(stamp) }) return
            val hasHealthy = coroutineScope {
                val results = Channel<Pair<String, Boolean>>(group.size)
                val jobs = group.map { profileId ->
                    launch {
                        val key = ExpertExitKey(profileId, channelId, channelPath, policy.folderId)
                        val healthy = wakeExplicit(key, stamp = stamp) &&
                            probe(key, healthSchedule().candidateTimeoutMs, stamp).healthy
                        results.trySend(profileId to healthy)
                    }
                }
                var successes = 0
                try {
                    var remaining = group.size
                    while (remaining > 0) {
                        // A hung neighbor cannot consume the entire first-flow budget after a usable candidate exists.
                        val result = if (successes == 0) {
                            results.receive()
                        } else {
                            withTimeoutOrNull(CANDIDATE_SETTLE_MS) { results.receive() } ?: break
                        }
                        remaining--
                        if (result.second) {
                            successes++
                            val preferred = policy.preferredProfileId ?: ordered.firstOrNull()
                            if (policy.selection == FolderSelection.PREFERRED && result.first == preferred) break
                        }
                    }
                } finally {
                    jobs.forEach { it.cancel() }
                    results.close()
                }
                successes > 0
            }
            if (hasHealthy) return
        }
    }

    private suspend fun ensureReady(key: ExpertExitKey, claim: FlowClaim, stamp: AdmissionEpoch): Boolean {
        val (task, firstFlowTimeoutMs) = mutex.withLock {
            if (!current(stamp) || key in sleeping || key.profileId !in (activeInventory ?: inventory).profileIds) {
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

    private suspend fun wakeExplicit(
        key: ExpertExitKey,
        expected: ExpertEditorVersion? = null,
        stamp: AdmissionEpoch? = null,
    ): Boolean {
        val task = mutex.withLock {
            expected?.requireSameExit(mutableState.value, key)
            if (stamp != null && !current(stamp) || key in sleeping) return false
            if (key.profileId !in (activeInventory ?: inventory).profileIds ||
                mutableState.value.phase != ExpertSessionPhase.RUNNING
            ) {
                return false
            }
            val nativePhase = nativeExits[key]?.phase
            if (nativePhase == ExitPhase.DRAINING || nativePhase == ExitPhase.STARTING && key !in wakes) return false
            if (nativePhase == ExitPhase.READY && !needsRecovery(key)) return true
            wakes[key]?.let { return@withLock it }
            val now = clockMs()
            if (stamp != null && needsRecovery(key) && now < recoveryDue.getOrDefault(key, 0)) return false
            if (machine(key).phase == ExitPhase.READY && !needsRecovery(key)) return true
            beginWarmup(key, now).also { publish() }
        } ?: return false
        if (task.awaitUnlessReplaced() == null) return false
        return mutex.withLock { mutableState.value.phase == ExpertSessionPhase.RUNNING && lifecycles[key]?.phase == ExitPhase.READY }
    }

    /** Publish the shared task while the decision still owns the mutex. A new flow can join it immediately. */
    private fun beginWarmup(key: ExpertExitKey, now: Long): Deferred<WakeCompletion>? {
        val lifecycle = machine(key)
        if (needsRecovery(key)) lifecycle.health(false, now)
        return when (lifecycle.phase) {
            ExitPhase.STARTING -> wakes[key]
            ExitPhase.DRAINING, ExitPhase.READY -> null
            ExitPhase.DEGRADED, ExitPhase.FAILED, ExitPhase.SLEEPING -> {
                lifecycle.resetFailed(now)
                lifecycle.warm(now)?.let { launchWake(key, it) }
            }
        }
    }

    private fun launchWake(key: ExpertExitKey, ticket: WakeTicket): Deferred<WakeCompletion> {
        val command = nextCommand()
        val stamp = AdmissionEpoch(generation, networkEpoch)
        val lifecyclePolicy = lifecyclePolicy(key)
        val recoveryTimeoutMs = healthSchedule().activeTimeoutMs
        val recovering = needsRecovery(key)
        lateinit var task: Deferred<WakeCompletion>
        task = scope.async(start = CoroutineStart.LAZY) {
            var failure: Exception? = null
            var recoveredHealth: ExpertProbeResult? = null
            try {
                withTimeout(lifecyclePolicy.startupTimeoutMs) {
                    if (recovering) {
                        backend.recoverExit(key, command, lifecyclePolicy)
                    } else {
                        backend.wakeExit(key, command, lifecyclePolicy)
                    }
                    if (recovering) {
                        recoveredHealth = withTimeout(recoveryTimeoutMs) {
                            backend.probeExit(key, recoveryTimeoutMs, command.owner)
                        }
                        if (!recoveredHealth.healthy) {
                            error(recoveredHealth.reason ?: "Восстановленный выход не подтвердил HTTPS через туннель.")
                        }
                    }
                }
            } catch (timeout: TimeoutCancellationException) {
                failure = IllegalStateException("Время запуска выхода истекло.", timeout)
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
                // A backend can cancel its own operation while every waiting flow is still current.
                failure = IllegalStateException("Запуск выхода прерван.", cancelled)
            } catch (problem: Exception) {
                failure = problem
            }
            mutex.withLock {
                if (wakes[key] !== task || !current(stamp)) return@withLock WakeCompletion()
                val completed = machine(key).complete(ticket, failure == null, clockMs())
                wakes.remove(key)
                probeDue[key] = clockMs() + probeInterval()
                if (failure == null && machine(key).phase == ExitPhase.READY) {
                    nativeExits[key]?.let { nativeExits[key] = it.copy(phase = ExitPhase.READY, reason = null) }
                    recoveredHealth?.let { updateHealth(key, it) }
                    exitReasons.remove(key)
                    reason(ExpertReasonLevel.INFO, "Выход ${key.profileId} готов. Общий TUN сохранён.")
                } else {
                    exitReasons[key] = failure?.let(::safeMessage) ?: "Время запуска выхода истекло."
                    reason(ExpertReasonLevel.WARNING, "Выход ${key.profileId} не готов: ${exitReasons[key]}")
                }
                publish()
                completed
            }
        }
        wakes[key] = task
        task.start()
        return task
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
        probeDue.remove(key)
        return request
    }

    private fun invalidateSleeps() {
        sleeping.values.forEach { request ->
            request.ticket?.let { lifecycles[request.key]?.stopped(it, clockMs(), false) }
        }
        sleeping.clear()
    }

    private suspend fun sleepExplicit(key: ExpertExitKey, expected: ExpertEditorVersion?) {
        val request = mutex.withLock {
            expected?.requireSameExit(mutableState.value, key)
            if (mutableState.value.phase != ExpertSessionPhase.RUNNING || key in sleeping || key in wakes) return
            val native = nativeExits[key]
            val local = lifecycles[key]
            val counts = local?.snapshot()
            val active = (counts?.activeFlows ?: 0) > 0 || (counts?.pendingFlows ?: 0) > 0
            val available = native == null ||
                (
                    native.activeFlows == 0 &&
                        native.pendingFlows == 0 &&
                        native.phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED)
                    )
            val ticket = if (!active && available) local?.requestSleep(clockMs()) else null
            if (active || !available || native == null && ticket == null) {
                reason(ExpertReasonLevel.WARNING, "Выход не засыпает: есть соединения либо он ещё запускается.")
                publish()
                return
            }
            scheduleSleep(key, ticket).also { publish() }
        }
        executeSleep(request)
    }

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
        if (mutableState.value.phase != ExpertSessionPhase.RUNNING || activeOwner() != request.command.owner) return
        request.ticket?.let { lifecycles[key]?.stopped(it, clockMs(), failure == null) }
        nativeExits[key]?.let {
            if (failure == null) {
                recordNativeExit(it.copy(phase = ExitPhase.SLEEPING, latencyMs = null, lastCheckMs = null, reason = null))
            } else {
                // A failed command alone is not evidence that the transport failed.
                nativeExits[key] = it.copy(reason = safeMessage(failure))
                probeDue[key] = clockMs()
            }
        }
        samples.remove(key)
        if (failure != null) {
            reportFailure("Остановка выхода не подтверждена", failure)
        } else {
            reason(ExpertReasonLevel.INFO, "Выход ${key.profileId} уснул. Общий TUN продолжает работать.")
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
        ExpertProbeResult(null, safeMessage(failure))
    }

    private suspend fun probe(key: ExpertExitKey, timeoutMs: Long, stamp: AdmissionEpoch): ExpertProbeResult {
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
                            probeDue[key] = clockMs() + probeInterval()
                            reason(ExpertReasonLevel.INFO, "Проверка выхода ${key.profileId} прервана. Повторим по расписанию.")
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

    suspend fun onBackendEvent(event: ExpertBackendEvent) = mutex.withLock {
        if (event is ExpertBackendEvent.TunnelLost &&
            mutableState.value.phase == ExpertSessionPhase.STARTING &&
            startingSnapshot != null
        ) {
            lostDuringStart += event.identity
            return@withLock
        }
        if (mutableState.value.phase != ExpertSessionPhase.RUNNING) return@withLock
        if (event.identity != null && event.identity != mutableState.value.tun) return@withLock
        val snapshotRevision = when (event) {
            is ExpertBackendEvent.ExitStatus -> event.revision
            is ExpertBackendEvent.ExitsSnapshot -> event.revision
            is ExpertBackendEvent.FolderSelectionsSnapshot -> event.revision
            is ExpertBackendEvent.NetworkChanged -> event.revision
            is ExpertBackendEvent.NetworkStatus -> event.revision
            is ExpertBackendEvent.RetiredCleanupSnapshot -> event.revision
            is ExpertBackendEvent.DirectNetworkSnapshot -> event.revision
            is ExpertBackendEvent.UserTraffic, is ExpertBackendEvent.FlowClosed, is ExpertBackendEvent.Health,
            is ExpertBackendEvent.TunnelLost, is ExpertBackendEvent.Observation -> null
            is ExpertBackendEvent.ObservationHistory -> event.revision
        }
        if (snapshotRevision != null && snapshotRevision != session.state.appliedRevision) return@withLock
        when (event) {
            is ExpertBackendEvent.NetworkStatus -> {
                val previous = mutableState.value.networkReason
                val next = event.reason?.let(SecretRedactor::redact)
                mutableState.value = mutableState.value.copy(
                    networkReason = next, networkRecovering = next != null && event.recovering,
                    directNetwork = mutableState.value.directNetwork.takeIf { next == null },
                )
                if (previous != next) {
                    reason(
                        if (next == null) ExpertReasonLevel.INFO else ExpertReasonLevel.WARNING,
                        next ?: "Сеть восстановлена. Общий TUN и работающая схема сохранены.",
                    )
                }
            }
            is ExpertBackendEvent.DirectNetworkSnapshot -> {
                val old = mutableState.value.directNetwork
                if (mutableState.value.networkReason != null ||
                    event.facts.networkEpoch < (lastNativeNetworkEpoch ?: 0) ||
                    old?.let {
                        event.facts.networkEpoch < it.networkEpoch ||
                            event.facts.networkEpoch == it.networkEpoch &&
                            event.facts.observedAtMs < it.observedAtMs
                    } == true
                ) {
                    return@withLock
                }
                mutableState.value = mutableState.value.copy(directNetwork = event.facts)
                if (old == null || old.copy(observedAtMs = event.facts.observedAtMs) != event.facts) {
                    reason(
                        ExpertReasonLevel.INFO,
                        ExpertWords.directFamilies(event.facts) + "\n" +
                            ExpertWords.directEvidence(event.facts) +
                            "\nСеть · ${event.facts.networkEpoch} · версия схемы ${event.revision}",
                    )
                }
            }
            is ExpertBackendEvent.UserTraffic -> lifecycles[event.key]?.traffic(event.flowId, clockMs())
            is ExpertBackendEvent.FlowClosed -> {
                note(DiagEvent.FLOW_KEEP, DiagKind.EDGE, "outcome" to "close")
                lifecycles[event.key]?.closeFlow(event.flowId, clockMs())
            }
            is ExpertBackendEvent.Health -> updateHealth(event.key, event.result)
            is ExpertBackendEvent.NetworkChanged -> {
                if (event.epoch < 0 || lastNativeNetworkEpoch?.let { event.epoch <= it } == true) return@withLock
                lastNativeNetworkEpoch = event.epoch
                mutableState.value = mutableState.value.copy(directNetwork = null)
                invalidateNetworkHealth()
            }
            is ExpertBackendEvent.TunnelLost -> lostTunnel(event)
            is ExpertBackendEvent.Observation -> mergeObservations(listOf(event.connection))
            is ExpertBackendEvent.ObservationHistory -> mergeObservations(event.connections, event)
            is ExpertBackendEvent.ExitStatus -> {
                recordNativeExit(event.state)
            }
            is ExpertBackendEvent.ExitsSnapshot -> {
                val keys = event.exits.map { it.key }.toSet()
                nativeExits.keys.filter { it !in keys }.forEach { key ->
                    nativeExits.remove(key)
                    sleeping.remove(key)
                    samples.remove(key)
                    probeDue.remove(key)
                    exitReasons.remove(key)
                    failureCounts.remove(key)
                    recoveryDue.remove(key)
                    lifecycles.remove(key)
                    wakes.remove(key)?.cancel()
                    probes.remove(key)?.cancel()
                }
                event.exits.forEach(::recordNativeExit)
                event.selections?.let { nativeSelections = it.toMap() }
            }
            is ExpertBackendEvent.FolderSelectionsSnapshot -> {
                nativeSelections = event.selections.toMap()
            }
            is ExpertBackendEvent.RetiredCleanupSnapshot -> recordRetiredCleanup(event.failures)
        }
        publish()
    }

    /** Losing the data path says nothing about descriptor closure or revocation of system permissions. */
    private fun lostTunnel(event: ExpertBackendEvent.TunnelLost) {
        if (event.identity != mutableState.value.tun) return
        withdrawSession(ExpertSessionPhase.FAILED)
        val message = "Туннель прерван. Перед новым запуском нажмите «Остановить»."
        mutableState.value = mutableState.value.copy(
            phase = ExpertSessionPhase.FAILED,
            tun = event.identity,
            networkReason = message,
            networkRecovering = false,
            directNetwork = null,
            errors = errorsWithPersistence(listOf(message)),
        )
        reason(ExpertReasonLevel.ERROR, "Общий TUN потерян: ${event.reason}")
    }

    /** Build the whole read under the controller lock. A partial poll cannot drive a rate,
     * make a live row disappear, or publish hundreds of intermediate UI states. */
    private fun mergeObservations(
        updates: List<ExpertConnectionObservation>,
        history: ExpertBackendEvent.ObservationHistory? = null,
    ) {
        val state = mutableState.value
        val tun = state.tun
        val limit = history?.limit?.coerceIn(1, MAX_CONNECTIONS) ?: state.connectionHistoryLimit
        val visible = history?.visibleFlowIds
        val counts = updates.groupingBy { it.id }.eachCount()
        val previous = state.connections.associateBy { it.identity to it.id }
        val rows = LinkedHashMap<Pair<TunIdentity?, String>, ExpertConnectionObservation>()
        val droppedBefore = maxOf(nativeConnectionDroppedCount, localConnectionDroppedCount)
        if (history != null) nativeConnectionDroppedCount = maxOf(nativeConnectionDroppedCount, history.droppedCount)
        var opened = 0
        for (incoming in updates.asReversed()) {
            val key = tun to incoming.id
            if (incoming.id.isBlank() ||
                counts[incoming.id] != 1 ||
                key in clearedConnectionIds ||
                incoming.identity != null &&
                incoming.identity != tun ||
                visible != null &&
                incoming.id !in visible
            ) {
                continue
            }
            val old = previous[key]
            if (old != null) {
                if (old.startedAtMs != null && incoming.startedAtMs != null && old.startedAtMs != incoming.startedAtMs) continue
                if (old.active == false && incoming.active != false) continue
                if (old.lastUpdateAtMs != null && incoming.lastUpdateAtMs != null && incoming.lastUpdateAtMs < old.lastUpdateAtMs) continue
            } else {
                opened++
            }
            // Closed rows dominate a quiet snapshot. Keep the time of the last real
            // observation and reuse the sanitized row if its final facts did not change.
            if (old != null &&
                old.active == false &&
                incoming.active == false &&
                incoming.copy(identity = tun, observedAtMs = old.observedAtMs) == old
            ) {
                rows[key] = old
                continue
            }
            rows[key] = incoming.copy(
                application = incoming.application?.let(SecretRedactor::redact),
                destination = SecretRedactor.redact(incoming.destination),
                decision = SecretRedactor.redact(incoming.decision),
                domain = incoming.domain?.let(SecretRedactor::redact),
                processName = incoming.processName?.let(SecretRedactor::redact),
                errorReason = incoming.errorReason?.let(SecretRedactor::redact),
                packageNames = incoming.packageNames.map(SecretRedactor::redact),
                uploadedBytes = incoming.uploadedBytes.coerceAtLeast(0),
                downloadedBytes = incoming.downloadedBytes.coerceAtLeast(0),
                identity = tun,
            )
        }
        if (opened > 0) note(DiagEvent.FLOW_KEEP, DiagKind.EDGE, "outcome" to "open", "code" to opened.toString())
        for ((key, old) in previous) {
            if (key in rows) continue
            rows[key] = if (old.identity == tun &&
                old.active == true &&
                visible != null &&
                (old.id !in visible || (counts[old.id] ?: 0) > 1)
            ) {
                old.copy(active = null)
            } else {
                old
            }
        }
        if (history != null) {
            val now = clockMs()
            // Match edges once, after validating the poll identity and revision. Native
            // occupancy remains authoritative, even if a flow aged out of the ring.
            rows.forEach { (id, flow) ->
                val old = previous[id]
                if (old?.active == true && (flow.active == false || flow.exit != old.exit)) {
                    old.exit?.let { lifecycles[it]?.closeFlow(flow.id, now) }
                }
                if (flow.active == true && (old?.active != true || flow.exit != old.exit)) {
                    flow.exit?.let { lifecycles[it]?.traffic(flow.id, now) }
                }
            }
        }
        var retained = rows.values.toList()
        if (retained.size > limit) {
            val drop = retained.size - limit
            // Keep active flows even when a large burst of closed records arrives.
            val keep = retained.asSequence().filter { it.identity == tun && it.active == true }
                .take(limit).map { it.id }.toSet()
            var other = limit - keep.size
            retained = retained.filter { it.identity == tun && it.id in keep || other-- > 0 }
            localConnectionDroppedCount += drop
        }
        val dropped = maxOf(localConnectionDroppedCount, nativeConnectionDroppedCount)
        if (dropped > droppedBefore) note(DiagEvent.FLOW_KEEP, DiagKind.EDGE, "outcome" to "truncated", "code" to dropped.toString())
        mutableState.value = state.copy(
            connections = retained,
            connectionHistoryLimit = limit,
            connectionDroppedCount = dropped,
            connectionHistoryTruncated = dropped > 0,
        )
    }

    private fun recordRetiredCleanup(failures: List<ExpertRetiredCleanupFailure>) {
        val bounded = failures.asSequence().filter { it.revision >= 0 }.take(MAX_RETIRED_FAILURES).map { failure ->
            failure.copy(
                reasonCode = ExpertNativeStatusEvidence.cleanupReasonCode(failure.reasonCode),
                exitTags = failure.exitTags.take(MAX_RETIRED_EXIT_TAGS)
                    .map { SecretRedactor.redact(it.take(128)) }.distinct().sorted(),
            )
        }.distinct().toList()
        val previous = mutableState.value.retiredCleanupFailures.toSet()
        bounded.filter { it !in previous }.forEach { failure ->
            val detail = when (failure.reasonCode) {
                "exit_stop_failed" -> "не подтверждена остановка прежнего выхода"
                "generation_stop_failed" -> "не подтверждено освобождение прежнего поколения правил"
                else -> "освобождение прежних ресурсов ещё не подтверждено"
            }
            reason(
                ExpertReasonLevel.ERROR,
                "Предыдущая версия правил ${failure.revision}: $detail. " +
                    "Текущие выходы проверяются отдельно. Повтори остановку Эксперта, чтобы освободить ресурсы.",
            )
        }
        mutableState.value = mutableState.value.copy(retiredCleanupFailures = bounded)
    }

    /** Invalidate estimates without treating a physical network change as proof of a dead exit. */
    private fun invalidateNetworkHealth() {
        networkEpoch++
        probes.values.forEach { it.cancel() }
        probes.clear()
        wakes.values.forEach { it.cancel() }
        wakes.clear()
        lifecycles.values.forEach { it.invalidateStartup(clockMs()) }
        samples.clear()
        stability.clear()
        failureCounts.clear()
        recoveryDue.clear()
        nativeExits.replaceAll { _, state -> state.copy(latencyMs = null, lastCheckMs = null) }
        probeDue.keys.forEach { probeDue[it] = clockMs() }
        recoveringFolders.clear()
        reason(ExpertReasonLevel.WARNING, "Сеть изменилась. Старые оценки выходов сброшены, активные пути проверяются заново.")
    }

    private fun recordNativeExit(native: ExpertExitState) {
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
        val degraded = native.phase == ExitPhase.READY &&
            failureCounts.getOrDefault(native.key, 0) >= healthSchedule().failedChecksBeforeRecovery
        val localReading = if (!mutableState.value.capabilities.nativeHealthRecovery &&
            native.phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED)
        ) {
            samples[native.key]
        } else {
            null
        }
        nativeExits[native.key] = native.copy(
            phase = if (degraded) ExitPhase.DEGRADED else native.phase,
            reason = if (degraded) exitReasons[native.key] else native.reason?.let(SecretRedactor::redact),
            latencyMs = if (localReading != null) {
                localReading.latencyMs
            } else if (degraded) {
                null
            } else {
                native.latencyMs
            },
            lastCheckMs = localReading?.checkedAtEpochMs ?: native.lastCheckMs,
        )
        if (native.phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED)) {
            if (native.key !in probeDue) probeDue[native.key] = clockMs() + probeInterval()
        } else {
            probeDue.remove(native.key)
            samples.remove(native.key)
            failureCounts.remove(native.key)
            recoveryDue.remove(native.key)
            probes.remove(native.key)?.cancel()
        }
    }

    private fun updateHealth(key: ExpertExitKey, result: ExpertProbeResult) {
        val phase = nativeExits[key]?.phase ?: lifecycles[key]?.phase
        if (phase != null && phase !in setOf(ExitPhase.READY, ExitPhase.DEGRADED)) return
        val now = clockMs()
        val recoveryThreshold = healthSchedule().failedChecksBeforeRecovery
        val failed = if (result.healthy) 0 else failureCounts.getOrDefault(key, 0) + 1
        failureCounts[key] = failed
        val cooldown = (activePolicy ?: session.saved).folderPolicies
            .firstOrNull { it.folderId == key.folderId }?.cooldownMs ?: DEFAULT_COOLDOWN_MS
        if (key.folderId != null) {
            stability.getOrPut(key, ::ExitStability).record(ExitHealthSample(key.profileId, now, result.httpsLatencyMs))
        }
        val previous = samples[key]?.ranking
        val rank = if (result.healthy || failed >= recoveryThreshold || previous == null) {
            ExitHealthSample(
                key.profileId, now, result.httpsLatencyMs,
                if (failed >= recoveryThreshold) now + cooldown else 0,
            )
        } else {
            previous
        }
        val checkedAt = wallClockMs()
        samples[key] = ExitReading(rank, checkedAt, result.httpsLatencyMs)
        lifecycles[key]?.health(result.healthy || failed < recoveryThreshold, now)
        nativeExits[key]?.let { status ->
            nativeExits[key] = status.copy(
                phase = if (result.healthy && status.phase == ExitPhase.DEGRADED) {
                    ExitPhase.READY
                } else if (failed >= recoveryThreshold) {
                    ExitPhase.DEGRADED
                } else {
                    status.phase
                },
                latencyMs = result.httpsLatencyMs,
                lastCheckMs = if (mutableState.value.capabilities.nativeHealthRecovery) status.lastCheckMs else checkedAt,
                reason = result.reason?.let(SecretRedactor::redact),
            )
        }
        val nativeRecovery = mutableState.value.capabilities.nativeHealthRecovery
        // An exit that stays unavailable is not hammered every few seconds: the next look
        // (probe and recovery) comes after a fresh random pause, 45 s – 5 min, at least the folder cooldown.
        val recheck = if (!nativeRecovery && failed >= recoveryThreshold) nextRecheckMs(cooldown) else null
        probeDue[key] = now + (recheck ?: probeInterval())
        if (result.healthy) {
            exitReasons.remove(key)
            recoveryDue.remove(key)
            folderSelections.filterValues { it == key.profileId }.keys.filter {
                it.channelId == key.channelId && it.channelPath == key.channelPath && it.folderId == key.folderId
            }.forEach(recoveringFolders::remove)
        } else {
            exitReasons[key] = result.reason?.let(SecretRedactor::redact) ?: "HTTPS через выход не получил ответ."
        }
        if (failed == recoveryThreshold) {
            folderSelections.filterValues { it == key.profileId }.keys.filter {
                it.channelId == key.channelId && it.channelPath == key.channelPath && it.folderId == key.folderId
            }
                .forEach(recoveringFolders::add)
            reason(
                ExpertReasonLevel.WARNING,
                "Выход ${key.profileId}: $failed проверки подряд не прошли. Следующий поток получит восстановление.",
            )
        }
        if (!nativeRecovery &&
            failed >= recoveryThreshold &&
            now >= recoveryDue.getOrDefault(key, 0) &&
            key !in sleeping &&
            key !in wakes &&
            key.profileId in (activeInventory ?: inventory).profileIds
        ) {
            recoveryDue[key] = now + (recheck ?: cooldown)
            beginWarmup(key, now)
        }
    }

    private fun needsRecovery(key: ExpertExitKey): Boolean = nativeExits[key]?.phase == ExitPhase.DEGRADED ||
        failureCounts.getOrDefault(key, 0) >= healthSchedule().failedChecksBeforeRecovery

    private suspend fun tick() {
        val work = mutex.withLock {
            if (mutableState.value.phase != ExpertSessionPhase.RUNNING) return
            val now = clockMs()
            val stops = mutableListOf<SleepRequest>()
            lifecycles.filterKeys { it !in nativeExits }.forEach { (key, lifecycle) ->
                val result = lifecycle.tick(now)
                result.cancelWakeTicket?.let { wakes.remove(key)?.cancel() }
                result.stopTicket?.let { stops += scheduleSleep(key, it) }
            }
            val checks = if (mutableState.value.capabilities.nativeHealthRecovery) {
                emptyList()
            } else {
                probeDue.filter { (key, due) ->
                    val phase = nativeExits[key]?.phase ?: lifecycles[key]?.phase
                    due <= now && phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED) && key !in probes && key !in sleeping
                }.keys.toList()
            }
            publish()
            Triple(stops, checks, AdmissionEpoch(generation, networkEpoch))
        }
        work.first.forEach { request -> scope.launch { executeSleep(request) } }
        work.second.forEach { key -> scope.launch { probe(key, healthSchedule().activeTimeoutMs, work.third) } }
    }

    private fun beginMaintenance() {
        val interval = maintenanceIntervalMs ?: return
        maintenance?.cancel()
        maintenance = scope.launch {
            while (true) {
                delay(interval)
                tick()
            }
        }
    }

    private fun lifecyclePolicy(key: ExpertExitKey): ExitLifecyclePolicy {
        val policy = activePolicy ?: session.saved
        // Match PolicyConfigAssembler. Even with default settings, a folder owns its
        // physical exits independently of a standalone use of any of its members.
        return when {
            key.channelId != null -> policy.channels.firstOrNull { it.id == key.channelId }?.lifecycle
            key.folderId != null -> policy.folderPolicies.firstOrNull { it.folderId == key.folderId }?.lifecycle
            else -> policy.profilePolicies.firstOrNull { it.profileId == key.profileId }?.lifecycle
        } ?: ExitLifecyclePolicy()
    }

    private fun machine(key: ExpertExitKey): ExitLifecycle = lifecycles.getOrPut(key) { ExitLifecycle(lifecyclePolicy(key), clockMs()) }
    private fun healthSchedule(): ExpertProbeSchedule = probeSchedule ?: ExpertProbeSchedule.fromHealth(
        (activePolicy ?: startingSnapshot?.first ?: session.saved).health,
    )

    private fun probeInterval(): Long {
        val schedule = healthSchedule()
        val interval = nextProbeIntervalMs?.invoke()
            ?: Random.nextLong(schedule.minimumIntervalMs, schedule.maximumIntervalMs + 1)
        return interval.coerceIn(schedule.minimumIntervalMs, schedule.maximumIntervalMs)
    }
    private fun unavailable(fallback: UnavailableFallback, protected: Boolean): ExpertExitResolution = if (protected) {
        ExpertExitResolution.Blocked("Защищённая ветка закрыта: доступного туннеля нет, прямой путь запрещён.")
    } else {
        when (fallback) {
            UnavailableFallback.BLOCK -> ExpertExitResolution.Blocked("Доступного выхода нет. Ветка закрыта, прямой путь запрещён.")
            UnavailableFallback.DIRECT -> ExpertExitResolution.Direct
        }
    }

    /** Discarding or replacing a draft must leave the previous version recoverable on a failed write. */
    private fun replaceDraft(policy: NetworkPolicy) {
        val next = policy.normalizedFolderSelections().copy(revision = session.saved.revision)
        try {
            persistence.persist(session.saved, next)
            session.edit(next)
            draftPersistenceError = null
            mutableState.value = mutableState.value.copy(errors = emptyList(), draftPersistenceError = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = "Черновик остался без изменений. Не удалось записать замену. ${safeMessage(failure)}"
            mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(listOf(message)))
            reason(ExpertReasonLevel.ERROR, message)
        }
    }

    private fun persistDraft() {
        try {
            persistence.persist(session.saved, session.draft)
            draftPersistenceError = null
            mutableState.value = mutableState.value.copy(errors = emptyList(), draftPersistenceError = null)
        } catch (failure: Exception) {
            reportPersistenceFailure("Черновик в памяти; сохранение на диск не удалось", failure)
        }
    }

    private fun errorsWithPersistence(errors: List<String>): List<String> =
        (errors + listOfNotNull(draftPersistenceError)).distinct()

    private fun reportPersistenceFailure(prefix: String, failure: Exception) {
        val message = "$prefix: ${safeMessage(failure)}"
        draftPersistenceError = message
        mutableState.value = mutableState.value.copy(errors = listOf(message), draftPersistenceError = message)
        reason(ExpertReasonLevel.ERROR, message)
    }

    private fun publish() {
        if (session.state.phase != PolicyApplyPhase.APPLYING) {
            deferredWorkspace?.let { pending ->
                deferredWorkspace = null
                if (session.replaceWorkspace(pending.saved, pending.draft)) inventory = pending.inventory
            }
        }
        if (compiledPolicy !== session.draft || compiledInventory !== inventory) {
            compiledDraft = PolicyProgramCompiler.compile(session.draft, inventory, platform)
            compiledPolicy = session.draft
            compiledInventory = inventory
        }
        val program = requireNotNull(compiledDraft)
        if (activePolicy == null) {
            activeProgram = null
            nativeSelections = emptyMap()
        }
        mutableState.value = mutableState.value.copy(
            saved = session.saved,
            draft = session.draft,
            appliedRevision = session.state.appliedRevision,
            appliedPolicy = activePolicy,
            appliedProgram = activeProgram,
            directNetwork = mutableState.value.directNetwork.takeIf { activeProgram === mutableState.value.appliedProgram },
            applying = session.state.phase == PolicyApplyPhase.APPLYING,
            draftPersistenceError = draftPersistenceError,
            errors = errorsWithPersistence(mutableState.value.errors),
            inactiveNodeIds = program.inactiveNodeIds,
            inactiveProtections = program.inactiveProtections,
            draftErrors = program.errors.map { it.message },
            exits = lifecycles.filterKeys { it !in nativeExits }.map { (key, machine) ->
                val snapshot = machine.snapshot()
                ExpertExitState(
                    key, snapshot.phase, samples[key]?.latencyMs, exitReasons[key], snapshot.activeFlows,
                    snapshot.pendingFlows, samples[key]?.checkedAtEpochMs,
                )
            } + nativeExits.values.map { native ->
                if (native.key in sleeping) native.copy(phase = ExitPhase.DRAINING) else native
            },
            selectedFolderProfiles = folderSelections.entries.associate { (key, profileId) -> key.displayKey() to profileId },
            admittedFolderExits = if (activeProgram == null) {
                emptySet()
            } else {
                folderSelections.entries.mapTo(linkedSetOf()) { (key, id) ->
                    ExpertExitKey(id, key.channelId, key.channelPath, key.folderId)
                }
            },
            actualFolderSelections = nativeSelections,
        )
    }

    private fun withdrawSession(phase: ExpertSessionPhase) {
        generation++
        session.tunnelStopped()
        maintenance?.cancel()
        maintenance = null
        clearExits(phase)
    }

    private fun clearExits(phase: ExpertSessionPhase = ExpertSessionPhase.STOPPED) {
        wakes.values.forEach { it.cancel() }
        probes.values.forEach { it.cancel() }
        wakes.clear()
        probes.clear()
        sleeping.clear()
        lifecycles.clear()
        samples.clear()
        failureCounts.clear()
        probeDue.clear()
        recoveryDue.clear()
        exitReasons.clear()
        folderSelections.clear()
        recoveringFolders.clear()
        stability.clear()
        nativeExits.clear()
        lastNativeNetworkEpoch = null
        nativeSelections = emptyMap()
        activePolicy = null
        activeInventory = null
        lostDuringStart.clear()
        startingSnapshot = null
        applyingSnapshot = null
        shutdownUnconfirmed = phase != ExpertSessionPhase.STOPPED
        // We cannot infer a closing time for flows that were active in the last confirmed sample.
        val current = mutableState.value
        mutableState.value = current.copy(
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

    private fun reportFailure(prefix: String, failure: Exception) {
        val message = "$prefix: ${safeMessage(failure)}"
        mutableState.value = mutableState.value.copy(errors = errorsWithPersistence(listOf(message)))
        reason(ExpertReasonLevel.ERROR, message)
    }

    private fun reportInactiveProtections(program: PolicyProgram) {
        if (program.inactiveProtections.isNotEmpty()) {
            reason(
                ExpertReasonLevel.WARNING,
                "Защищённых веток для другой платформы: ${program.inactiveProtections.size}. " +
                    "Здесь они не участвуют в маршрутизации; их защита на этом устройстве не действует.",
            )
        }
    }

    private fun safeMessage(failure: Exception): String {
        val message = failure.message ?: failure.javaClass.simpleName
        return knownExpertNativeFailureExplanation(message)
            ?: UserText.of(failure, "Ядро не выполнило команду. Подробности — в журнале.")
    }
    private fun note(event: DiagEvent, kind: DiagKind, vararg fields: Pair<String, String?>) {
        onDiagnostic(DiagnosticJournal.wire(event, kind, "session" to generation.toString(), *fields))
    }

    private fun reason(level: ExpertReasonLevel, message: String) {
        val entry = ExpertReason(++reasonSequence, wallClockMs(), level, SecretRedactor.redact(message))
        mutableState.value = mutableState.value.copy(reasons = (mutableState.value.reasons + entry).takeLast(MAX_REASONS))
    }

    private data class FolderKey(val folderId: String, val channelId: String?, val channelPath: List<String>) {
        fun exit(id: String) = ExpertExitKey(id, channelId, channelPath, folderId)
        fun displayKey(): String = if (channelPath.isEmpty()) folderId else (listOf(folderId) + channelPath).joinToString("/")
    }

    companion object {
        private const val MAX_REASONS = 200
        private const val MAX_CONNECTIONS = 500
        private const val MAX_RETIRED_FAILURES = 100
        private const val MAX_RETIRED_EXIT_TAGS = 32
        private const val MAX_PARALLEL_CANDIDATES = 4
        private const val CANDIDATE_SETTLE_MS = 500L
        private const val DEFAULT_COOLDOWN_MS = 30_000L
    }
}
