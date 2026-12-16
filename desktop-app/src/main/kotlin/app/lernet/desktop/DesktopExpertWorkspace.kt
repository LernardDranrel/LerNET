package app.lernet.desktop

import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ImportSourceChanged
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyTemplateEditor
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceRepository
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferProfile
import app.lernet.desktop.expert.ExpertEditReceipt
import app.lernet.desktop.expert.ExpertIntent as UiIntent
import app.lernet.desktop.expert.ExpertInterface
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.expert.description
import app.lernet.engine.policy.ExpertIntent as RuntimeIntent
import app.lernet.engine.policy.ExpertInventorySync
import app.lernet.engine.policy.ExpertPolicyPersistence
import app.lernet.engine.policy.ExpertRuntimeController
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertRuntimeTiming
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.ExpertWorkspaceGate
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.text.UserText
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.controls.TemplateAction
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/** Serializes changes to the saved policies and the library. Stop never waits on [mutex]. */
internal class DesktopExpertWorkspace(
    private val simple: DesktopController,
    private val scope: CoroutineScope,
    private val mutex: Mutex,
    private val mutable: MutableStateFlow<ExpertUiState>,
    private val repository: PolicyWorkspaceRepository,
    private val backend: WindowsExpertBackend,
    private val templateForConfig: MutableMap<PolicyAssembledConfig, DesktopExpertAck>,
    private val rememberAcknowledged: (ExpertRuntimeController) -> Unit,
    private val writeLog: (String) -> Unit,
) {
    @Volatile var runtime: ExpertRuntimeController? = null
        private set

    @Volatile var externalError: String? = null

    @Volatile private var deferredInventory = false

    @Volatile private var automaticInventoryAllowed = true
    private var adoptedInventory: TransferBundle? = null

    fun acknowledge(state: ExpertRuntimeState) {
        if (state.runningSaved) automaticInventoryAllowed = true
    }

    private fun readLibrary() = TransferCodec.decode(DesktopTransfer.export(simple.state.value.saved))

    suspend fun refreshInventory(allowLiveApply: Boolean = true) {
        try {
            val current = runtime
            val previous = current?.state?.value
            if (previous?.workspaceBusy == true) {
                deferredInventory = true
                return
            }
            val bundle = readLibrary()
            val update = ExpertInventorySync.plan(previous, adoptedInventory, bundle, allowLiveApply && automaticInventoryAllowed)
            val workspace = repository.open(bundle)
            if (current == null) {
                installRuntime(workspace, bundle)
                deferredInventory = false
            } else {
                val result = update.reconcile(current, workspace)
                deferredInventory = result == ExpertInventorySync.Result.DEFERRED
                if (result == ExpertInventorySync.Result.APPLY_REQUESTED) rememberAcknowledged(current)
            }
            if (deferredInventory) return
            val changed = adoptedInventory != bundle
            adoptedInventory = bundle
            mutable.update { it.withInventory(workspace, changed) }
        } catch (cancelled: CancellationException) {
            throw cancelled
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

    private fun installRuntime(workspace: PolicyWorkspace, bundle: TransferBundle) {
        val created = ExpertRuntimeController(
            workspace.saved,
            PolicyMigration.inventory(bundle),
            RoutePlatform.WINDOWS,
            backend,
            ExpertPolicyPersistence { saved, draft ->
                repository.persist(saved, draft)
                Unit
            },
            scope,
            initialDraft = workspace.draft,
            onDiagnostic = writeLog,
            timing = ExpertRuntimeTiming(clockMs = { System.nanoTime() / 1_000_000 }),
        )
        runtime = created
        scope.launch {
            created.state.collect { snapshot ->
                val config = backend.assembled
                val projection = DesktopExpertProjection(snapshot, config, config?.let { templateForConfig[it] }, externalError)
                mutable.update(projection::present)
                if (deferredInventory && !snapshot.workspaceBusy) retryDeferredInventory()
            }
        }
    }

    private suspend fun retryDeferredInventory() = mutex.withLock {
        if (deferredInventory) {
            deferredInventory = false
            refreshInventory()
        }
    }

    /**
     * Waits for the workspace runtime (up to 30 s), forcing one [refreshInventory] if still null.
     * Report the original error when the first load failed.
     */
    suspend fun ensureRuntime(): ExpertRuntimeController {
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

    fun showFailure(prefix: String, failure: Throwable?) {
        val message = if (failure == null) prefix else UserText.withReason(prefix.trimEnd('.', ' '), failure)
        externalError = message
        mutable.update { it.copy(error = message) }
        writeLog(message)
    }

    private fun requireEditable(visible: ExpertUiState, snapshot: ExpertRuntimeState, before: PolicyWorkspace) {
        check(visible.workspaceReady && visible.inventoryRevision == mutable.value.inventoryRevision) {
            "Состав библиотеки изменился. Проверьте шаблоны и повторите действие."
        }
        check(!snapshot.workspaceBusy) {
            "Дождись завершения операции с туннелем."
        }
        check(snapshot.draftPersistenceError == null && snapshot.draft == before.draft && snapshot.saved == before.saved) {
            "Сначала сохрани изменения текущей схемы."
        }
    }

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
                    requireEditable(visible, snapshot, before)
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
                            automaticInventoryAllowed = false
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

    fun requireSameTemplate(expectedTemplate: String) = check(repository.snapshot().selectedTemplateId == expectedTemplate) {
        "Шаблон изменился. Повтори действие в открытой схеме."
    }

    suspend fun edit(action: UiIntent.Editor, visible: ExpertUiState, controller: ExpertRuntimeController) = mutex.withLock {
        requireSameTemplate(visible.selectedTemplateId)
        when (action) {
            is UiIntent.SelectScope -> mutable.update { it.copy(selectedScope = action.scope) }
            is UiIntent.EditPolicy -> writeDraft(action, controller, visible.selectedTemplateId)
            is UiIntent.UpdateLayout -> {
                val change = RuntimeIntent.UpdateLayout(action.scope, action.points, action.clear)
                if (change.clear) updateScheme(controller, change, visible) else controller.handle(change)
            }
            UiIntent.SaveDraft -> updateScheme(controller, RuntimeIntent.SaveDraft, visible)
            UiIntent.DiscardDraft -> updateScheme(controller, RuntimeIntent.DiscardDraft, visible)
            UiIntent.RestoreAppliedToDraft -> updateScheme(controller, RuntimeIntent.RestoreAppliedToDraft, visible)
            UiIntent.ApplySaved -> updateScheme(controller, RuntimeIntent.ApplySaved, visible)
        }
    }

    private suspend fun updateScheme(controller: ExpertRuntimeController, action: RuntimeIntent, visible: ExpertUiState) {
        val current = repository.snapshot()
        check(
            visible.templateChoices == current.templateChoices &&
                visible.inventoryRevision == mutable.value.inventoryRevision &&
                visible.workspaceReady &&
                current.selectedTemplateId in current.templateChoices.map { it.id } &&
                readLibrary() == current.legacy
        ) {
            "Список конфигов или шаблонов изменился. Проверьте схему ещё раз."
        }
        controller.handle(action, visible.editorVersion)
        if (action == RuntimeIntent.ApplySaved) {
            rememberAcknowledged(controller)
            acknowledge(controller.state.value)
        }
    }

    private suspend fun writeDraft(intent: UiIntent.EditPolicy, controller: ExpertRuntimeController, expectedTemplate: String) {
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

    fun completeEdit(requestId: String?, failure: String?) {
        if (requestId == null) return
        mutable.update { it.copy(editReceipt = ExpertEditReceipt(requestId, failure)) }
    }

    fun beginExternalSave(intent: UiIntent.SaveExternalExit): Boolean {
        while (true) {
            val current = mutable.value
            if (current.externalSavePending != null || current.externalSaveAck == intent.requestId) return false
            val writing = current.copy(
                externalSavePending = intent.requestId, externalSaveError = null, externalSaveErrorRequestId = null,
            )
            if (mutable.compareAndSet(current, writing)) return true
        }
    }

    private fun editableProfile(intent: UiIntent.SaveExternalExit, beforeBundle: TransferBundle): TransferProfile? {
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
        return existing
    }

    private fun checkBinding(intent: UiIntent.SaveExternalExit, existing: TransferProfile?) {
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
    }

    private fun commitProfile(beforeBundle: TransferBundle, afterBundle: TransferBundle) {
        synchronized(simple.shelf) {
            check(readLibrary() == beforeBundle) {
                "Список конфигов изменился. Повтори сохранение после обновления."
            }
            check(repository.snapshot().legacy == beforeBundle) {
                "Рабочая область не обновилась. Обнови список перед сохранением."
            }
            val plan = repository.previewInventory(afterBundle)
            repository.commitImported(plan) { updated -> simple.shelf.commitWorkspaceInventoryIfUnchanged(beforeBundle, updated) }
        }
    }

    suspend fun saveExternalExit(intent: UiIntent.SaveExternalExit) = mutex.withLock {
        if (mutable.value.externalSaveAck == intent.requestId) {
            mutable.update { it.copy(externalSavePending = null) }
            return@withLock
        }
        // Already holding mutex — do not call ensureRuntime() (its refreshOnce takes the same mutex).
        if (runtime == null) refreshInventory(allowLiveApply = false)
        val active = requireNotNull(runtime) {
            mutable.value.workspaceError ?: "Рабочая область не загрузилась. Нажми «Повторить»."
        }
        check(!active.state.value.workspaceBusy) {
            "Дождись завершения переключения или применения схемы"
        }
        refreshInventory(allowLiveApply = false)
        val beforeBundle = readLibrary()
        val existing = editableProfile(intent, beforeBundle)
        checkBinding(intent, existing)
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
        commitProfile(beforeBundle, afterBundle)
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

    fun refreshInterfaces() {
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

    internal fun importerFor(approval: DesktopArchiveOffer?): WorkspaceImport = { raw, replace ->
        importArchive(raw, replace, approval)
    }

    private fun commitArchive(raw: String, replace: Boolean, approval: DesktopArchiveOffer?) {
        synchronized(simple.shelf) {
            val beforeBundle = readLibrary()
            check(repository.snapshot().legacy == beforeBundle) {
                "Список конфигов изменился. Обнови его перед импортом."
            }
            val plan = repository.previewImported(raw, replace)
            if (replace) {
                if (approval?.acceptsReplacement(simple.state.value.saved, mutable.value, plan.before) != true) {
                    throw ImportSourceChanged()
                }
                simple.sessionMarks.invalidateRestores()
            }
            repository.commitImported(plan) { updated ->
                simple.shelf.commitWorkspaceInventoryIfUnchanged(beforeBundle, updated)
            }
            if (replace) {
                templateForConfig.clear()
                mutable.update { it.copy(appliedTemplateId = null) }
            }
        }
    }

    private suspend fun importArchive(raw: String, replace: Boolean, approval: DesktopArchiveOffer?) {
        mutex.withLock {
            try {
                check(runtime?.state?.value?.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)) {
                    "Дождись завершения переключения"
                }
                check(runtime?.state?.value?.applying != true) { "Дождись завершения применения схемы" }
                refreshInventory(allowLiveApply = false)
                commitArchive(raw, replace, approval)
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
}
