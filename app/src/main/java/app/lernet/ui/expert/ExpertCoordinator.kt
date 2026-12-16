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
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyTemplateEditor
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceRepository
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.expert.ExpertAndroidEngine
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertInventorySync
import app.lernet.engine.policy.ExpertPolicyPersistence
import app.lernet.engine.policy.ExpertRuntimeController
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertRuntimeTiming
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
            val previous = controller?.state?.value
            if (previous?.workspaceBusy == true) {
                reconcilePending = true
                return
            }
            val bundle = readLibrary()
            val update = ExpertInventorySync.plan(previous, adoptedInventory, bundle, automaticInventoryAllowed)
            val saved = workspace.open(bundle)
            backend.updateWorkspace(saved)
            if (controller == null) {
                installRuntime(saved, bundle)
                reconcilePending = false
            } else {
                reconcilePending = update.reconcile(controller, saved) == ExpertInventorySync.Result.DEFERRED
            }
            if (!reconcilePending) adoptedInventory = bundle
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
            // A parser failure may include the user's raw configuration.
            LerNetLog.e("LerNET.Expert", "workspace reconciliation failed (${error.javaClass.simpleName})")
            mutableState.update { it.copy(storageError = context.getString(R.string.expert_storage_error)) }
        }
    }

    private suspend fun readLibrary() = TransferCodec.decode(configurations.archives.export())

    private fun installRuntime(saved: PolicyWorkspace, bundle: TransferBundle) {
        val created = ExpertRuntimeController(
            initial = saved.saved,
            initialInventory = PolicyMigration.inventory(bundle),
            initialDraft = saved.draft,
            platform = RoutePlatform.ANDROID,
            backend = backend,
            persistence = ExpertPolicyPersistence { activeSaved, draft -> workspace.persist(activeSaved, draft) },
            scope = scope,
            onDiagnostic = { line -> LerNetLog.i("expert", line) },
            timing = ExpertRuntimeTiming(clockMs = SystemClock::elapsedRealtime),
        )
        runtime = created
        scope.launch { created.state.collect(::present) }
        restoreGate.runtimeReady()?.let(::restoreExpert)
    }

    private suspend fun present(snapshot: ExpertRuntimeState) {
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
            commitHandover()
        }
        if (reconcilePending && !snapshot.workspaceBusy) {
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

    private suspend fun commitHandover() = withContext(Dispatchers.IO) {
        try {
            SimpleServiceRestorer.clearForExpert()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LerNetLog.e("LerNET.Restore", "Simple handover journal write failed (${error.javaClass.simpleName})")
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
        val ui = state.value
        val source = backend.simpleOrigin()
        if (approval == null || ui.storageError != null || !approval.matches(ui.selectedTemplateId, ui.runtime, ui.inventory, source)) {
            return staleStart()
        }
        val ticket = restoreGate.approve(approval.request.epoch) ?: return staleStart()
        submit(ExpertIntent.Start, launch = ExpertLaunch(ticket, source, approval))
    }

    private fun restoreExpert(ticket: Long) {
        if (ticket != restoreGate.epoch) return
        val source = backend.simpleOrigin()
        if (!source.idle || ExpertVpnSession.isOwned) {
            finishStart(ticket)
            return
        }
        submit(ExpertIntent.Start, launch = ExpertLaunch(ticket, source, null))
    }

    private fun finishStart(ticket: Long) = restoreGate.finishStart(ticket, runtime?.state?.value?.phase == ExpertSessionPhase.RUNNING)

    fun dispatch(intent: ExpertIntent, visible: ExpertUiState? = null) {
        if (intent == ExpertIntent.Start) return staleStart()
        submit(intent, visible)
    }

    private fun submit(intent: ExpertIntent, visible: ExpertUiState? = null, launch: ExpertLaunch? = null) {
        val stopTicket = if (intent == ExpertIntent.Stop) restoreGate.stop() else null
        if (launch != null || stopTicket != null) backend.noteModeIntent()
        scope.launch(Dispatchers.IO) {
            try {
                // Stop must be able to interrupt a start that is still holding the workspace mutex.
                if (stopTicket != null) stopRuntime() else mutex.withLock { applyCommand(intent, visible, launch) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: StaleExpertSelection) {
                mutableMessages.emit(context.getString(R.string.expert_edit_conflict))
            } catch (error: IllegalArgumentException) {
                val conflict = intent.isEditorCommand()
                reportCommandFailure(error, if (conflict) R.string.expert_edit_conflict else R.string.expert_storage_error)
            } catch (error: Exception) {
                reportCommandFailure(error, R.string.expert_storage_error)
            } finally {
                launch?.let { finishStart(it.epoch) }
                stopTicket?.let(restoreGate::finishStop)
            }
        }
    }

    private suspend fun reportCommandFailure(error: Exception, message: Int) {
        LerNetLog.e("LerNET.Expert", "workspace action failed (${error.javaClass.simpleName})")
        mutableMessages.emit(context.getString(message))
    }

    private suspend fun stopRuntime() {
        LerNetLog.i(
            "LerNET.Expert",
            DiagnosticJournal.wire(DiagEvent.PROCESS_EXIT, DiagKind.EDGE, "outcome" to "user_stop", "stage" to "ui"),
        )
        val stopped = runCatching { runtime?.handle(ExpertIntent.Stop) }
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
    }

    private suspend fun applyCommand(intent: ExpertIntent, visible: ExpertUiState?, launch: ExpertLaunch?) {
        val template = launch?.approval?.request?.templateId ?: visible?.selectedTemplateId
        if (template != null && workspace.snapshot().selectedTemplateId != template) throw StaleExpertSelection()
        if (launch != null && !prepareStart(launch)) return

        val editor = workspace.snapshot()
        val expected = intent.expectedVersion(visible, editor)
        val restore = if (launch?.automatic == true) backend.restoreCandidate(editor) else null
        backend.updateWorkspace(restore ?: editor)
        val controller = runtime
        try {
            if (launch != null) {
                if (!current(launch)) return
                backend.authorizeStart(
                    launch.automatic, launch.source,
                    arm = { restoreGate.arm(launch.epoch) }, current = { launch.epoch == restoreGate.epoch }
                )
            }
            if (restore == null) controller?.handle(intent, expected) else controller?.restore(restore.saved)
        } finally {
            if (launch != null) backend.clearStartPermit()
            backend.updateWorkspace(workspace.snapshot())
        }
        recordResult(intent, restore, controller?.state?.value)
    }

    private fun recordResult(intent: ExpertIntent, restore: PolicyWorkspace?, after: ExpertRuntimeState?) {
        if (restore != null && after?.appliedPolicy == restore.saved) {
            mutableState.update { it.copy(appliedTemplateId = restore.selectedTemplateId) }
        }
        if (intent in setOf(ExpertIntent.Start, ExpertIntent.ApplySaved) && after?.runningSaved == true) {
            automaticInventoryAllowed = true
        }
    }

    private fun current(launch: ExpertLaunch) = launch.epoch == restoreGate.epoch && launch.source == backend.simpleOrigin()

    private suspend fun prepareStart(launch: ExpertLaunch): Boolean {
        if (!current(launch)) {
            if (!launch.automatic) staleStart()
            return false
        }
        val approval = launch.approval ?: return true
        val editor = workspace.snapshot()
        if (!launch.matches(editor, runtime?.state?.value) || editor.legacy != readLibrary() || !current(launch)) {
            staleStart()
            return false
        }
        val prepared = approval.handoverId?.let { id ->
            val target = PolicyTarget.Profile(id, routeScope = PolicyMigration.effectiveScope(editor.legacy, id))
            runtime?.prepareVpnHandover(approval.request.saved, target) == true
        } ?: true
        val valid = current(launch)
        if (!valid) staleStart()
        return prepared && valid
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
                if (current.workspaceBusy) {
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
                if (current.workspaceBusy) {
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
    ): String? = saveSetting(templateId, R.string.expert_health_save_error) { draft ->
        if (next.isValid() && (draft.health == expected || draft.health == next)) draft.copy(health = next) else null
    }

    suspend fun saveDnsSettings(
        templateId: String,
        expected: PolicyDnsSettings,
        next: PolicyDnsSettings,
    ): String? = saveSetting(templateId, R.string.expert_dns_save_error) { draft ->
        if (next.isValid() && (draft.dns == expected || draft.dns == next)) draft.copy(dns = next) else null
    }

    private suspend fun saveSetting(
        templateId: String,
        errorMessage: Int,
        update: (NetworkPolicy) -> NetworkPolicy?,
    ): String? = withContext(Dispatchers.IO) {
        try {
            awaitInitialized()
            mutex.withLock {
                if (templateId != workspace.snapshot().selectedTemplateId) return@withLock context.getString(R.string.expert_edit_conflict)
                val controller = requireNotNull(runtime)
                val current = controller.state.value
                if (current.workspaceBusy) return@withLock context.getString(R.string.expert_external_busy)
                val next = update(current.draft) ?: return@withLock context.getString(errorMessage)
                controller.handle(ExpertIntent.Edit(next))
                val durable = workspace.snapshot()
                backend.updateWorkspace(durable)
                if (durable.draft == next && controller.state.value.errors.isEmpty()) null else context.getString(errorMessage)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LerNetLog.e("LerNET.Expert", "settings save failed (${error.javaClass.simpleName})")
            context.getString(errorMessage)
        }
    }

    suspend fun saveExternalExit(request: ExternalExitRequest, expected: TransferProfile?): String? = withContext(Dispatchers.IO) {
        try {
            awaitInitialized()
            mutex.withLock {
                val session = requireNotNull(runtime).state.value
                if (session.workspaceBusy) {
                    return@withLock context.getString(R.string.expert_external_busy)
                }
                configurations.cassettes.saveExternalExit(request, expected)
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
                val current = configurations.archives.exportBundle()
                val raw = approval.encode(workspaceForExport(approval.offer, current))
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Document stream unavailable")
                stream.use { it.write(raw.toByteArray(Charsets.UTF_8)) }
                mutableMessages.emit(context.getString(R.string.expert_archive_written))
            } catch (error: CancellationException) {
                throw error
            } catch (error: StaleExport) {
                reportExportFailure(error, R.string.expert_archive_stale)
            } catch (error: Exception) {
                reportExportFailure(error, R.string.expert_storage_error)
            }
        }
    }

    private suspend fun reportExportFailure(error: Exception, message: Int) {
        LerNetLog.e("LerNET.Expert", "workspace export failed (${error.javaClass.simpleName})")
        mutableMessages.emit(context.getString(message))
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
        check(!session.state.value.workspaceBusy)
        val plan = workspace.previewImported(raw, replace)
        if (replace && (approval?.matches(state.value) != true || !approval.matches(plan.before))) throw ImportSourceChanged()
        val adopted = workspace.commitImported(plan) { bundle ->
            // The Room transaction verifies the same library used to allocate IDs before any deletion.
            runBlocking { configurations.archives.restoreExact(bundle, plan.before.legacy, replace) }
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
            configurations.cassettes.duplicate(profileId)
        }
    }

    suspend fun renameFolder(id: String, name: String) = withContext(Dispatchers.IO) {
        configurations.folders.rename(id, name)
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
