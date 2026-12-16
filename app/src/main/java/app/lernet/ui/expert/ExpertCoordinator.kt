package app.lernet.ui.expert

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import app.lernet.LerNetApp
import app.lernet.LibraryMonitor
import app.lernet.R
import app.lernet.config.model.FolderRemoval
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.ImportSourceChanged
import app.lernet.config.policy.PolicyInventoryChange
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.PolicyTemplateEditor
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceRepository
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.subscriptionAddresses
import app.lernet.engine.expert.ExpertAndroidEngine
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertPolicyPersistence
import app.lernet.engine.policy.ExpertRuntimeController
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.redact.LerNetLog
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyTarget
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.ui.controls.TemplateAction
import app.lernet.ui.isPickedDocument
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.SimpleServiceRestorer
import app.lernet.vpn.expert.AndroidExpertEnvironment
import app.lernet.vpn.expert.AndroidExpertEnvironmentState
import app.lernet.vpn.expert.ExpertNotificationFeed
import app.lernet.vpn.expert.ExpertServiceRestorer
import app.lernet.vpn.expert.ExpertVpnSession
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

data class ExpertUiState(
    val runtime: ExpertRuntimeState? = null,
    val inventory: TransferBundle? = null,
    val storageError: String? = null,
    val inventoryNotes: List<String> = emptyList(),
    val environment: AndroidExpertEnvironmentState? = null,
    val restoreWarning: String? = null,
    val selectedTemplateId: String = PolicyWorkspace.DEFAULT_TEMPLATE_ID,
    val templates: List<PolicyTemplateChoice> = listOf(
        PolicyTemplateChoice(PolicyWorkspace.DEFAULT_TEMPLATE_ID, PolicyWorkspace.DEFAULT_TEMPLATE_NAME)
    ),
    val appliedTemplateId: String? = null,
)

/** Capture only what is required for consent, without retaining connections or their byte previews. */
internal class ExpertExportOffer(visible: ExpertUiState) {
    private val id = visible.selectedTemplateId
    private val templates = visible.templates
    private val inventory = visible.inventory
    private val saved = visible.runtime?.saved
    private val draft = visible.runtime?.draft
    val contents = ArchiveContents(
        folder = null, folders = inventory?.groups.orEmpty().size, profiles = inventory?.profiles.orEmpty().size,
        subscriptions = inventory?.subscriptionAddresses().orEmpty().size,
        templates = templates.size.takeIf { inventory != null && saved != null && visible.storageError == null },
        rules = inventory?.rules.orEmpty().size
    )
    fun matches(state: ExpertUiState) = inventory != null &&
        saved != null &&
        state.storageError == null &&
        state.selectedTemplateId == id &&
        state.templates == templates &&
        state.inventory == inventory &&
        state.runtime?.let { it.saved == saved && it.draft == draft } == true
    fun matches(current: PolicyWorkspace) = current.selectedTemplateId == id &&
        current.templateChoices == templates &&
        current.legacy == inventory &&
        current.saved == saved &&
        current.draft == draft
}

internal class ExpertArchiveApproval(val offer: ExpertExportOffer, subscriptions: Boolean) {
    private val options = ArchiveOptions(templates = true, subscriptions = subscriptions)

    fun encode(current: PolicyWorkspace): String = options.encode(current.legacy, current)
}

private fun ExpertUiState.withTemplates(workspace: PolicyWorkspace, snapshot: ExpertRuntimeState?) = copy(
    selectedTemplateId = workspace.selectedTemplateId,
    templates = workspace.templateChoices,
    appliedTemplateId = when {
        snapshot?.appliedPolicy == null -> null
        snapshot.appliedPolicy == workspace.saved -> workspace.selectedTemplateId
        else -> appliedTemplateId
    },
)

/** Process-lifetime owner. Navigation never closes the Expert session or loses a durable draft. */
@Singleton
class ExpertCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val configurations: ConfigRepository,
    private val backend: ExpertAndroidEngine,
    private val scope: CoroutineScope,
    private val environment: AndroidExpertEnvironment,
    private val subscriptions: SubscriptionAutoRefresh,
    monitor: LibraryMonitor,
) {
    private val workspace = PolicyWorkspaceRepository(PolicyWorkspaceStore(context.filesDir.resolve("expert-workspace.json").toPath()))
    private val mutex = Mutex()

    @Volatile private var runtime: ExpertRuntimeController? = null
    private val restoreIssue = MutableStateFlow<String?>(null)
    private val restoreGate = ExpertRestoreGate.open(context) { cleared ->
        restoreIssue.value = if (cleared) null else context.getString(R.string.expert_resume_clear_failed)
        if (!cleared) LerNetLog.e("LerNET.Restore", "Expert restart preference could not be revoked")
    }

    @Volatile private var reconcilePending = false
    private var adoptedInventory: TransferBundle? = null
    private var automaticInventoryAllowed = true
    private val mutableState = MutableStateFlow(ExpertUiState())
    val state = mutableState.asStateFlow()
    internal val activeLibrary: ExpertRuntimeState? get() = runtime?.state?.value
    private val mutableMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = mutableMessages.asSharedFlow()

    init {
        ExpertServiceRestorer.register(
            isDesired = { restoreGate.wanted },
            restore = {
                if (!ExpertVpnSession.isOwned) {
                    restoreGate.requestRestore()?.let(::restoreExpert)
                }
            },
            revoke = { dispatch(ExpertIntent.Stop) },
        )
        scope.launch(Dispatchers.IO) {
            monitor.inventory.collect { inventory ->
                if (inventory.current != null) mutex.withLock { refreshInventory() }
            }
        }
        scope.launch {
            DefaultNetworkMonitor.changes.drop(1).collect {
                runtime?.state?.value?.let { snapshot ->
                    ExpertNotificationFeed.update(snapshot, DefaultNetworkMonitor.underlyingNetwork() != null)
                }
                runtime?.handle(ExpertIntent.NetworkChanged)
            }
        }
        scope.launch {
            combine(backend.restoreWarning, restoreIssue) { native, choice -> choice ?: native }
                .collect { warning -> mutableState.update { it.copy(restoreWarning = warning) } }
        }
    }

    private suspend fun refreshInventory() {
        try {
            val controller = runtime
            if (controller != null &&
                (
                    controller.state.value.applying ||
                        controller.state.value.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
                    )
            ) {
                reconcilePending = true
                return
            }
            val bundle = TransferCodec.decode(configurations.exportTransfer())
            val previousRuntime = runtime?.state?.value
            val publishAddition = automaticInventoryAllowed &&
                PolicyInventoryChange.isAddition(adoptedInventory, bundle) &&
                previousRuntime?.phase == ExpertSessionPhase.RUNNING &&
                !previousRuntime.applying &&
                !previousRuntime.hasDraftChanges &&
                previousRuntime.appliedRevision == previousRuntime.saved.revision &&
                previousRuntime.appliedPolicy == previousRuntime.saved
            val saved = workspace.open(bundle)
            backend.updateWorkspace(saved)
            if (controller == null) {
                val created = ExpertRuntimeController(
                    initial = saved.saved,
                    initialInventory = PolicyMigration.inventory(bundle),
                    initialDraft = saved.draft,
                    platform = RoutePlatform.ANDROID,
                    backend = backend,
                    persistence = ExpertPolicyPersistence { activeSaved, draft -> workspace.persist(activeSaved, draft) },
                    scope = scope,
                    clockMs = SystemClock::elapsedRealtime,
                    onDiagnostic = { line -> LerNetLog.i("expert", line) },
                )
                runtime = created
                adoptedInventory = bundle
                scope.launch {
                    created.state.collect { snapshot ->
                        val before = mutableState.value
                        val inspected = if (before.environment == null || before.runtime?.phase != snapshot.phase) {
                            environment.inspect()
                        } else {
                            before.environment
                        }
                        val appliedChanged = before.runtime?.appliedPolicy != snapshot.appliedPolicy
                        val durable = if (appliedChanged) workspace.snapshot() else null
                        mutableState.update {
                            val ui = if (durable != null) it.withTemplates(durable, snapshot) else it
                            ui.copy(runtime = snapshot, environment = inspected)
                        }
                        ExpertNotificationFeed.update(snapshot, DefaultNetworkMonitor.underlyingNetwork() != null)
                        if (snapshot.phase == ExpertSessionPhase.RUNNING && before.runtime?.phase != ExpertSessionPhase.RUNNING) {
                            // Commit handover only after ACK; a failed Expert start can still restore Simple.
                            withContext(Dispatchers.IO) {
                                runCatching { SimpleServiceRestorer.clearForExpert() }
                                    .onFailure { error ->
                                        if (error is CancellationException) throw error
                                        LerNetLog.e(
                                            "LerNET.Restore",
                                            "Simple handover journal write failed (${error.javaClass.simpleName})"
                                        )
                                        mutableState.update { it.copy(storageError = context.getString(R.string.expert_storage_error)) }
                                    }
                            }
                        }
                        if (reconcilePending &&
                            !snapshot.applying &&
                            snapshot.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
                        ) {
                            scope.launch(Dispatchers.IO) {
                                mutex.withLock {
                                    if (reconcilePending) {
                                        reconcilePending = false
                                        refreshInventory()
                                    }
                                }
                            }
                        }
                    }
                }
                restoreGate.runtimeReady()?.let(::restoreExpert)
            } else {
                if (controller.state.value.applying ||
                    controller.state.value.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
                ) {
                    reconcilePending = true
                } else {
                    controller.handle(ExpertIntent.WorkspaceChanged(saved.saved, saved.draft, PolicyMigration.inventory(bundle)))
                    reconcilePending = controller.state.value.saved != saved.saved || controller.state.value.draft != saved.draft
                    if (!reconcilePending) {
                        adoptedInventory = bundle
                        val current = controller.state.value
                        if (publishAddition &&
                            !current.hasDraftChanges &&
                            current.phase == ExpertSessionPhase.RUNNING &&
                            !current.applying
                        ) {
                            // Only inventory additions publish automatically; imported or unapplied user policies stay pending.
                            controller.handle(ExpertIntent.ApplySaved)
                        }
                    }
                }
            }
            val notes = workspace.lastNotes
            val inspected = environment.inspect()
            mutableState.update {
                it.withTemplates(saved, runtime?.state?.value).copy(
                    inventory = bundle, storageError = null, inventoryNotes = notes, environment = inspected,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error is SerializationException) {
                LerNetLog.e("LerNET.Expert", "workspace reconciliation failed (${error.javaClass.simpleName})")
            } else {
                LerNetLog.e("LerNET.Expert", "workspace reconciliation failed", error)
            }
            mutableState.update { it.copy(storageError = context.getString(R.string.expert_storage_error)) }
        }
    }

    private fun staleStart() {
        mutableMessages.tryEmit(context.getString(R.string.expert_start_changed))
    }

    internal fun captureStart(state: ExpertUiState): ExpertStartRequest? {
        val epoch = restoreGate.epoch
        return ExpertStartRequest.capture(state, backend.simpleOrigin(), epoch).also {
            if (it == null) staleStart()
        }
    }

    internal fun start(approval: ExpertStartRequest.Approval?) {
        if (approval == null) return staleStart()
        dispatch(ExpertIntent.Start, automaticTicket = null, approval = approval, templateId = approval.request.templateId)
    }

    fun dispatch(intent: ExpertIntent, visible: ExpertUiState? = null) =
        dispatch(intent, automaticTicket = null, templateId = visible?.selectedTemplateId, visible = visible)

    private fun restoreExpert(ticket: Long) = dispatch(ExpertIntent.Start, automaticTicket = ticket)

    private fun dispatch(
        intent: ExpertIntent,
        automaticTicket: Long?,
        approval: ExpertStartRequest.Approval? = null,
        templateId: String? = null,
        visible: ExpertUiState? = null,
    ) {
        val automaticStart = automaticTicket != null
        val origin = if (intent == ExpertIntent.Start) backend.simpleOrigin() else null
        val epoch = when {
            intent == ExpertIntent.Start && !automaticStart -> {
                val ui = state.value
                if (approval == null ||
                    ui.storageError != null ||
                    !approval.matches(ui.selectedTemplateId, ui.runtime, ui.inventory, requireNotNull(origin))
                ) {
                    return staleStart()
                }
                restoreGate.approve(approval.request.epoch) ?: return staleStart()
            }
            intent == ExpertIntent.Start -> {
                val ticket = requireNotNull(automaticTicket)
                if (ticket != restoreGate.epoch) return
                if (origin?.idle != true || ExpertVpnSession.isOwned) {
                    restoreGate.finishStart(ticket, runtime?.state?.value?.phase == ExpertSessionPhase.RUNNING)
                    return
                }
                ticket
            }
            intent == ExpertIntent.Stop -> restoreGate.stop()
            else -> restoreGate.epoch
        }
        if (intent == ExpertIntent.Start || intent == ExpertIntent.Stop) backend.noteModeIntent()
        scope.launch(Dispatchers.IO) {
            try {
                if (intent == ExpertIntent.Stop) {
                    LerNetLog.i(
                        "LerNET.Expert",
                        DiagnosticJournal.wire(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "user_stop", "stage" to "ui"),
                    )
                    val stopped = runCatching { runtime?.handle(intent) }
                    LerNetLog.i(
                        "LerNET.Expert",
                        DiagnosticJournal.wire(
                            DiagEvent.PROCESS_EXIT, DiagKind.EDGE,
                            "outcome" to "cleanup",
                            "code" to if (stopped.isSuccess) "ok" else "fail",
                            "stage" to "ui",
                        ),
                    )
                    stopped.getOrThrow()
                    return@launch
                }
                mutex.withLock {
                    if (templateId != null && workspace.snapshot().selectedTemplateId != templateId) {
                        mutableMessages.emit(context.getString(R.string.expert_edit_conflict))
                        return@launch
                    }
                    if (intent == ExpertIntent.Start) {
                        val source = requireNotNull(origin)
                        if (epoch != restoreGate.epoch || source != backend.simpleOrigin()) {
                            if (!automaticStart) staleStart()
                            return@launch
                        }
                        if (approval != null) {
                            val before = workspace.snapshot()
                            val current = runtime?.state?.value
                            if (current == null ||
                                !approval.matches(before.selectedTemplateId, current, before.legacy, source) ||
                                before.saved != current.saved ||
                                before.draft != current.draft ||
                                before.legacy != TransferCodec.decode(configurations.exportTransfer()) ||
                                source != backend.simpleOrigin() ||
                                epoch != restoreGate.epoch
                            ) {
                                staleStart()
                                return@launch
                            }
                            approval.handoverId?.let { profileId ->
                                val target = PolicyTarget.Profile(
                                    profileId, routeScope = PolicyMigration.effectiveScope(before.legacy, profileId)
                                )
                                if (runtime?.prepareVpnHandover(approval.request.saved, target) != true) return@launch
                            }
                        }
                        if (epoch != restoreGate.epoch || source != backend.simpleOrigin()) {
                            if (!automaticStart) staleStart()
                            return@launch
                        }
                    }
                    val editor = workspace.snapshot()
                    val expected = when (intent) {
                        ExpertIntent.ClearConnectionHistory, is ExpertIntent.WakeExit, is ExpertIntent.SleepExit ->
                            visible?.runtime?.editorVersion ?: throw IllegalArgumentException("Expert session is no longer visible")
                        ExpertIntent.DiscardDraft, ExpertIntent.SaveDraft, ExpertIntent.RestoreAppliedToDraft,
                        ExpertIntent.ApplySaved, is ExpertIntent.UpdateLayout -> {
                            if (intent is ExpertIntent.UpdateLayout && !intent.clear) {
                                null
                            } else {
                                if (visible?.runtime == null ||
                                    visible.inventory != editor.legacy ||
                                    visible.templates != editor.templateChoices
                                ) {
                                    mutableMessages.emit(context.getString(R.string.expert_edit_conflict))
                                    return@launch
                                }
                                visible.runtime.editorVersion
                            }
                        }
                        else -> null
                    }
                    val restore = if (automaticStart && intent == ExpertIntent.Start) backend.restoreCandidate(editor) else null
                    backend.updateWorkspace(restore ?: editor)
                    val controller = runtime
                    try {
                        if (intent == ExpertIntent.Start) {
                            if (epoch != restoreGate.epoch) return@launch
                            backend.authorizeStart(
                                automaticStart, requireNotNull(origin),
                                arm = { restoreGate.arm(epoch) }, current = { epoch == restoreGate.epoch }
                            )
                        }
                        if (restore == null) controller?.handle(intent, expected) else controller?.restore(restore.saved)
                    } finally {
                        if (intent == ExpertIntent.Start) backend.clearStartPermit()
                        backend.updateWorkspace(workspace.snapshot())
                    }
                    if (restore != null && controller?.state?.value?.appliedPolicy == restore.saved) {
                        mutableState.update { it.copy(appliedTemplateId = restore.selectedTemplateId) }
                    }
                    val current = controller?.state?.value
                    if (intent in setOf(ExpertIntent.Start, ExpertIntent.ApplySaved) &&
                        current?.phase == ExpertSessionPhase.RUNNING &&
                        current.appliedPolicy == current.saved &&
                        current.appliedRevision == current.saved.revision
                    ) {
                        automaticInventoryAllowed = true
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LerNetLog.e("LerNET.Expert", "workspace action failed", error)
                mutableMessages.emit(
                    context.getString(
                        if (error is IllegalArgumentException &&
                            (
                                intent is ExpertIntent.EditChecked ||
                                    intent in setOf(
                                        ExpertIntent.SaveDraft, ExpertIntent.DiscardDraft,
                                        ExpertIntent.RestoreAppliedToDraft, ExpertIntent.ApplySaved, ExpertIntent.ClearConnectionHistory
                                    )
                                )
                        ) {
                            R.string.expert_edit_conflict
                        } else {
                            R.string.expert_storage_error
                        }
                    )
                )
            } finally {
                if (intent == ExpertIntent.Start) {
                    restoreGate.finishStart(epoch, runtime?.state?.value?.phase == ExpertSessionPhase.RUNNING)
                }
                if (intent == ExpertIntent.Stop) restoreGate.finishStop(epoch)
            }
        }
    }

    fun noteSimpleModeIntent() {
        restoreGate.simpleIntent(expertRunning = runtime?.state?.value?.phase == ExpertSessionPhase.RUNNING)
        backend.noteModeIntent()
    }

    suspend fun changeTemplate(visible: ExpertUiState, action: TemplateAction): String? = withContext(Dispatchers.IO) {
        try {
            awaitInitialized()
            mutex.withLock {
                val controller = requireNotNull(runtime)
                val current = controller.state.value
                if (current.applying || current.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                    return@withLock context.getString(R.string.expert_external_busy)
                }
                if (current.draftPersistenceError != null) return@withLock context.getString(R.string.expert_storage_error)
                withContext(NonCancellable) {
                    val before = workspace.snapshot()
                    val shown = requireNotNull(visible.runtime)
                    val expected = PolicyTemplateEditor(
                        visible.selectedTemplateId, visible.templates, shown.saved, shown.draft,
                    )
                    require(current.saved == before.saved && current.draft == before.draft && visible.inventory == before.legacy) {
                        context.getString(R.string.expert_edit_conflict)
                    }
                    val applied = mutableState.value.withTemplates(before, current).appliedTemplateId
                    val next = when (action) {
                        is TemplateAction.Select -> workspace.selectTemplate(action.id, expected)
                        is TemplateAction.Create -> workspace.createTemplate(action.name, expected)
                        is TemplateAction.Rename -> workspace.renameTemplate(action.id, action.name, expected)
                        is TemplateAction.Delete -> {
                            require(action.id != applied) { "Этот шаблон управляет сетью." }
                            workspace.deleteTemplate(action.id, expected)
                        }
                    }
                    if (next.selectedTemplateId != before.selectedTemplateId) {
                        automaticInventoryAllowed = false
                        controller.handle(ExpertIntent.WorkspaceChanged(next.saved, next.draft, PolicyMigration.inventory(next.legacy)))
                        backend.updateWorkspace(next)
                    }
                    mutableState.update { it.copy(appliedTemplateId = applied).withTemplates(next, controller.state.value) }
                }
                null
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: IllegalArgumentException) {
            error.message ?: context.getString(R.string.expert_edit_conflict)
        } catch (error: Exception) {
            LerNetLog.e("LerNET.Expert", "Template update failed (${error.javaClass.simpleName})")
            context.getString(R.string.expert_storage_error)
        }
    }

    suspend fun saveDraft(templateId: String, expected: NetworkPolicy, next: NetworkPolicy): String? = withContext(Dispatchers.IO) {
        try {
            awaitInitialized()
            mutex.withLock {
                val controller = requireNotNull(runtime)
                val current = controller.state.value
                if (templateId != workspace.snapshot().selectedTemplateId) return@withLock context.getString(R.string.expert_edit_conflict)
                if (current.applying || current.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                    return@withLock context.getString(R.string.expert_external_busy)
                }
                controller.handle(ExpertIntent.EditChecked(expected, next))
                val durable = workspace.snapshot()
                backend.updateWorkspace(durable)
                if (controller.state.value.draftPersistenceError != null || durable.draft != controller.state.value.draft) {
                    context.getString(R.string.expert_storage_error)
                } else {
                    null
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IllegalArgumentException) {
            context.getString(R.string.expert_edit_conflict)
        } catch (error: Exception) {
            LerNetLog.e("LerNET.Expert", "draft save failed (${error.javaClass.simpleName})")
            context.getString(R.string.expert_storage_error)
        }
    }

    suspend fun saveHealthSettings(
        templateId: String,
        expected: PolicyHealthSettings,
        next: PolicyHealthSettings,
    ): String? = withContext(Dispatchers.IO) {
        try {
            awaitInitialized()
            mutex.withLock {
                if (templateId != workspace.snapshot().selectedTemplateId) return@withLock context.getString(R.string.expert_edit_conflict)
                val controller = requireNotNull(runtime)
                val current = controller.state.value
                if (current.applying || current.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                    return@withLock context.getString(R.string.expert_external_busy)
                }
                if (!next.isValid() || (current.draft.health != expected && current.draft.health != next)) {
                    return@withLock context.getString(R.string.expert_health_save_error)
                }
                controller.handle(ExpertIntent.Edit(current.draft.copy(health = next)))
                val durable = workspace.snapshot()
                backend.updateWorkspace(durable)
                if (durable.draft.health == next && controller.state.value.errors.isEmpty()) {
                    null
                } else {
                    context.getString(R.string.expert_health_save_error)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            LerNetLog.e("LerNET.Expert", "health settings save failed (${error.javaClass.simpleName})")
            context.getString(R.string.expert_health_save_error)
        }
    }

    suspend fun saveDnsSettings(
        templateId: String,
        expected: PolicyDnsSettings,
        next: PolicyDnsSettings,
    ): String? = withContext(Dispatchers.IO) {
        try {
            awaitInitialized()
            mutex.withLock {
                if (templateId != workspace.snapshot().selectedTemplateId) return@withLock context.getString(R.string.expert_edit_conflict)
                val controller = requireNotNull(runtime)
                val current = controller.state.value
                if (current.applying || current.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                    return@withLock context.getString(R.string.expert_external_busy)
                }
                if (!next.isValid() || (current.draft.dns != expected && current.draft.dns != next)) {
                    return@withLock context.getString(R.string.expert_dns_save_error)
                }
                controller.handle(ExpertIntent.Edit(current.draft.copy(dns = next)))
                val durable = workspace.snapshot()
                backend.updateWorkspace(durable)
                if (durable.draft.dns == next && controller.state.value.errors.isEmpty()) {
                    null
                } else {
                    context.getString(R.string.expert_dns_save_error)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            LerNetLog.e("LerNET.Expert", "DNS settings save failed (${error.javaClass.simpleName})")
            context.getString(R.string.expert_dns_save_error)
        }
    }

    suspend fun saveExternalExit(request: ExternalExitRequest, expected: TransferProfile?): String? = withContext(Dispatchers.IO) {
        try {
            awaitInitialized()
            mutex.withLock {
                val session = requireNotNull(runtime).state.value
                if (session.applying || session.phase in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                    return@withLock context.getString(R.string.expert_external_busy)
                }
                configurations.saveExternalExit(request, expected)
                refreshInventory()
                null
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Exceptions may include profile JSON; disclose only a safe failure message.
            LerNetLog.e("LerNET.Expert", "external exit save failed (${error.javaClass.simpleName})")
            context.getString(R.string.expert_external_save_error)
        }
    }

    internal fun export(uri: Uri, approval: ExpertArchiveApproval?) {
        scope.launch(Dispatchers.IO) {
            try {
                if (approval == null || !approval.offer.matches(state.value)) {
                    mutableMessages.emit(context.getString(R.string.expert_archive_stale))
                    return@launch
                }
                require(uri.isPickedDocument())
                val current = configurations.exportBundle()
                val raw = approval.encode(workspaceForExport(approval.offer, current))
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Document stream unavailable")
                stream.use { it.write(raw.toByteArray(Charsets.UTF_8)) }
                mutableMessages.emit(context.getString(R.string.expert_archive_written))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LerNetLog.e("LerNET.Expert", "workspace export failed (${error.javaClass.simpleName})")
                mutableMessages.emit(
                    context.getString(if (error is StaleExport) R.string.expert_archive_stale else R.string.expert_storage_error)
                )
            }
        }
    }

    private class StaleExport : IllegalStateException(ArchiveOptions.CHANGED)

    /** Match the approved templates and the exact Room snapshot before a SAF provider gets write access. */
    internal suspend fun workspaceForExport(approval: ExpertExportOffer, library: TransferBundle): PolicyWorkspace =
        withContext(Dispatchers.IO) {
            awaitInitialized()
            mutex.withLock {
                refreshInventory()
                check(mutableState.value.storageError == null) { context.getString(R.string.expert_storage_error) }
                val saved = workspace.snapshot()
                if (!approval.matches(saved) || saved.legacy.withSelection(null, null) != library.withSelection(null, null)) {
                    throw StaleExport()
                }
                saved.copy(legacy = library)
            }
        }

    private suspend fun awaitInitialized() {
        val ready = state.first { it.runtime != null && it.inventory != null || it.storageError != null }
        check(ready.storageError == null) { context.getString(R.string.expert_storage_error) }
    }

    fun refreshEnvironment(): AndroidExpertEnvironmentState = environment.inspect().also {
        val inspected = it
        mutableState.update { state -> state.copy(environment = inspected) }
    }

    /** Only the first import or an explicit replacement may choose the active cassette. */
    internal class ImportedWorkspace(val library: TransferBundle, val selectSource: Boolean)

    internal suspend fun importArchive(raw: String, replace: Boolean, approval: ExpertExportOffer?) = withContext(Dispatchers.IO) {
        awaitInitialized()
        mutex.withLock { commitImport(raw, replace, approval) }
    }

    private suspend fun commitImport(raw: String, replace: Boolean, approval: ExpertExportOffer?): ImportedWorkspace {
        val session = requireNotNull(runtime)
        check(
            !session.state.value.applying &&
                session.state.value.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
        )
        val plan = workspace.previewImported(raw, replace)
        if (replace && (approval?.matches(state.value) != true || !approval.matches(plan.before))) throw ImportSourceChanged()
        val adopted = workspace.commitImported(plan) { bundle ->
            // The Room transaction verifies the same library used to allocate IDs before any deletion.
            runBlocking { configurations.restoreTransferExact(bundle, plan.before.legacy, replace) }
        }
        automaticInventoryAllowed = false
        backend.updateWorkspace(adopted)
        session.handle(ExpertIntent.WorkspaceChanged(adopted.saved, adopted.draft, PolicyMigration.inventory(adopted.legacy)))
        adoptedInventory = adopted.legacy
        mutableState.update { old ->
            // Replaced archives can reuse the ID of a different, still-running local template.
            val ui = if (replace) old.copy(appliedTemplateId = null) else old
            ui.withTemplates(adopted, session.state.value).copy(
                inventory = adopted.legacy, inventoryNotes = emptyList(), storageError = null,
            )
        }
        LerNetLog.i(
            "LerNET.Expert",
            DiagnosticJournal.wire(
                DiagEvent.IMPORT_RESULT,
                DiagKind.EDGE,
                "outcome" to "ok",
                "code" to adopted.legacy.profiles.size.toString(),
            ),
        )
        return ImportedWorkspace(adopted.legacy, replace || plan.before.legacy.profiles.isEmpty())
    }

    suspend fun copyProfile(profileId: String) = withContext(Dispatchers.IO) {
        (context as LerNetApp).libraryWrites.withLock {
            configurations.duplicateProfile(profileId)
        }
    }

    suspend fun renameFolder(id: String, name: String) = withContext(Dispatchers.IO) {
        configurations.renameGroup(id, name)
    }

    suspend fun deleteFolder(target: FolderRemoval): String? = withContext(Dispatchers.IO) {
        (context as LerNetApp).libraryWrites.withLock {
            if (target.id in activeLibrary?.mountedFolders.orEmpty()) {
                return@withLock context.getString(
                    R.string.library_subscription_active
                )
            }
            val result = subscriptions.removeLocked(target)
            if (result.removed) {
                result.message?.let(mutableMessages::tryEmit)
                null
            } else {
                result.message
            }
        }
    }

    suspend fun refreshSubscription(url: String): String = subscriptions.refresh(url)
}
