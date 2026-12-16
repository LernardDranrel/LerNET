package app.lernet.desktop

import app.lernet.config.model.FolderRemoval
import app.lernet.config.net.AppTraffic
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ImportSourceChanged
import app.lernet.config.policy.PolicyInventoryChange
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyTemplateEditor
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceRepository
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.desktop.expert.ExpertConnection
import app.lernet.desktop.expert.ExpertEditReceipt
import app.lernet.desktop.expert.ExpertExit
import app.lernet.desktop.expert.ExpertExternalProfile
import app.lernet.desktop.expert.ExpertFolder
import app.lernet.desktop.expert.ExpertIntent as UiIntent
import app.lernet.desktop.expert.ExpertInterface
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertProfile
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.expert.description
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
import app.lernet.engine.policy.ExpertPolicyPersistence
import app.lernet.engine.policy.ExpertRuntimeController
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.ExpertWorkspaceGate
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.policy.outputReading
import app.lernet.engine.policy.tunnelHealth
import app.lernet.engine.text.UserText
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.TemplateAction
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import kotlinx.serialization.SerializationException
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

    @Volatile private var runtime: ExpertRuntimeController? = null

    @Volatile private var externalError: String? = null

    private val guardEnabled get() = guard.requested

    @Volatile private var deferredInventory = false

    @Volatile private var automaticInventoryAllowed = true
    private var adoptedInventory: TransferBundle? = null

    @Volatile private var admission: WindowsExpertAdmission? = null

    @Volatile private var adapterRetry: WindowsExpertAttempt? = null

    @Volatile private var restoring: Pair<DesktopExpertAck, PolicyWorkspace>? = null
    private val templateForConfig = Collections.synchronizedMap(WeakHashMap<PolicyAssembledConfig, DesktopExpertAck>())

    private val protection = WindowsExpertProtection()
    private val guard = WindowsGuardControl(root, protection)
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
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
                snapshot, program, EnginePlatform.WINDOWS,
                defaults = preferences.engineDefaults(strict = EngineDefaults().strictRoute),
                ruleSetDirectory = sets.toString(), probeUrl = preferences.healthUrl,
                underlayInterface = WindowsPhysicalNetwork.select().name
            ).also { config ->
                if (config.isValid) {
                    simple.sessionMarks.invalidateExpert()
                    templateForConfig[config] = ack
                }
            }
        }, log = ::writeLog, controlReady = { core, port ->
            if (guardEnabled) armGuard(core, port, null)
        }, prepareIngress = { core, tunName, capturedLease ->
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
        }, beforeStop = {
            if (guardEnabled) protection.revokeOwnedTun().getOrThrow()
        }, permitIngress = ::permitGuardIngress
    )

    init {
        simple.expertLibrary = { runtime?.state?.value }
        simple.archiveOffer = { source -> archiveOffer(source, mutable.value) }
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
                mutex.withLock { refreshInventory() }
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
            val snapshot = runtime?.state?.value ?: continue
            when {
                snapshot.phase == ExpertSessionPhase.RUNNING -> {
                    runCatching { backend.networkChanged() }
                        .onFailure { writeLog("Смена сети: не удалось обновить underlay Эксперта: ${it.message}") }
                }
                retry != null && !startGate.isCurrent(retry.epoch) -> {
                    if (adapterRetry === retry) adapterRetry = null
                }
                retry != null &&
                    ExpertUnderlayRecovery.shouldRetryFailedStart(
                        snapshot.desiredEnabled, snapshot.phase, snapshot.errors,
                    ) &&
                    runCatching { WindowsPhysicalNetwork.select() }.isSuccess -> {
                    if (adapterRetry !== retry) continue
                    adapterRetry = null
                    if (!retry.source.sameAs(simple.expertOrigin())) {
                        reportError(WindowsExpertRequest.CHANGED)
                        continue
                    }
                    writeLog("Физический адаптер снова доступен. Повторяем запуск Эксперта.")
                    writeLog(DiagnosticJournal.wire(DiagEvent.START_RETRY, DiagKind.EDGE, "outcome" to "adapter"))
                    dispatch(UiIntent.Start, retry)
                }
            }
        }
    }

    private suspend fun refreshInventory(allowLiveApply: Boolean = true) {
        try {
            val previousRuntime = runtime?.state?.value
            if (previousRuntime?.applying == true ||
                previousRuntime?.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
            ) {
                deferredInventory = true
                return
            }
            val bundle = TransferCodec.decode(DesktopTransfer.export(simple.state.value.saved))
            val publishAddition = automaticInventoryAllowed &&
                PolicyInventoryChange.isAddition(adoptedInventory, bundle) &&
                previousRuntime?.phase == ExpertSessionPhase.RUNNING &&
                !previousRuntime.hasDraftChanges &&
                previousRuntime.appliedRevision == previousRuntime.saved.revision &&
                previousRuntime.appliedPolicy == previousRuntime.saved
            val workspace = repository.open(bundle)
            val current = runtime
            if (current == null) {
                val created = ExpertRuntimeController(
                    workspace.saved, PolicyMigration.inventory(bundle), RoutePlatform.WINDOWS, backend,
                    ExpertPolicyPersistence { saved, draft ->
                        repository.persist(saved, draft)
                        Unit
                    },
                    scope,
                    clockMs = { System.nanoTime() / 1_000_000 }, initialDraft = workspace.draft,
                    onDiagnostic = ::writeLog,
                )
                runtime = created
                scope.launch {
                    created.state.collect { snapshot ->
                        present(snapshot)
                        if (deferredInventory &&
                            !snapshot.applying &&
                            snapshot.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
                        ) {
                            mutex.withLock {
                                if (deferredInventory) {
                                    deferredInventory = false
                                    refreshInventory()
                                }
                            }
                        }
                    }
                }
            } else if (current.state.value.applying ||
                current.state.value.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
            ) {
                deferredInventory = true
            } else {
                current.handle(
                    RuntimeIntent.WorkspaceChanged(
                        workspace.saved, workspace.draft, PolicyMigration.inventory(bundle)
                    )
                )
                // Inventory additions are the only automatic policy publication. Draft edits still require Save/Apply.
                if (allowLiveApply &&
                    publishAddition &&
                    !current.state.value.hasDraftChanges &&
                    current.state.value.phase == ExpertSessionPhase.RUNNING &&
                    current.state.value.appliedRevision != workspace.saved.revision
                ) {
                    current.handle(RuntimeIntent.ApplySaved)
                    rememberAcknowledged(current)
                }
            }
            val inventoryChanged = adoptedInventory != bundle
            adoptedInventory = bundle
            val folderIndex = PolicyMigration.folderIndex(workspace.legacy)
            val suggestedTrees = PolicyMigration.effectiveScopes(workspace.legacy, folderIndex)
            mutable.update {
                it.copy(
                    workspaceReady = true,
                    workspaceError = null,
                    inventoryRevision = if (inventoryChanged) it.inventoryRevision + 1 else it.inventoryRevision,
                    selectedTemplateId = workspace.selectedTemplateId,
                    templateChoices = workspace.templateChoices,
                    profiles = workspace.legacy.profiles.map { profile ->
                        ExpertProfile(
                            profile.id, profile.name, folderIndex[profile.id],
                            profile.outbounds.firstOrNull { outbound -> outbound.id == profile.selectedOutboundId }?.type.orEmpty(),
                            interfaceBinding = ExternalExitProfiles.binding(profile),
                            subscriptionUrl = profile.subscriptionUrl,
                            requiredPlatform = ExternalExitProfiles.platformRequirement(profile),
                            suggestedTree = suggestedTrees.getValue(profile.id),
                        )
                    },
                    folders = workspace.legacy.groups.map { group ->
                        ExpertFolder(group.id, group.name, group.subscriptionUrl, group.profileIds)
                    },
                    externalProfiles = workspace.legacy.profiles.mapNotNull { profile ->
                        ExternalExitProfiles.describe(profile)?.let { request ->
                            ExpertExternalProfile(profile.id, request, ExternalExitProfiles.fingerprint(profile))
                        }
                    }
                )
            }
        } catch (failure: Exception) {
            val message = UserText.withReason("Не удалось прочитать рабочую область", failure)
            mutable.update {
                if (it.workspaceReady && runtime != null) {
                    // Already open: one operation banner, keep the pages.
                    it.copy(error = message, workspaceError = null)
                } else {
                    // First open failed: gate UI only (never also set error — dual banners + weight gap).
                    it.copy(workspaceError = message, error = null, workspaceReady = false)
                }
            }
            // Do not stash in externalError on first-open fail: present() would re-publish it as state.error.
            if (runtime != null) externalError = message else externalError = null
            writeLog(message)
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
        return withContext(Dispatchers.IO) { simple.duplicateReviewedProfile(expected) }
    }

    fun renameFolder(id: String, name: String) = simple.renameGroup(id, name)

    suspend fun deleteFolder(target: FolderRemoval): String? =
        withContext(Dispatchers.IO) { simple.deleteGroup(target) }

    suspend fun refreshSubscription(url: String): String =
        withContext(Dispatchers.IO) { simple.refreshSubscriptionNow(url) }

    suspend fun changeTemplate(visible: ExpertUiState, action: TemplateAction): String? {
        val expected = PolicyTemplateEditor(
            visible.selectedTemplateId, visible.templateChoices, visible.saved, visible.draft,
        )
        return try {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    val controller = checkNotNull(runtime) { "Дождись загрузки схемы." }
                    val snapshot = controller.state.value
                    val before = repository.snapshot()
                    check(visible.workspaceReady && visible.inventoryRevision == mutable.value.inventoryRevision) {
                        "Состав библиотеки изменился. Проверьте шаблоны и повторите действие."
                    }
                    check(!snapshot.applying && snapshot.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                        "Дождись завершения операции с туннелем."
                    }
                    check(snapshot.draftPersistenceError == null && snapshot.draft == before.draft && snapshot.saved == before.saved) {
                        "Сначала сохрани изменения текущей схемы."
                    }
                    val appliedId = backend.assembled?.let { templateForConfig[it]?.templateId }
                    if (action is TemplateAction.Delete && appliedId == action.id && snapshot.tun != null) {
                        error("Этот шаблон действует в сети. Сначала примени другой шаблон или выключи Эксперт.")
                    }
                    // Keep the runtime and store together if the picker is dismissed during the disk write.
                    withContext(NonCancellable) {
                        val next = when (action) {
                            is TemplateAction.Select -> repository.selectTemplate(action.id, expected)
                            is TemplateAction.Create -> repository.createTemplate(action.name, expected)
                            is TemplateAction.Rename -> repository.renameTemplate(action.id, action.name, expected)
                            is TemplateAction.Delete -> repository.deleteTemplate(action.id, expected)
                        }
                        val switched = next.selectedTemplateId != before.selectedTemplateId
                        if (switched) {
                            controller.handle(
                                RuntimeIntent.WorkspaceChanged(next.saved, next.draft, PolicyMigration.inventory(next.legacy))
                            )
                        }
                        mutable.update { state ->
                            state.copy(
                                selectedTemplateId = next.selectedTemplateId, templateChoices = next.templateChoices,
                                saved = next.saved, draft = next.draft, appliedTemplateId = appliedId,
                                draftErrors = controller.state.value.draftErrors.distinct(),
                                selectedScope = if (switched) PolicyScope.Device else state.selectedScope,
                            )
                        }
                    }
                }
            }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            UserText.of(failure, "Не удалось изменить шаблон")
        }
    }

    fun dispatch(intent: UiIntent, visible: ExpertUiState = mutable.value) = dispatch(intent, null, visible)

    private fun dispatch(intent: UiIntent, start: WindowsExpertAttempt?, visible: ExpertUiState = mutable.value) {
        if (intent == UiIntent.InspectSystemGuard ||
            intent == UiIntent.EnableSystemGuard ||
            intent == UiIntent.DisableSystemGuard ||
            intent == UiIntent.RecoverSystemGuard
        ) {
            // Access to local recovery must survive an unreadable workspace.
            guardAction(intent, visible)
            return
        }
        val expectedTemplate = start?.template ?: visible.selectedTemplateId
        fun requireSameTemplate() = check(repository.snapshot().selectedTemplateId == expectedTemplate) {
            "Шаблон изменился. Повтори действие в открытой схеме."
        }
        suspend fun editTemplate(action: suspend () -> Unit) = mutex.withLock {
            requireSameTemplate()
            action()
        }
        suspend fun updateScheme(controller: ExpertRuntimeController, action: RuntimeIntent) = editTemplate {
            val current = repository.snapshot()
            check(
                visible.templateChoices == current.templateChoices &&
                    visible.inventoryRevision == mutable.value.inventoryRevision &&
                    visible.workspaceReady &&
                    current.selectedTemplateId in current.templateChoices.map { it.id } &&
                    TransferCodec.decode(DesktopTransfer.export(simple.state.value.saved)) == current.legacy
            ) {
                "Список конфигов или шаблонов изменился. Проверьте схему ещё раз."
            }
            controller.handle(action, visible.editorVersion)
            if (action == RuntimeIntent.ApplySaved) {
                rememberAcknowledged(controller)
                if (controller.state.value.appliedRevision == controller.state.value.saved.revision) {
                    automaticInventoryAllowed = true
                }
            }
        }
        fun completeEdit(requestId: String?, failure: String?) {
            if (requestId == null) return
            mutable.update { it.copy(editReceipt = ExpertEditReceipt(requestId, failure)) }
        }
        val startTicket = when (intent) {
            UiIntent.Start -> {
                if (start == null || mutable.value.protection.changing) {
                    reportError("Откройте подтверждение запуска Эксперта.")
                    return
                }
                val accepted = startGate.requestIfCurrent(start.epoch)
                if (accepted == null) {
                    reportError(WindowsExpertRequest.CHANGED)
                    return
                }
                adapterRetry = null
                accepted
            }
            UiIntent.Stop -> {
                val ticket = startGate.beginStop() ?: return
                if (!simple.sessionMarks.expertStopped()) {
                    mutable.update { it.copy(notice = DesktopSessionMarks.RESUME_STOP_ERROR) }
                }
                adapterRetry = null
                flushExpertJournal(expertJournal, root, System.currentTimeMillis())
                writeLog(DiagnosticJournal.wire(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "user_stop", "stage" to "ui"))
                ticket
            }
            else -> null
        }
        externalError = null
        if (intent is UiIntent.SaveExternalExit) {
            while (true) {
                val current = mutable.value
                if (current.externalSavePending != null || current.externalSaveAck == intent.requestId) return
                val writing = current.copy(
                    externalSavePending = intent.requestId, externalSaveError = null, externalSaveErrorRequestId = null,
                )
                if (mutable.compareAndSet(current, writing)) break
            }
        }
        scope.launch {
            try {
                // Повторить / Refresh must re-read the file even after a failed open. ensureRuntime()
                // treats workspaceError as terminal and would never reach refreshInventory.
                if (intent is UiIntent.Refresh) {
                    externalError = null
                    mutable.update { it.copy(workspaceError = null, error = null) }
                    mutex.withLock { refreshInventory() }
                    refreshProtection()
                    return@launch
                }
                val controller = ensureRuntime()
                when (intent) {
                    is UiIntent.SelectScope -> editTemplate { mutable.update { it.copy(selectedScope = intent.scope) } }
                    is UiIntent.EditPolicy -> editTemplate {
                        check(intent.policy.revision == controller.state.value.saved.revision) { "Схема обновилась. Повтори изменение." }
                        check(intent.templateId == expectedTemplate) { "Шаблон изменился. Откройте схему заново." }
                        controller.handle(RuntimeIntent.EditChecked(intent.base, intent.policy))
                        if (intent.requestId != null) {
                            val snapshot = controller.state.value
                            val durable = repository.snapshot()
                            val failure = snapshot.draftPersistenceError ?: if (durable.draft != snapshot.draft ||
                                durable.selectedTemplateId != intent.templateId
                            ) {
                                "Запись черновика не подтверждена."
                            } else {
                                null
                            }
                            completeEdit(intent.requestId, failure)
                        }
                    }
                    is UiIntent.UpdateLayout -> {
                        val change = RuntimeIntent.UpdateLayout(intent.scope, intent.points, intent.clear)
                        if (change.clear) {
                            updateScheme(controller, change)
                        } else {
                            editTemplate { controller.handle(change) }
                        }
                    }
                    UiIntent.SaveDraft -> updateScheme(controller, RuntimeIntent.SaveDraft)
                    UiIntent.DiscardDraft -> updateScheme(controller, RuntimeIntent.DiscardDraft)
                    UiIntent.RestoreAppliedToDraft -> updateScheme(controller, RuntimeIntent.RestoreAppliedToDraft)
                    UiIntent.ApplySaved -> updateScheme(controller, RuntimeIntent.ApplySaved)
                    UiIntent.Start -> startGate.runIfCurrent(requireNotNull(startTicket)) {
                        check(!mutable.value.protection.changing) { "Дождись завершения настройки защиты Windows." }
                        check(guard.preferenceKnown) { WindowsGuardPreference.UNKNOWN }
                        val attempt = requireNotNull(start)
                        val before = repository.snapshot()
                        val live = controller.state.value
                        if (attempt.template != null) {
                            requireSameTemplate()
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
                        if (!startGate.isCurrent(startTicket)) return@runIfCurrent
                        rememberAcknowledged(controller)
                        val after = controller.state.value
                        if (after.appliedRevision == after.saved.revision) automaticInventoryAllowed = true
                        if (ExpertUnderlayRecovery.shouldRetryFailedStart(after.desiredEnabled, after.phase, after.errors) &&
                            attempt.source.sameAs(simple.expertOrigin())
                        ) {
                            adapterRetry = attempt.retry(startTicket, before.selectedTemplateId, after.saved, after.draft)
                        } else if (attempt.atSignIn && after.phase == ExpertSessionPhase.FAILED) {
                            simple.reportResume(ResumeIssue.START_FAILED)
                        }
                        refreshProtection()
                    }
                    UiIntent.Stop -> {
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
                    UiIntent.Refresh -> Unit // handled before ensureRuntime
                    UiIntent.RefreshInterfaces -> refreshInterfaces()
                    UiIntent.ClearConnectionHistory -> controller.handle(RuntimeIntent.ClearConnectionHistory, visible.editorVersion)
                    is UiIntent.SaveExternalExit -> saveExternalExit(intent)
                    is UiIntent.WakeExit -> exitKey(intent.id)?.let { controller.handle(RuntimeIntent.WakeExit(it), visible.editorVersion) }
                    is UiIntent.SleepExit ->
                        exitKey(intent.id)?.let { controller.handle(RuntimeIntent.SleepExit(it), visible.editorVersion) }
                    UiIntent.EnableSystemGuard, UiIntent.DisableSystemGuard,
                    UiIntent.RecoverSystemGuard, UiIntent.InspectSystemGuard -> Unit // handled before ensureRuntime
                    // Window actions are handled by the shell.
                    UiIntent.Import, UiIntent.Export, UiIntent.OpenNetworkObservation -> Unit
                }
            } catch (failure: Exception) {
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
                    showFailure("Действие не выполнено", failure)
                    if (intent is UiIntent.EditPolicy) {
                        completeEdit(intent.requestId, externalError ?: "Не удалось записать изменения.")
                    }
                }
            } finally {
                if (intent == UiIntent.Stop) startGate.finishStop(requireNotNull(startTicket))
            }
        }
    }

    private suspend fun saveExternalExit(intent: UiIntent.SaveExternalExit) = mutex.withLock {
        if (mutable.value.externalSaveAck == intent.requestId) {
            mutable.update { it.copy(externalSavePending = null) }
            return@withLock
        }
        // Already holding mutex — do not call ensureRuntime() (its refreshOnce takes the same mutex).
        if (runtime == null) refreshInventory(allowLiveApply = false)
        val active = requireNotNull(runtime) {
            mutable.value.workspaceError ?: "Рабочая область не загрузилась. Нажми «Повторить»."
        }
        check(
            !active.state.value.applying &&
                active.state.value.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
        ) {
            "Дождись завершения переключения или применения схемы"
        }
        refreshInventory(allowLiveApply = false)
        val beforeBundle = TransferCodec.decode(DesktopTransfer.export(simple.state.value.saved))
        val existing = intent.profileId?.let { id ->
            requireNotNull(beforeBundle.profiles.firstOrNull { it.id == id }) { "Конфиг удалён" }
        }
        if (existing != null) {
            check(existing.subscriptionUrl.isNullOrBlank()) {
                "Этот конфиг обновляется по подписке. Создайте копию перед редактированием."
            }
            check(intent.expectedFingerprint == ExternalExitProfiles.fingerprint(existing)) {
                "Конфиг изменился. Открой его заново перед редактированием."
            }
        }
        if (intent.request.kind == ExternalExitKind.CORPORATE_INTERFACE) {
            val binding = requireNotNull(intent.request.binding)
            val unchanged = existing?.let(ExternalExitProfiles::binding) == ExternalExitProfiles.normalizeBinding(binding)
            if (!unchanged) {
                val actual = WindowsAdapterInventory.read(ownedInterfaceIndex()).firstOrNull {
                    it.binding == ExternalExitProfiles.normalizeBinding(binding)
                }
                check(actual?.eligible == true) {
                    "Выбранный интерфейс изменился или отключён. Обнови список и выбери его снова."
                }
            }
        }
        val profileId = existing?.id ?: UUID.randomUUID().toString()
        val outboundId = existing?.selectedOutboundId ?: UUID.randomUUID().toString()
        val profile = ExternalExitProfiles.build(intent.request, profileId, outboundId, existing)
        val afterBundle = beforeBundle.copy(
            profiles =
            if (existing == null) {
                beforeBundle.profiles + profile
            } else {
                beforeBundle.profiles.map {
                    if (it.id == profileId) profile else it
                }
            }
        )
        synchronized(simple) {
            check(TransferCodec.decode(DesktopTransfer.export(simple.state.value.saved)) == beforeBundle) {
                "Список конфигов изменился. Повтори сохранение после обновления."
            }
            check(repository.snapshot().legacy == beforeBundle) {
                "Рабочая область не обновилась. Обнови список перед сохранением."
            }
            val plan = repository.previewInventory(afterBundle)
            repository.commitImported(plan) { updated -> simple.commitWorkspaceInventoryIfUnchanged(beforeBundle, updated) }
        }
        refreshInventory()
        mutable.update {
            it.copy(
                externalSavePending = null, externalSaveAck = intent.requestId, externalSaveError = null,
                externalSaveErrorRequestId = null,
                notice =
                if (existing == null) {
                    "Внешний выход добавлен. Выбери его в правиле."
                } else {
                    "Конфиг сохранён. Примени сохранённую схему, чтобы изменить активный выход."
                }
            )
        }
    }

    private fun ownedInterfaceIndex(): Int? = backend.identity?.interfaceId?.split(':')?.getOrNull(1)?.toIntOrNull()

    private fun refreshInterfaces() {
        mutable.update { it.copy(interfacesLoading = true, interfacesNotice = null) }
        scope.launch {
            try {
                val adapters = WindowsAdapterInventory.read(ownedInterfaceIndex())
                mutable.update {
                    it.copy(
                        interfacesLoading = false,
                        interfaces = adapters.map { adapter ->
                            ExpertInterface(
                                adapter.binding,
                                adapter.binding.name + adapter.description.takeIf(String::isNotBlank)
                                    ?.let { value -> " · $value" }.orEmpty(),
                                adapter.status, adapter.eligible, adapter.reason
                            )
                        },
                        interfacesNotice = "Снимок интерфейсов Windows. " +
                            "Ядро повторно проверяет GUID, имя и номер перед каждым соединением; " +
                            "шифрование самого адаптера этим не доказывается."
                    )
                }
            } catch (failure: Exception) {
                mutable.update {
                    it.copy(
                        interfacesLoading = false, interfaces = emptyList(),
                        interfacesNotice = UserText.withReason("Не удалось прочитать интерфейсы", failure)
                    )
                }
            }
        }
    }

    private fun guardAction(intent: UiIntent, visible: ExpertUiState) {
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
                if (!inspect) {
                    mutex.withLock {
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
                }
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

    internal fun importerFor(approval: DesktopArchiveOffer?): WorkspaceImport = { raw, replace ->
        importArchive(raw, replace, approval)
    }

    private suspend fun importArchive(raw: String, replace: Boolean, approval: DesktopArchiveOffer?) {
        mutex.withLock {
            try {
                check(runtime?.state?.value?.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                    "Дождись завершения переключения"
                }
                check(runtime?.state?.value?.applying != true) { "Дождись завершения применения схемы" }
                refreshInventory(allowLiveApply = false)
                synchronized(simple) {
                    val beforeBundle = TransferCodec.decode(DesktopTransfer.export(simple.state.value.saved))
                    check(repository.snapshot().legacy == beforeBundle) {
                        "Список конфигов изменился. Обнови его перед импортом."
                    }
                    val plan = repository.previewImported(raw, replace)
                    if (replace) {
                        if (approval?.acceptsReplacement(simple.state.value.saved, state.value, plan.before) != true) {
                            throw ImportSourceChanged()
                        }
                        simple.sessionMarks.invalidateRestores()
                    }
                    repository.commitImported(plan) { updated ->
                        simple.commitWorkspaceInventoryIfUnchanged(beforeBundle, updated)
                    }
                    if (replace) {
                        templateForConfig.clear()
                        mutable.update { it.copy(appliedTemplateId = null) }
                    }
                }
                automaticInventoryAllowed = false
                refreshInventory(allowLiveApply = false)
                externalError = null
                mutable.update {
                    it.copy(
                        notice = "Импортирована копия рабочей области. Проверь схему перед применением.",
                        error = projectedRuntimeError(runtime?.state?.value)
                    )
                }
            } catch (_: SerializationException) {
                showFailure("Импорт не завершён. Проверьте формат архива LerNET", null)
                throw IllegalArgumentException("Проверьте формат архива LerNET")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showFailure("Импорт не завершён", failure)
                throw failure
            }
        }
    }

    internal fun archiveOffer(source: StoredState, visible: ExpertUiState) =
        DesktopArchiveOffer(source, visible = visible) { mutex.withLock { repository.snapshot() } }

    fun exportArchive(target: Path, offer: DesktopArchiveOffer, subscriptions: Boolean) {
        scope.launch {
            try {
                val options = ArchiveOptions(templates = true, subscriptions = subscriptions)
                offer.write(target, options) { simple.state.value.saved }
                externalError = null
                mutable.update {
                    it.copy(
                        notice = "Рабочая область сохранена · ${target.fileName}",
                        error = projectedRuntimeError(runtime?.state?.value)
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showFailure("Не удалось сохранить архив", failure)
            }
        }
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

    /**
     * Waits for the workspace runtime (up to 30 s), forcing one [refreshInventory] if still null.
     * Throws with an honest message — never the perpetual «ещё загружается» after a failed open.
     */
    private suspend fun ensureRuntime(): ExpertRuntimeController {
        val ready = ExpertWorkspaceGate.await(
            get = { runtime },
            refreshOnce = { mutex.withLock { refreshInventory() } },
            failed = { mutable.value.workspaceError != null && runtime == null },
        )
        if (ready != null) return ready
        val fatal = mutable.value.workspaceError
        if (fatal != null) error(fatal)
        error("Рабочая область не загрузилась за 30 с. Нажми «Обновить» в меню Эксперта и повтори.")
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

    private fun present(snapshot: ExpertRuntimeState) {
        val config = backend.assembled
        val paths = snapshot.inactiveNodeIds
        val physicalExits = config?.exits?.associateBy { it.key }.orEmpty()
        val channels = snapshot.appliedPolicy?.channels.orEmpty().associate { it.id to it.name }
        mutable.update { previous ->
            val profiles = previous.profiles.associate { it.id to it.name }
            val folders = previous.folders.associate { it.id to it.name }
            previous.copy(
                workspaceReady = true,
                workspaceError = null,
                saved = snapshot.saved, draft = snapshot.draft,
                nativeTunnel = snapshot.tun, draftErrors = snapshot.draftErrors.distinct(),
                policyHistory = snapshot.policyHistory,
                applied = snapshot.appliedPolicy, appliedRevision = snapshot.appliedRevision,
                outputReading = snapshot.outputReading, appliedProgram = snapshot.appliedProgram,
                appliedTemplateId = config?.let { templateForConfig[it] }?.takeIf { it.revision == snapshot.appliedRevision }?.templateId,
                tunnelIdentity = snapshot.tun?.let { "${it.instanceId} · ${it.interfaceId}" },
                capabilities = snapshot.capabilities,
                phase = if (snapshot.applying) ExpertPhase.APPLYING else ExpertPhase.valueOf(snapshot.phase.name),
                desiredEnabled = snapshot.desiredEnabled,
                runningSinceEpochMs = snapshot.runningSinceEpochMs,
                networkReason = snapshot.networkReason,
                tunnelHealth = snapshot.tunnelHealth,
                busy = snapshot.applying,
                error = externalError ?: projectedRuntimeError(snapshot),
                inactiveReasons = paths.associateWith { id ->
                    if (snapshot.inactiveProtections.any { it.nodeId == id }) {
                        "Защита этой ветки здесь не действует: условие предназначено для другой платформы. " +
                            "Ветка сохранена и не выполняется в Windows."
                    } else {
                        "Эта ветка предназначена для другой платформы или выключена вместе с родителем. " +
                            "Она сохранена и не выполняется в Windows."
                    }
                },
                exits = snapshot.exits.map { exit ->
                    val physical = physicalExits[exit.key]
                    val selected = snapshot.evidence.selected(exit.key)
                    ExpertExit(
                        id = exitId(exit.key),
                        name = profiles[exit.key.profileId] ?: exit.key.profileId,
                        targetDescription = exit.key.description(channels, folders, selected),
                        phase = exit.phase, profileId = exit.key.profileId, channelId = exit.key.channelId,
                        latencyMs = exit.latencyMs, activeFlows = exit.activeFlows, pendingFlows = exit.pendingFlows,
                        coldStart = physical?.lifecycle?.coldStart == true, reason = exit.reason,
                        lastCheck = exit.lastCheckMs?.let { timeFormat.format(Instant.ofEpochMilli(it)) },
                        canWake = physical != null && exit.canWake && !snapshot.applying,
                        canSleep = physical != null && exit.canSleep && !snapshot.applying,
                        folderId = exit.key.folderId, chosen = selected,
                        drainingFlows = exit.drainingFlows,
                    )
                },
                connections = snapshot.connections.map { flow ->
                    ExpertConnection(
                        "${flow.identity?.instanceId.orEmpty()}:${flow.id}",
                        flow.application?.takeIf { it.isNotBlank() }?.let(WindowsProcessIdentity::observationLabel)
                            ?: "Владелец не определён ядром",
                        flow.destination, flow.protocol, flow.decision,
                        if (flow.nodeIds.isEmpty()) {
                            "Ядро не передало путь по узлам для этого соединения."
                        } else {
                            "Ядро сопоставило соединение с ${flow.nodeIds.size} узлами " +
                                "версии ${flow.policyRevision ?: "не определена"}."
                        },
                        flow.nodeIds, flow.exit?.let(::exitId), flow.uploadedBytes, flow.downloadedBytes, flow.active,
                        snapshot.protectedRule(flow),
                        policyRevision = flow.policyRevision,
                        startedAtMs = flow.startedAtMs,
                        domain = flow.domain, destinationIp = flow.destinationIp, destinationPort = flow.destinationPort,
                        sourceIp = flow.sourceIp, sourcePort = flow.sourcePort, processName = flow.processName,
                        processPath = flow.application,
                        network = flow.network, sniffedProtocol = flow.sniffedProtocol, geoCountry = flow.geoCountry,
                        physicalNetwork = flow.physicalNetwork,
                        observedAtMs = flow.observedAtMs, closedAtMs = flow.closedAtMs,
                        errorReason = flow.errorReason, state = flow.state, lastUpdateAtMs = flow.lastUpdateAtMs,
                        errorStage = flow.errorStage,
                        closeReason = flow.closeReason,
                        inspection = flow.inspection, detailsLimited = flow.detailsLimited,
                        path = flow.path,
                        countersKnown = flow.countersKnown, identity = flow.identity,
                    )
                },
                connectionHistoryLimit = snapshot.connectionHistoryLimit,
                historyClearing = snapshot.historyClearing, historyClearIssue = snapshot.historyClearIssue,
                historyChange = snapshot.historyChange,
                connectionHistoryTruncated = snapshot.connectionHistoryTruncated,
                connectionDroppedCount = snapshot.connectionDroppedCount,
                directNetwork = snapshot.directNetwork,
                events = snapshot.reasons,
                protection = previous.protection.copy(
                    exitFailureEnforced = snapshot.phase == ExpertSessionPhase.RUNNING && snapshot.appliedRevision != null,
                    dnsFollowsPolicy = config?.dnsSafetyErrors?.isEmpty() == true && snapshot.phase == ExpertSessionPhase.RUNNING,
                    ipv6Covered = config != null && snapshot.phase == ExpertSessionPhase.RUNNING
                ),
            )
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

    private fun showFailure(prefix: String, failure: Throwable?) {
        val message = if (failure == null) prefix else UserText.withReason(prefix.trimEnd('.', ' '), failure)
        externalError = message
        mutable.update { it.copy(error = message) }
        writeLog(message)
    }

    fun reportError(message: String) = showFailure(message, null)

    private val expertJournal = DiagnosticJournal()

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

internal inline fun cancelExpertScopeAfterShutdown(scope: CoroutineScope, shutdown: () -> Unit) {
    try {
        shutdown()
    } finally {
        scope.cancel()
    }
}

/** Stop invalidates Start requests waiting behind a previous operation, before its coroutine is scheduled. */
internal class DesktopExpertStartGate(private val mutex: Mutex) {
    private val desiredEpoch = AtomicLong()
    private var stopping: Long? = null

    fun snapshot(): Long = desiredEpoch.get()

    @Synchronized fun requestIfCurrent(expected: Long): Long? =
        if (stopping == null && desiredEpoch.compareAndSet(expected, expected + 1)) expected + 1 else null

    fun requestStart(): Long = desiredEpoch.incrementAndGet()

    fun requestStop() {
        desiredEpoch.incrementAndGet()
    }

    /** Serialize receipt publication with revocation, without delaying native cancellation on the operation mutex. */
    @Synchronized fun beginStop(): Long? {
        if (stopping != null) return null
        return desiredEpoch.incrementAndGet().also { stopping = it }
    }

    @Synchronized fun finishStop(ticket: Long) {
        if (ticket == stopping) stopping = null
    }

    @Synchronized fun whileAdmitted(action: () -> Unit) {
        if (stopping == null) action()
    }

    fun isCurrent(ticket: Long): Boolean = ticket == desiredEpoch.get()

    suspend fun runIfCurrent(ticket: Long, action: suspend () -> Unit) = mutex.withLock {
        if (isCurrent(ticket)) action()
    }
}

/** Window actions may clear their own error, never acknowledge an unwritten runtime draft. */
internal fun projectedRuntimeError(snapshot: ExpertRuntimeState?): String? = snapshot?.let {
    (it.errors + it.draftErrors + listOfNotNull(it.draftPersistenceError))
        .distinct().takeIf { messages -> messages.isNotEmpty() }?.joinToString("\n")
}

/** File rotation stays at 5_000_000 bytes and one previous file. A disk error is remembered, not thrown. */
internal fun flushExpertJournal(journal: DiagnosticJournal, root: Path, nowMs: Long) {
    journal.drain(nowMs).forEach { line -> appendExpertLine(journal, root, line) }
}

internal fun writeExpertJournal(journal: DiagnosticJournal, root: Path, message: String, nowMs: Long) {
    val line = journal.incoming(message, nowMs) ?: return
    appendExpertLine(journal, root, line)
}

private fun appendExpertLine(journal: DiagnosticJournal, root: Path, line: String) {
    try {
        val file = root.resolve("expert.log")
        if (Files.exists(file) && Files.size(file) > 5_000_000) {
            Files.move(
                file, root.resolve("expert.log.1"), StandardCopyOption.REPLACE_EXISTING,
            )
        }
        Files.writeString(
            file, line + "\n",
            StandardOpenOption.CREATE, StandardOpenOption.APPEND,
        )
    } catch (failure: Exception) {
        journal.noteDrop()
        failure.javaClass
    }
}
