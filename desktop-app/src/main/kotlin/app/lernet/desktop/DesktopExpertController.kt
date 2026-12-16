package app.lernet.desktop

import app.lernet.config.model.FolderRemoval
import app.lernet.config.net.AppTraffic
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceRepository
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.transfer.TransferCodec
import app.lernet.desktop.expert.ExpertIntent as UiIntent
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.expert.displayId
import app.lernet.desktop.protection.ProtectionIpc
import app.lernet.desktop.protection.ProtectionLease
import app.lernet.desktop.protection.ProtectionPlan
import app.lernet.desktop.protection.ProtectionRequest
import app.lernet.desktop.protection.ProtectionScope
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertIntent as RuntimeIntent
import app.lernet.engine.policy.ExpertRuntimeController
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyAssemblyOptions
import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.text.UserText
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyTarget
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The coordinator keeps durable workspace edits separate from the native acknowledged policy. */
internal class DesktopExpertController(private val simple: DesktopController) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val startGate = DesktopExpertStartGate(mutex)
    private val root = simple.workspaceDirectory()
    private val repository = PolicyWorkspaceRepository(PolicyWorkspaceStore(root.resolve("network-workspace.json")))
    private val mutable = MutableStateFlow(
        ExpertUiState(NetworkPolicy(), administrator = WindowsElevation.isElevated, workspaceReady = false)
    )
    val state = mutable
    private val closed = AtomicBoolean()

    private val guardEnabled get() = guard.requested

    @Volatile private var admission: WindowsExpertAdmission? = null

    @Volatile private var adapterRetry: WindowsExpertAttempt? = null

    @Volatile private var restoring: Pair<DesktopExpertAck, PolicyWorkspace>? = null
    private val templateForConfig = Collections.synchronizedMap(WeakHashMap<PolicyAssembledConfig, DesktopExpertAck>())

    private val protection = WindowsExpertProtection()
    private val guard = WindowsGuardControl(root, protection)
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
    private val expertJournal = DiagnosticJournal()
    private val backend = WindowsExpertBackend(
        object : WindowsExpertOwner {
            override fun workspaceDirectory() = simple.workspaceDirectory()
            override fun admissionCurrent() = admission?.allowed() == true
            override fun reserveExpertMode() = requireNotNull(admission) { WindowsExpertRequest.CHANGED }.reserve()
            override fun releaseExpertMode(restorePrevious: Boolean) = simple.releaseExpertMode(restorePrevious)
        },
        scope, assemble = { program ->
            check(guard.preferenceKnown) { WindowsGuardPreference.UNKNOWN }
            val restore = restoring
            val snapshot = restore?.second ?: repository.snapshot()
            val preferences = simple.state.value.saved
            val ack = DesktopExpertAck.forWorkspace(snapshot, preferences)
            check(restore == null || restore.first == ack) { "Настройки изменились. Проверь шаблон и включи Эксперт вручную." }
            val sets = prepareRuleSets()
            PolicyConfigAssembler.assemble(
                snapshot,
                program,
                EnginePlatform.WINDOWS,
                PolicyAssemblyOptions(
                    defaults = preferences.engineDefaults(strict = EngineDefaults().strictRoute),
                    ruleSetDirectory = sets.toString(),
                    probeUrl = preferences.healthUrl,
                    underlayInterface = WindowsPhysicalNetwork.select().name,
                ),
            ).also { config ->
                if (config.isValid) {
                    simple.sessionMarks.invalidateExpert()
                    templateForConfig[config] = ack
                }
            }
        }, log = ::writeLog,
        guard = WindowsIngressGuard(
            controlReady = { core, port ->
                if (guardEnabled) armGuard(core, port, null)
            },
            prepareIngress = { core, tunName, capturedLease ->
                if (!guardEnabled) {
                    null
                } else {
                    val owner = protection.prepareOwnedTun(core.toString(), tunName, capturedLease()).getOrThrow()
                    buildJsonObject {
                        put("pid", owner.pid)
                        put("started_at_ms", owner.startedAtMillis)
                        put("tun_name", owner.tunName)
                        put("luid", owner.luid)
                        put("if_index", owner.ifIndex)
                        put("guid", owner.guid)
                    }
                }
            },
            beforeStop = {
                if (guardEnabled) protection.revokeOwnedTun().getOrThrow()
            },
            permitIngress = ::permitGuardIngress
        ),
    )

    val workspace = DesktopExpertWorkspace(
        simple, scope, mutex, mutable, repository, backend, templateForConfig, ::rememberAcknowledged, ::writeLog,
    )
    private val runtime get() = workspace.runtime

    init {
        simple.expertLibrary = { runtime?.state?.value }
        simple.archiveOffer = { source -> workspace.archiveOffer(source, mutable.value) }
        simple.simpleModeRestriction = {
            if (mutable.value.protection.changing) {
                "Меняется защита Windows. Дождись проверки результата."
            } else if (!guard.preferenceKnown) {
                WindowsGuardPreference.UNKNOWN
            } else if (guardEnabled || mutable.value.protection.restrictsSimple) {
                "Обычному VPN может мешать системная защита Эксперта. " +
                    "Открой «Эксперт → Инструменты → Защита и DNS» и восстанови сеть перед переключением."
            } else {
                null
            }
        }
        scope.launch {
            simple.state.map { it.saved }.distinctUntilChanged().collect {
                mutex.withLock { workspace.refreshInventory() }
            }
        }
        scope.launch {
            while (!closed.get()) {
                refreshProtection()
                // Guard readback is independent of healthy outbound probes and the TUN's status.
                delay(6_000)
            }
        }
        scope.launch { watchUnderlayReturn() }
    }

    /**
     * When Ethernet/Wi‑Fi returns, native refresh must run and a Start that failed only for
     * "no adapter" must resume — otherwise Expert stays red while traffic bypasses the TUN.
     */
    private suspend fun watchUnderlayReturn() {
        var lastSignature = runCatching { WindowsTunnelHealth.networkSignature() }.getOrDefault("")
        while (!closed.get()) {
            delay(3_000)
            val signature = runCatching { WindowsTunnelHealth.networkSignature() }.getOrDefault("")
            val retry = adapterRetry
            if (signature == lastSignature && retry == null) continue
            if (signature != lastSignature) AppTraffic.directLinkChanged()
            lastSignature = signature
            val snapshot = runtime?.state?.value
            if (snapshot?.phase == ExpertSessionPhase.RUNNING) {
                try {
                    backend.networkChanged()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    writeLog("Смена сети: не удалось обновить underlay Эксперта: ${failure.message}")
                }
            } else if (snapshot != null && retry != null) {
                retryOnAdapterReturn(snapshot, retry)
            }
        }
    }

    private fun retryOnAdapterReturn(snapshot: ExpertRuntimeState, retry: WindowsExpertAttempt) {
        if (!startGate.isCurrent(retry.epoch)) {
            if (adapterRetry === retry) adapterRetry = null
            return
        }
        if (!ExpertUnderlayRecovery.shouldRetryFailedStart(snapshot.desiredEnabled, snapshot.phase, snapshot.errors)) return
        if (runCatching { WindowsPhysicalNetwork.select() }.isFailure || adapterRetry !== retry) return
        adapterRetry = null
        if (!retry.source.sameAs(simple.expertOrigin())) {
            reportError(WindowsExpertRequest.CHANGED)
        } else {
            writeLog("Физический адаптер снова доступен. Повторяем запуск Эксперта.")
            writeLog(DiagnosticJournal.wire(DiagEvent.START_RETRY, DiagKind.EDGE, "outcome" to "adapter"))
            dispatch(UiIntent.Start, retry)
        }
    }

    fun startRequest(visible: ExpertUiState, library: StoredState, tunnel: TunnelSnapshot): WindowsExpertRequest? {
        if (!guard.preferenceKnown) {
            reportError(WindowsGuardPreference.UNKNOWN)
            return null
        }
        val epoch = startGate.snapshot()
        val offer = WindowsExpertRequest.capture(simple.expertOrigin(library, tunnel), epoch, visible)
        if (offer == null || !offer.matches(mutable.value)) {
            reportError(WindowsExpertRequest.CHANGED)
            return null
        }
        return offer
    }

    /** Elevation itself never starts Expert. The new process asks for its own decision. */
    fun acceptElevation(request: WindowsExpertRequest): Boolean {
        val accepted = !closed.get() && request.consume(mutable.value, simple.expertOrigin(), startGate)
        if (!accepted) reportError(WindowsExpertRequest.CHANGED)
        return accepted
    }

    fun start(request: WindowsExpertRequest, keepVpn: Boolean) {
        if (closed.get() ||
            !request.consume(mutable.value, simple.expertOrigin(), startGate) ||
            keepVpn &&
            request.keepProfile == null
        ) {
            reportError(WindowsExpertRequest.CHANGED)
            return
        }
        dispatch(
            UiIntent.Start,
            WindowsExpertAttempt(
                request.source, request.epoch, request.template,
                request.saved, request.draft, request.keepProfile.takeIf { keepVpn }
            )
        )
    }

    suspend fun copyProfile(profileId: String): String? {
        val expected = simple.state.value.saved.profiles.singleOrNull { it.id == profileId } ?: return null
        return withContext(Dispatchers.IO) { simple.library.duplicateReviewedProfile(expected) }
    }

    fun renameFolder(id: String, name: String) = simple.library.renameGroup(id, name)

    suspend fun deleteFolder(target: FolderRemoval): String? =
        withContext(Dispatchers.IO) { simple.library.deleteGroup(target) }

    suspend fun refreshSubscription(url: String): String =
        withContext(Dispatchers.IO) { simple.subscriptions.refreshNow(url) }

    fun dispatch(intent: UiIntent, visible: ExpertUiState = mutable.value) = dispatch(intent, null, visible)

    private fun dispatch(intent: UiIntent, start: WindowsExpertAttempt?, visible: ExpertUiState = mutable.value) {
        if (intent is UiIntent.SystemGuard) {
            // Access to local recovery must survive an unreadable workspace.
            guardAction(intent, visible)
            return
        }
        val ticket = when (intent) {
            UiIntent.Start -> reserveStart(start) ?: return
            UiIntent.Stop -> reserveStop() ?: return
            else -> null
        }
        workspace.externalError = null
        if (intent is UiIntent.SaveExternalExit && !workspace.beginExternalSave(intent)) return
        scope.launch {
            try {
                execute(intent, visible, ticket, start)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                commandFailed(intent, ticket, start, failure)
            } finally {
                if (intent == UiIntent.Stop) startGate.finishStop(requireNotNull(ticket))
            }
        }
    }

    private fun reserveStart(start: WindowsExpertAttempt?): Long? {
        if (start == null || mutable.value.protection.changing) {
            reportError("Откройте подтверждение запуска Эксперта.")
            return null
        }
        val accepted = startGate.requestIfCurrent(start.epoch)
        if (accepted == null) {
            reportError(WindowsExpertRequest.CHANGED)
            return null
        }
        adapterRetry = null
        return accepted
    }

    private fun reserveStop(): Long? {
        val ticket = startGate.beginStop() ?: return null
        if (!simple.sessionMarks.expertStopped()) {
            mutable.update { it.copy(notice = DesktopSessionMarks.RESUME_STOP_ERROR) }
        }
        adapterRetry = null
        flushExpertJournal(expertJournal, root, System.currentTimeMillis())
        writeLog(DiagnosticJournal.wire(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "user_stop", "stage" to "ui"))
        return ticket
    }

    private suspend fun execute(intent: UiIntent, visible: ExpertUiState, ticket: Long?, start: WindowsExpertAttempt?) {
        // Refresh retries an unreadable workspace before ensureRuntime can report the previous failure.
        if (intent == UiIntent.Refresh) {
            mutable.update { it.copy(workspaceError = null, error = null) }
            mutex.withLock { workspace.refreshInventory() }
            refreshProtection()
            return
        }
        val controller = workspace.ensureRuntime()
        when (intent) {
            is UiIntent.Editor -> workspace.edit(intent, visible, controller)
            UiIntent.Start -> startRuntime(controller, requireNotNull(ticket), requireNotNull(start))
            UiIntent.Stop -> stopRuntime(controller)
            UiIntent.RefreshInterfaces -> workspace.refreshInterfaces()
            UiIntent.ClearConnectionHistory -> controller.handle(RuntimeIntent.ClearConnectionHistory, visible.editorVersion)
            is UiIntent.SaveExternalExit -> workspace.saveExternalExit(intent)
            is UiIntent.WakeExit -> exitKey(intent.id)?.let { controller.handle(RuntimeIntent.WakeExit(it), visible.editorVersion) }
            is UiIntent.SleepExit ->
                exitKey(intent.id)?.let { controller.handle(RuntimeIntent.SleepExit(it), visible.editorVersion) }
            is UiIntent.SystemGuard, UiIntent.Refresh -> Unit
            UiIntent.Import, UiIntent.Export, UiIntent.OpenNetworkObservation -> Unit
        }
    }

    private fun commandFailed(intent: UiIntent, startTicket: Long?, start: WindowsExpertAttempt?, failure: Exception) {
        if (start?.atSignIn == true && startTicket != null && startGate.isCurrent(startTicket) && !closed.get()) {
            simple.reportResume(ResumeIssue.START_FAILED)
        }
        if (intent is UiIntent.SaveExternalExit) {
            mutable.update {
                it.copy(
                    externalSavePending = null, externalSaveErrorRequestId = intent.requestId,
                    externalSaveError = UserText.of(failure, "Не удалось сохранить внешний выход")
                )
            }
        } else {
            workspace.showFailure("Действие не выполнено", failure)
            if (intent is UiIntent.EditPolicy) {
                workspace.completeEdit(intent.requestId, workspace.externalError ?: "Не удалось записать изменения.")
            }
        }
    }

    private fun validateStart(attempt: WindowsExpertAttempt, live: ExpertRuntimeState) {
        val template = attempt.template ?: return
        workspace.requireSameTemplate(template)
        check(
            live.saved == attempt.saved &&
                live.draft == attempt.draft &&
                live.tun == null &&
                !live.applying &&
                live.phase in setOf(ExpertSessionPhase.STOPPED, ExpertSessionPhase.FAILED)
        ) {
            WindowsExpertRequest.CHANGED
        }
    }

    private suspend fun startRuntime(
        controller: ExpertRuntimeController,
        startTicket: Long,
        attempt: WindowsExpertAttempt,
    ) = startGate.runIfCurrent(startTicket) {
        check(!mutable.value.protection.changing) { "Дождись завершения настройки защиты Windows." }
        check(guard.preferenceKnown) { WindowsGuardPreference.UNKNOWN }
        val before = repository.snapshot()
        validateStart(attempt, controller.state.value)
        val access = WindowsExpertAdmission(simple, attempt.source) {
            !closed.get() && startGate.isCurrent(startTicket)
        }
        check(
            access.allowed() &&
                TransferCodec.decode(DesktopTransfer.export(attempt.source.saved)) == before.legacy
        ) {
            WindowsExpertRequest.CHANGED
        }
        attempt.keepProfile?.let { profile ->
            check(attempt.source.vpnProfileId == profile && access.allowed()) { WindowsExpertRequest.CHANGED }
            val target = PolicyTarget.Profile(profile, routeScope = PolicyMigration.effectiveScope(before.legacy, profile))
            if (!controller.prepareVpnHandover(requireNotNull(attempt.saved), target)) return@runIfCurrent
        }
        if (!startGate.isCurrent(startTicket)) return@runIfCurrent
        check(access.allowed()) { WindowsExpertRequest.CHANGED }
        withAdmission(access, controller, attempt, before)
        if (!startGate.isCurrent(startTicket)) return@runIfCurrent
        rememberAcknowledged(controller)
        val after = controller.state.value
        workspace.acknowledge(after)
        if (ExpertUnderlayRecovery.shouldRetryFailedStart(after.desiredEnabled, after.phase, after.errors) &&
            attempt.source.sameAs(simple.expertOrigin())
        ) {
            adapterRetry = attempt.retry(startTicket, before.selectedTemplateId, after.saved, after.draft)
        } else if (attempt.atSignIn && after.phase == ExpertSessionPhase.FAILED) {
            simple.reportResume(ResumeIssue.START_FAILED)
        }
        refreshProtection()
    }

    private suspend fun withAdmission(
        access: WindowsExpertAdmission,
        controller: ExpertRuntimeController,
        attempt: WindowsExpertAttempt,
        before: PolicyWorkspace,
    ) {
        admission = access
        try {
            if (attempt.atSignIn) {
                check(attempt.source.idle) { WindowsExpertRequest.CHANGED }
                val candidate = checkNotNull(simple.sessionMarks.restoreCandidate(before, attempt.source.saved)) {
                    "Не удалось подтвердить последнюю действующую схему. Проверь шаблон и включи Эксперт вручную."
                }
                restoring = candidate
                controller.restore(candidate.second.saved)
            } else {
                controller.handle(RuntimeIntent.Start)
            }
        } finally {
            restoring = null
            admission = null
        }
    }

    private suspend fun stopRuntime(controller: ExpertRuntimeController) {
        val stopped = runCatching { controller.handle(RuntimeIntent.Stop) }
        writeLog(
            DiagnosticJournal.wire(
                DiagEvent.PROCESS_EXIT, DiagKind.EDGE,
                "outcome" to "cleanup",
                "code" to if (stopped.isSuccess) "ok" else "fail",
                "stage" to "ui",
            )
        )
        stopped.getOrThrow()
        refreshProtection()
    }

    private suspend fun changeGuard(intent: UiIntent.SystemGuard, visible: ExpertUiState, ticket: Long) = mutex.withLock {
        check(WindowsElevation.isElevated) { "Для изменения защиты Windows запусти LerNET от имени администратора." }
        refreshProtection()
        check(
            !closed.get() &&
                !visible.changingSession &&
                guardConsentCurrent(visible, mutable.value, runtime?.state?.value) &&
                backend.identity == visible.nativeTunnel &&
                startGate.requestIfCurrent(ticket) != null
        ) {
            "Туннель или защита изменились. Проверь текущее состояние и повтори действие."
        }
        if (intent == UiIntent.EnableSystemGuard) {
            enableSystemGuard(visible)
        } else {
            disableSystemGuard(
                checkNotNull(visible.protection.persistentKeys) {
                    "Проверь системные фильтры Windows перед снятием защиты."
                }
            )
        }
    }

    private fun guardAction(intent: UiIntent.SystemGuard, visible: ExpertUiState) {
        val inspect = intent == UiIntent.InspectSystemGuard
        val ticket = startGate.snapshot()
        while (true) {
            val current = mutable.value
            val status = current.protection
            if (closed.get() || status.changing || status.checking) return
            val pending = status.copy(checking = inspect, changing = !inspect, failure = null)
            if (mutable.compareAndSet(current, current.copy(protection = pending))) break
        }
        scope.launch {
            var problem: String? = null
            try {
                if (!inspect) changeGuard(intent, visible, ticket)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = UserText.withReason("Не удалось изменить защиту Windows", failure)
                writeLog(problem)
            } finally {
                if (!closed.get()) refreshProtection()
                mutable.update { state ->
                    state.copy(
                        protection = state.protection.copy(
                            checking = false, changing = false, failure = problem,
                            operation = state.protection.operation + if (inspect) 0L else 1L,
                        )
                    )
                }
            }
        }
    }

    private suspend fun enableSystemGuard(visible: ExpertUiState) {
        check(visible.workspaceReady && !visible.expertInUse && backend.identity == null) {
            "Сначала останови Эксперт и дождись открытия рабочей области."
        }
        val simpleSession = simple.expertOrigin()?.takeIf { it.idle }
        check(simpleSession != null) { "Перед настройкой защиты отключи обычный VPN или прокси LerNET." }
        backend.negotiateCapabilities()
        check(!closed.get() && simpleSession.sameAs(simple.expertOrigin())) { WindowsExpertRequest.CHANGED }
        armGuard(requireNotNull(backend.corePath), requireNotNull(backend.controlPort), null, explicit = true)
    }

    private fun permitGuardIngress(ack: ExpertNativeAck, capturedLease: () -> ProtectionLease) {
        if (!guardEnabled) return
        val luid = requireNotNull(ack.interfaceId.split(':').getOrNull(2)?.toLongOrNull()?.takeIf { it > 0 }) {
            "Ядро не подтвердило идентификатор адаптера для системной защиты"
        }
        armGuard(requireNotNull(backend.corePath), requireNotNull(backend.controlPort), luid, capturedLease())
    }

    private fun armGuard(
        core: Path,
        port: Int,
        luid: Long?,
        capturedLease: ProtectionLease? = null,
        explicit: Boolean = false,
    ) {
        val gui = ProcessHandle.current().info().command().orElseThrow()
        val windows = System.getenv("SystemRoot") ?: "C:\\Windows"
        val plan = ProtectionPlan.build(
            ProtectionRequest(
                ProtectionScope.DEVICE, core.toString(), luid,
                ipc = listOf(ProtectionIpc(gui, port)), dhcpServicePath = "$windows\\System32\\svchost.exe",
                acceptedDeviceCoverage = true
            )
        )
        val lease: ProtectionLease? = if (luid == null) {
            null
        } else {
            capturedLease ?: requireNotNull(backend.processLease()) {
                "Встроенное ядро не подтвердило, что разрешение на туннель выдано именно ему"
            }
        }
        guard.arm(plan, lease, explicit)
        writeLog(DiagnosticJournal.wire(DiagEvent.GUARD, DiagKind.EDGE, "outcome" to "arm"))
    }

    private suspend fun disableSystemGuard(approvedKeys: Set<String>) {
        adapterRetry = null
        // Do not re-launch a user-stopped tunnel at the next sign-in.
        simple.sessionMarks.invalidateExpert()
        runtime?.handle(RuntimeIntent.Stop)
        // Enabling while stopped can have opened the control process without starting a TUN.
        if (backend.identity == null && backend.processLease() != null) backend.stop(null)
        try {
            guard.recover(approvedKeys) {
                val live = runtime?.state?.value
                !closed.get() &&
                    backend.identity == null &&
                    backend.processLease() == null &&
                    (live == null || live.tun == null && live.phase == ExpertSessionPhase.STOPPED && !live.desiredEnabled)
            }
            writeLog(DiagnosticJournal.wire(DiagEvent.GUARD, DiagKind.EDGE, "outcome" to "revoke"))
        } catch (failure: Exception) {
            writeLog(DiagnosticJournal.wire(DiagEvent.GUARD, DiagKind.EDGE, "outcome" to "recovery_failed"))
            throw failure
        }
    }

    @Synchronized
    private fun refreshProtection() {
        val reading = guard.read(backend.identity != null)
        val time = timeFormat.format(Instant.now())
        mutable.update { before -> before.copy(protection = reading.present(before.protection, time)) }
    }

    /**
     * «Запускать при входе в систему»: brings back the Expert the user left on, as Android does after a reboot.
     * The workspace loads in the background, so the start waits for it (up to 30 s).
     */
    fun resumeAtSignIn() {
        val epoch = startGate.snapshot()
        val source = simple.expertOrigin()?.takeIf { it.idle } ?: run {
            simple.reportResume(ResumeIssue.SCHEME)
            return
        }
        dispatch(UiIntent.Start, WindowsExpertAttempt(source, epoch, null, null, null, atSignIn = true))
    }

    private fun rememberAcknowledged(controller: ExpertRuntimeController) = startGate.whileAdmitted {
        val state = controller.state.value
        val ack = backend.assembled?.let { templateForConfig[it] } ?: return@whileAdmitted
        if (state.desiredEnabled && state.phase == ExpertSessionPhase.RUNNING && state.appliedRevision == ack.revision) {
            val persisted = simple.sessionMarks.expertWanted(ack)
            simple.reportResume(if (persisted) null else ResumeIssue.WRITE)
            if (!persisted) {
                mutable.update {
                    it.copy(notice = "Схема действует. Для автозапуска не удалось записать подтверждение в папку настроек LerNET.")
                }
            }
        }
    }

    private fun exitKey(id: String) = runtime?.state?.value?.exits?.firstOrNull { exitId(it.key) == id }?.key
    private fun exitId(key: ExpertExitKey): String = key.displayId()

    private fun prepareRuleSets(): Path {
        val directory = root.resolve("rule-set")
        Files.createDirectories(directory)
        GeoRuleSets.bundled.forEach { country ->
            val name = GeoRuleSets.fileName(country)
            val file = directory.resolve(name)
            if (!Files.isRegularFile(file)) {
                val resource = javaClass.getResourceAsStream("/rule-set/$name") ?: error("В комплекте отсутствует $name")
                resource.use { Files.copy(it, file) }
            }
        }
        return directory
    }

    fun reportError(message: String) = workspace.showFailure(message, null)

    private fun writeLog(message: String) {
        writeExpertJournal(expertJournal, root, message, System.currentTimeMillis())
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        simple.archiveOffer = null
        startGate.requestStop()
        cancelExpertScopeAfterShutdown(scope) {
            runBlocking(Dispatchers.IO) { backend.stop(null) }
        }
        // Explicit OS recovery is separate: closing a window must not silently remove leak protection.
    }
}
