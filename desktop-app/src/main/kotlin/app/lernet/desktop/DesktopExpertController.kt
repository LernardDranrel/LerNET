package app.lernet.desktop

import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.PolicyInventoryChange
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceRepository
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.controls.TemplateAction
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.redact.SecretRedactor
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.desktop.expert.ExpertApplication
import app.lernet.desktop.expert.ExpertConnection
import app.lernet.desktop.expert.ExpertEvent
import app.lernet.desktop.expert.ExpertExit
import app.lernet.desktop.expert.ExpertExternalProfile
import app.lernet.desktop.expert.ExpertFolder
import app.lernet.desktop.expert.ExpertIntent as UiIntent
import app.lernet.desktop.expert.ExpertInterface
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertProfile
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.protection.ProtectionIpc
import app.lernet.desktop.protection.ProtectionLease
import app.lernet.desktop.protection.ProtectionPlan
import app.lernet.desktop.protection.ProtectionRequest
import app.lernet.desktop.protection.ProtectionScope
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertIntent as RuntimeIntent
import app.lernet.engine.policy.ExpertPolicyPersistence
import app.lernet.engine.policy.ExpertRuntimeController
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.ExpertWorkspaceGate
import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.tunnelHealth
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyTarget
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The coordinator keeps durable workspace edits separate from the native acknowledged policy. */
internal class DesktopExpertController(private val simple: DesktopController) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val startGate = DesktopExpertStartGate(mutex)
    private val root = simple.workspaceDirectory()
    private val repository = PolicyWorkspaceRepository(PolicyWorkspaceStore(root.resolve("network-workspace.json")))
    private val mutable = MutableStateFlow(ExpertUiState(NetworkPolicy(), administrator = WindowsElevation.isElevated, workspaceReady = false))
    val state = mutable
    private val closed = AtomicBoolean()
    private val epochOffsetMs = System.currentTimeMillis() - System.nanoTime() / 1_000_000

    @Volatile private var runtime: ExpertRuntimeController? = null

    @Volatile private var externalError: String? = null

    @Volatile private var guardEnabled = runCatching {
        Files.readString(root.resolve("expert-guard-enabled")) == "enabled"
    }.getOrDefault(false)

    @Volatile private var deferredInventory = false

    @Volatile private var automaticInventoryAllowed = true
    private var adoptedInventory: TransferBundle? = null
    @Volatile private var restoring: Pair<DesktopExpertAck, PolicyWorkspace>? = null
    private val templateForConfig = Collections.synchronizedMap(WeakHashMap<PolicyAssembledConfig, DesktopExpertAck>())

    @Volatile private var activeGuardPlan: ProtectionPlan? = null
    private val protection = WindowsExpertProtection()
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
    private val backend = WindowsExpertBackend(
        object : WindowsExpertOwner {
            override fun workspaceDirectory() = simple.workspaceDirectory()
            override fun reserveExpertMode() = simple.reserveExpertMode()
            override fun releaseExpertMode(restorePrevious: Boolean) = simple.releaseExpertMode(restorePrevious)
        },
        scope, assemble = { program ->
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
        }, probeUrl = { simple.state.value.saved.healthUrl }, log = ::writeLog, controlReady = { core, port ->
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
        simple.simpleModeRestriction = {
            if (guardEnabled || mutable.value.protection.systemGuardEnforced) {
                "Системная защита Эксперта блокирует обычный VPN. " +
                    "Открой «Эксперт → Защита и DNS» и восстанови сеть перед переключением."
            } else {
                null
            }
        }
        scope.launch {
            simple.state.map { it.saved }.distinctUntilChanged().collect {
                mutex.withLock { refreshInventory() }
            }
        }
        refreshApplications()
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
            if (signature == lastSignature) continue
            lastSignature = signature
            val snapshot = runtime?.state?.value ?: continue
            when {
                snapshot.phase == ExpertSessionPhase.RUNNING -> {
                    runCatching { backend.networkChanged() }
                        .onFailure { writeLog("Смена сети: не удалось обновить underlay Эксперта: ${it.message}") }
                }
                ExpertUnderlayRecovery.shouldRetryFailedStart(
                    snapshot.desiredEnabled, snapshot.phase, snapshot.errors,
                ) && runCatching { WindowsPhysicalNetwork.select() }.isSuccess -> {
                    writeLog("Физический адаптер снова доступен — повторяем запуск Эксперта.")
                    writeLog(DiagnosticJournal.wire(DiagEvent.START_RETRY, DiagKind.EDGE, "outcome" to "adapter"))
                    dispatch(UiIntent.Start)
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
            adoptedInventory = bundle
            mutable.update {
                it.copy(
                    workspaceReady = true,
                    workspaceError = null,
                    selectedTemplateId = workspace.selectedTemplateId,
                    templateChoices = workspace.templateChoices,
                    profiles = workspace.legacy.profiles.map { profile ->
                        val folder = workspace.legacy.groups.firstOrNull { profile.id in it.profileIds }
                        ExpertProfile(
                            profile.id, profile.name, folder?.id,
                            profile.outbounds.firstOrNull { outbound -> outbound.id == profile.selectedOutboundId }?.type.orEmpty(),
                            interfaceBinding = ExternalExitProfiles.binding(profile),
                            subscriptionUrl = profile.subscriptionUrl,
                        )
                    },
                    folders = workspace.legacy.groups.map { group ->
                        ExpertFolder(group.id, group.name, group.subscriptionUrl)
                    },
                    externalProfiles = workspace.legacy.profiles.mapNotNull { profile ->
                        ExternalExitProfiles.describe(profile)?.let { request ->
                            ExpertExternalProfile(profile.id, request, ExternalExitProfiles.fingerprint(profile))
                        }
                    }
                )
            }
        } catch (failure: Exception) {
            val message = app.lernet.engine.text.UserText.withReason("Не удалось прочитать рабочую область", failure)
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

    fun startKeepingVpn(profileId: String, expected: NetworkPolicy) = dispatch(UiIntent.Start, profileId to expected)

    fun copyProfile(profileId: String) = simple.duplicateProfile(profileId)

    fun renameFolder(id: String, name: String) = simple.renameGroup(id, name)

    fun deleteFolder(id: String) = simple.deleteGroup(id)

    fun refreshSubscription(url: String) = simple.refreshSubscription(url)

    suspend fun changeTemplate(action: TemplateAction): String? {
        val expected = mutable.value.selectedTemplateId
        return try {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    val controller = checkNotNull(runtime) { "Дождись загрузки схемы." }
                    val snapshot = controller.state.value
                    val before = repository.snapshot()
                    check(before.selectedTemplateId == expected) { "Шаблон уже изменился. Повтори действие." }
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
                            is TemplateAction.Select -> repository.selectTemplate(action.id)
                            is TemplateAction.Create -> repository.createTemplate(action.name)
                            is TemplateAction.Rename -> repository.renameTemplate(action.id, action.name)
                            is TemplateAction.Delete -> repository.deleteTemplate(action.id)
                        }
                        val switched = next.selectedTemplateId != before.selectedTemplateId
                        if (switched) {
                            controller.handle(RuntimeIntent.WorkspaceChanged(next.saved, next.draft, PolicyMigration.inventory(next.legacy)))
                        }
                        mutable.update { state ->
                            state.copy(
                                selectedTemplateId = next.selectedTemplateId, templateChoices = next.templateChoices,
                                saved = next.saved, draft = next.draft, appliedTemplateId = appliedId,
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
            app.lernet.engine.text.UserText.of(failure, "Не удалось изменить шаблон")
        }
    }

    fun dispatch(intent: UiIntent) = dispatch(intent, null)

    private fun dispatch(intent: UiIntent, handover: Pair<String, NetworkPolicy>?, atSignIn: Boolean = false) {
        val expectedTemplate = mutable.value.selectedTemplateId
        fun requireSameTemplate() = check(repository.snapshot().selectedTemplateId == expectedTemplate) {
            "Шаблон изменился. Повтори действие в открытой схеме."
        }
        suspend fun editTemplate(action: suspend () -> Unit) = mutex.withLock {
            requireSameTemplate()
            action()
        }
        val startTicket = when (intent) {
            UiIntent.Start -> startGate.requestStart()
            UiIntent.Stop -> {
                simple.sessionMarks.expertStopped()
                startGate.requestStop()
                flushExpertJournal(expertJournal, root, System.currentTimeMillis())
                writeLog(DiagnosticJournal.wire(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "user_stop", "stage" to "ui"))
                null
            }
            else -> null
        }
        externalError = null
        if (intent is UiIntent.SaveExternalExit) {
            mutable.update {
                it.copy(
                    externalSavePending = intent.requestId, externalSaveError = null, externalSaveErrorRequestId = null
                )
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
                    refreshApplications()
                    refreshProtection()
                    return@launch
                }
                val controller = ensureRuntime()
                when (intent) {
                    is UiIntent.SelectScope -> editTemplate { mutable.update { it.copy(selectedScope = intent.scope) } }
                    is UiIntent.EditPolicy -> editTemplate {
                        check(intent.policy.revision == controller.state.value.saved.revision) { "Схема обновилась. Повтори изменение." }
                        controller.handle(RuntimeIntent.Edit(intent.policy))
                    }
                    is UiIntent.UpdateLayout -> editTemplate {
                        controller.handle(RuntimeIntent.UpdateLayout(intent.scope, intent.points, intent.clear))
                    }
                    UiIntent.SaveDraft -> editTemplate { controller.handle(RuntimeIntent.SaveDraft) }
                    UiIntent.DiscardDraft -> editTemplate { controller.handle(RuntimeIntent.DiscardDraft) }
                    UiIntent.RestoreAppliedToDraft -> editTemplate { controller.handle(RuntimeIntent.RestoreAppliedToDraft) }
                    UiIntent.ApplySaved -> editTemplate {
                        controller.handle(RuntimeIntent.ApplySaved)
                        rememberAcknowledged(controller)
                        if (controller.state.value.appliedRevision == controller.state.value.saved.revision) {
                            automaticInventoryAllowed = true
                        }
                    }
                    UiIntent.Start -> startGate.runIfCurrent(requireNotNull(startTicket)) {
                        if (!atSignIn) requireSameTemplate()
                        if (handover != null) {
                            check(simple.connectedVpnProfileId() == handover.first) {
                                "VPN-подключение изменилось. Повтори переключение режимов."
                            }
                            val target = PolicyTarget.Profile(
                                handover.first,
                                routeScope = PolicyMigration.effectiveScope(repository.snapshot().legacy, handover.first)
                            )
                            if (!controller.prepareVpnHandover(handover.second, target)) return@runIfCurrent
                        }
                        if (!startGate.isCurrent(requireNotNull(startTicket))) return@runIfCurrent
                        if (atSignIn) {
                            val candidate = checkNotNull(simple.sessionMarks.restoreCandidate(repository.snapshot(), simple.state.value.saved)) {
                                "Не удалось подтвердить последнюю действующую схему. Проверь шаблон и включи Эксперт вручную."
                            }
                            restoring = candidate
                            try {
                                controller.restore(candidate.second.saved)
                            } finally {
                                restoring = null
                            }
                        } else controller.handle(RuntimeIntent.Start)
                        if (startGate.isCurrent(startTicket)) rememberAcknowledged(controller)
                        if (controller.state.value.appliedRevision == controller.state.value.saved.revision) {
                            automaticInventoryAllowed = true
                        }
                        refreshProtection()
                    }
                    UiIntent.Stop -> {
                        val stopped = runCatching { controller.handle(RuntimeIntent.Stop) }
                        writeLog(DiagnosticJournal.wire(
                            DiagEvent.PROCESS_EXIT, DiagKind.EDGE,
                            "outcome" to "cleanup",
                            "code" to if (stopped.isSuccess) "ok" else "fail",
                            "stage" to "ui",
                        ))
                        stopped.getOrThrow()
                        simple.sessionMarks.expertStopped()
                        refreshProtection()
                    }
                    UiIntent.Refresh -> Unit // handled before ensureRuntime
                    UiIntent.RefreshInterfaces -> refreshInterfaces()
                    UiIntent.ClearConnectionHistory -> controller.handle(RuntimeIntent.ClearConnectionHistory)
                    is UiIntent.SaveExternalExit -> saveExternalExit(intent)
                    is UiIntent.WakeExit -> exitKey(intent.id)?.let { controller.handle(RuntimeIntent.WakeExit(it)) }
                    is UiIntent.SleepExit -> exitKey(intent.id)?.let { controller.handle(RuntimeIntent.SleepExit(it)) }
                    UiIntent.EnableSystemGuard -> error("Сначала подтверди защиту всего устройства")
                    UiIntent.DisableSystemGuard, UiIntent.RecoverSystemGuard -> disableSystemGuard()
                    // Window actions are handled by the shell.
                    UiIntent.Import, UiIntent.Export, UiIntent.ChooseExecutable, UiIntent.OpenNetworkObservation -> Unit
                }
            } catch (failure: Exception) {
                if (intent is UiIntent.SaveExternalExit) {
                    mutable.update {
                        it.copy(
                            externalSavePending = null, externalSaveErrorRequestId = intent.requestId,
                            externalSaveError = app.lernet.engine.text.UserText.of(failure, "Не удалось сохранить внешний выход")
                        )
                    }
                } else {
                    showFailure("Действие не выполнено", failure)
                }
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
                        interfacesNotice = app.lernet.engine.text.UserText.withReason("Не удалось прочитать интерфейсы", failure)
                    )
                }
            }
        }
    }

    fun enableSystemGuard() {
        scope.launch {
            try {
                mutex.withLock {
                    check(WindowsElevation.isElevated) { "Защите Windows нужны права администратора" }
                    check(
                        backend.identity == null &&
                            runtime?.state?.value?.phase !in setOf(
                                ExpertSessionPhase.RUNNING, ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING,
                            )
                    ) {
                        "Сначала останови Эксперт. " +
                            "Системная защита создаёт собственный адаптер при следующем включении."
                    }
                    backend.negotiateCapabilities()
                    val core = requireNotNull(backend.corePath)
                    val port = requireNotNull(backend.controlPort)
                    writeGuardPreference(true)
                    guardEnabled = true
                    armGuard(core, port, null)
                    refreshProtection()
                }
            } catch (failure: Exception) {
                showFailure("Не удалось включить защиту Windows", failure)
            }
        }
    }

    private fun permitGuardIngress(ack: ExpertNativeAck, capturedLease: () -> ProtectionLease) {
        if (!guardEnabled) return
        val luid = requireNotNull(ack.interfaceId.split(':').getOrNull(2)?.toLongOrNull()?.takeIf { it > 0 }) {
            "Ядро не подтвердило идентификатор адаптера для системной защиты"
        }
        armGuard(requireNotNull(backend.corePath), requireNotNull(backend.controlPort), luid, capturedLease())
    }

    private fun armGuard(core: Path, port: Int, luid: Long?, capturedLease: ProtectionLease? = null) {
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
        protection.arm(plan, lease).getOrThrow()
        writeLog(DiagnosticJournal.wire(DiagEvent.GUARD, DiagKind.EDGE, "outcome" to "arm"))
        activeGuardPlan = plan
    }

    private suspend fun disableSystemGuard() = mutex.withLock {
        runtime?.handle(RuntimeIntent.Stop)
        check(backend.identity == null && runtime?.state?.value?.tun == null) {
            "Ядро не подтвердило остановку. Системная защита сохранена; повтори остановку перед восстановлением сети."
        }
        try {
            protection.recover().getOrThrow()
            writeLog(DiagnosticJournal.wire(DiagEvent.GUARD, DiagKind.EDGE, "outcome" to "revoke"))
        } catch (failure: Exception) {
            writeLog(DiagnosticJournal.wire(DiagEvent.GUARD, DiagKind.EDGE, "outcome" to "recovery_failed"))
            throw failure
        }
        writeGuardPreference(false)
        guardEnabled = false
        refreshProtection()
    }

    private fun writeGuardPreference(enabled: Boolean) {
        val target = root.resolve("expert-guard-enabled")
        val temporary = root.resolve("expert-guard-enabled.tmp")
        Files.writeString(temporary, if (enabled) "enabled" else "disabled")
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun refreshProtection() {
        val expected = activeGuardPlan?.let { plan ->
            if (backend.identity == null) plan.copy(filters = plan.filters.filter { it.persistent }) else plan
        }
        val inspected = protection.inspect(expected)
        mutable.update { before ->
            before.copy(
                protection = before.protection.copy(
                    systemGuardEnforced = inspected.getOrNull()?.state == ProtectionState.ACTIVE,
                    explanation = inspected.getOrNull()?.let { report ->
                        report.description + "\n" + report.limitations.joinToString("\n")
                    }
                        ?: (
                            "Windows не подтвердила системные фильтры. Права администратора или восстановление могут понадобиться; " +
                                "защита при сбое не доказана."
                            ),
                )
            )
        }
    }

    fun importArchive(raw: String, replace: Boolean = false) {
        scope.launch {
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
                        repository.commitImported(plan) { updated ->
                            simple.commitWorkspaceInventoryIfUnchanged(beforeBundle, updated)
                        }
                        if (replace) {
                            templateForConfig.clear()
                            simple.sessionMarks.expertStopped()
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
                } catch (failure: kotlinx.serialization.SerializationException) {
                    showFailure("Импорт не завершён: проверь формат архива LerNET", null)
                } catch (failure: Exception) {
                    showFailure("Импорт не завершён", failure)
                }
            }
        }
    }

    fun exportArchive(target: Path) {
        scope.launch {
            mutex.withLock {
                try {
                    val raw = repository.export()
                    Files.writeString(target, raw)
                    externalError = null
                    mutable.update {
                        it.copy(
                            notice = "Рабочая область сохранена: ${target.fileName}",
                            error = projectedRuntimeError(runtime?.state?.value)
                        )
                    }
                } catch (failure: Exception) {
                    showFailure("Не удалось сохранить архив", failure)
                }
            }
        }
    }

    fun addExecutable(path: String) {
        scope.launch {
            val file = Path.of(path).toFile()
            if (!file.isFile || !file.extension.equals("exe", true)) {
                showFailure("Выбери существующий EXE", null)
                return@launch
            }
            val icon = WindowsProcessIdentity.resolveObservation(file.absolutePath)?.icon
            mutable.update {
                it.copy(
                    applications = (
                        it.applications +
                            ExpertApplication(file.nameWithoutExtension, file.absolutePath, false, false, icon)
                        )
                        .distinctBy { app -> app.executable.lowercase() }
                )
            }
        }
    }

    private fun refreshApplications() {
        scope.launch {
            val applications = WindowsAppCatalog.load().map { app ->
                ExpertApplication(
                    app.label, app.executable.absolutePath, app.installed, app.running,
                    WindowsProcessIdentity.resolveObservation(app.executable.absolutePath)?.icon
                )
            }
            mutable.update { it.copy(applications = applications) }
        }
    }

    /**
     * «Запускать при входе в систему»: brings back the Expert the user left on, as Android does after a reboot.
     * The workspace loads in the background, so the start waits for it (up to 30 s).
     */
    fun resumeAtSignIn() {
        dispatch(UiIntent.Start, null, atSignIn = true)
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

    private fun rememberAcknowledged(controller: ExpertRuntimeController) {
        val state = controller.state.value
        val ack = backend.assembled?.let { templateForConfig[it] } ?: return
        if (state.desiredEnabled && state.phase == ExpertSessionPhase.RUNNING && state.appliedRevision == ack.revision) {
            if (!simple.sessionMarks.expertWanted(ack)) {
                mutable.update { it.copy(notice = "Схема действует. Для автозапуска не удалось записать подтверждение в папку настроек LerNET.") }
            }
        }
    }

    private fun present(snapshot: ExpertRuntimeState) {
        val config = backend.assembled
        val policy = snapshot.appliedPolicy
        val protected = policy?.let {
            (listOf(it.device) + it.trees).flatMap { tree -> tree.nodes }
                .filter { node -> node.protected }.map { node -> node.id }.toSet()
        }.orEmpty()
        val paths = snapshot.inactiveNodeIds
        mutable.update { previous ->
            previous.copy(
                workspaceReady = true,
                workspaceError = null,
                saved = snapshot.saved, draft = snapshot.draft,
                applied = snapshot.appliedPolicy, appliedRevision = snapshot.appliedRevision,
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
                    val physical = config?.exits?.firstOrNull { it.key == exit.key }
                    ExpertExit(
                        id = exitId(exit.key),
                        name = previous.profiles.firstOrNull { it.id == exit.key.profileId }?.name ?: exit.key.profileId,
                        targetDescription = (
                            exit.key.folderId?.let { id ->
                                "Папка: ${previous.folders.firstOrNull { it.id == id }?.name ?: id}"
                            } ?: "Отдельный конфиг"
                            ) +
                            if (exit.key in snapshot.actualFolderSelections.values) " · выбран ядром" else "",
                        phase = exit.phase, profileId = exit.key.profileId, channelId = exit.key.channelId,
                        latencyMs = exit.latencyMs, activeFlows = exit.activeFlows, pendingFlows = exit.pendingFlows,
                        coldStart = physical?.lifecycle?.coldStart == true, reason = exit.reason,
                        lastCheck = exit.lastCheckMs?.let {
                            timeFormat.format(
                                Instant.ofEpochMilli(
                                    if (snapshot.capabilities.nativeHealthRecovery) it else it + epochOffsetMs
                                )
                            )
                        },
                        canWake = physical != null &&
                            exit.phase in setOf(ExitPhase.SLEEPING, ExitPhase.FAILED, ExitPhase.DEGRADED),
                        canSleep = physical != null &&
                            exit.activeFlows == 0 &&
                            exit.pendingFlows == 0 &&
                            exit.phase == ExitPhase.READY,
                        folderId = exit.key.folderId
                    )
                },
                connections = snapshot.connections.map { flow ->
                    ExpertConnection(
                        "${flow.identity?.instanceId.orEmpty()}:${flow.id}",
                        flow.application?.takeIf { it.isNotBlank() }?.let { path ->
                            WindowsProcessIdentity.resolveObservation(path)?.label ?: path
                        }
                            ?: "Владелец не определён ядром",
                        flow.destination, flow.protocol, flow.decision,
                        if (flow.nodeIds.isEmpty()) {
                            "Ядро не передало путь по узлам для этого соединения."
                        } else {
                            "Ядро сопоставило соединение с ${flow.nodeIds.size} узлами " +
                                "версии ${flow.policyRevision ?: "не определена"}."
                        },
                        flow.nodeIds, flow.exit?.let(::exitId), flow.uploadedBytes, flow.downloadedBytes, flow.active,
                        flow.policyRevision == policy?.revision && flow.nodeIds.any { it in protected },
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
                        inspection = flow.inspection,
                    )
                },
                connectionHistoryLimit = snapshot.connectionHistoryLimit,
                connectionHistoryTruncated = snapshot.connectionHistoryTruncated,
                connectionDroppedCount = snapshot.connectionDroppedCount.toLong(),
                directNetwork = snapshot.directNetwork,
                events = snapshot.reasons.map { event ->
                    ExpertEvent(
                        event.sequence.toString(), timeFormat.format(Instant.ofEpochMilli(epochOffsetMs + event.atMs)),
                        event.message, event.message, event.level.name != "INFO"
                    )
                },
                protection = previous.protection.copy(
                    exitFailureEnforced = snapshot.phase == ExpertSessionPhase.RUNNING && snapshot.appliedRevision != null,
                    dnsFollowsPolicy = config?.dnsSafetyErrors?.isEmpty() == true && snapshot.phase == ExpertSessionPhase.RUNNING,
                    ipv6Covered = config != null && snapshot.phase == ExpertSessionPhase.RUNNING
                ),
            )
        }
    }

    private fun exitKey(id: String) = runtime?.state?.value?.exits?.firstOrNull { exitId(it.key) == id }?.key
    private fun exitId(key: ExpertExitKey): String =
        listOf(key.profileId, key.folderId.orEmpty(), key.channelPath.joinToString("/")).joinToString("|")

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
        val message = if (failure == null) prefix else app.lernet.engine.text.UserText.withReason(prefix.trimEnd('.', ' '), failure)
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

    fun requestStart(): Long = desiredEpoch.incrementAndGet()

    fun requestStop() {
        desiredEpoch.incrementAndGet()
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
internal fun flushExpertJournal(journal: DiagnosticJournal, root: java.nio.file.Path, nowMs: Long) {
    journal.drain(nowMs).forEach { line -> appendExpertLine(journal, root, line) }
}

internal fun writeExpertJournal(journal: DiagnosticJournal, root: java.nio.file.Path, message: String, nowMs: Long) {
    val line = journal.incoming(message, nowMs) ?: return
    appendExpertLine(journal, root, line)
}

private fun appendExpertLine(journal: DiagnosticJournal, root: java.nio.file.Path, line: String) {
    try {
        val file = root.resolve("expert.log")
        if (java.nio.file.Files.exists(file) && java.nio.file.Files.size(file) > 5_000_000) {
            java.nio.file.Files.move(
                file, root.resolve("expert.log.1"), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        }
        java.nio.file.Files.writeString(
            file, line + "\n",
            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND,
        )
    } catch (failure: Exception) {
        journal.noteDrop()
        failure.javaClass
    }
}
