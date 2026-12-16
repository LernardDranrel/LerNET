package app.lernet.ui.importcfg

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.net.SourceProgress
import app.lernet.config.parse.FieldError
import app.lernet.config.parse.GuessedMode
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.parse.ImportReport
import app.lernet.config.parse.ImportResult
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.ImportFolderUnavailable
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.config.transfer.ArchiveReview
import app.lernet.engine.redact.LerNetLog
import app.lernet.settings.SettingsStore
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.ui.home.LibrarySource
import app.lernet.ui.nav.Dest
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

typealias ImportMode = GuessedMode

/** One set of actions per presentation. A delayed click cannot act on a different file or response. */
class ImportActions internal constructor() {
    val submit = ImportIntent.Submit()
    val cancelRead = ImportIntent.CancelRead()
    val discard = ImportIntent.DiscardResponse()
    val cancelArchive = ImportIntent.CancelArchive()
}

data class ImportUiState(
    val modeOverride: ImportMode? = null,
    val input: String = "",
    val displayName: String = "",
    val destinationId: String? = null,
    val errors: List<FieldError> = emptyList(),
    val reading: Boolean = false,
    val checking: Boolean = false,
    val concealed: Boolean = false,
    val busy: Boolean = false,
    val cancelDownload: ImportIntent.CancelDownload? = null,
    val savedCount: Int = 0,
    val firstSavedId: String? = null,
    val done: Boolean = false,
    val unusedParts: List<String> = emptyList(),
    val skipped: String? = null,
    val plan: ImportPlan? = null,
    val archiveReview: ArchiveReview? = null,
    val actions: ImportActions = ImportActions(),
) {
    val inspection get() = plan?.inspection
    val effectiveMode get() = modeOverride ?: plan?.guess?.mode
    val usesDestination get() = inspection?.remote != true && inspection?.archive != true
    val nameError get() = plan?.canName != false && displayName.any(Char::isISOControl)
    val canSubmit get() = !reading && !busy && !checking && !nameError && plan?.canSubmit == true
    override fun toString() = "ImportUiState(busy=$busy, done=$done, checking=$checking)"
}

sealed class ImportIntent {
    // Input may contain a private link, a document URI or a complete configuration.
    final override fun toString(): String = "ImportIntent(${javaClass.simpleName})"

    sealed class Edit : ImportIntent()
    data class SetMode(val mode: ImportMode?) : Edit()
    data class SetInput(val value: String, val conceal: Boolean = false) : Edit()
    data class SetDisplayName(val value: String) : Edit()
    data class SetDestination(val folderId: String?) : Edit()
    data class Read(val uri: Uri, val picture: Boolean) : ImportIntent()
    class CancelRead internal constructor() : ImportIntent()
    class CancelDownload internal constructor() : ImportIntent() {
        internal val progress = SourceProgress()
    }
    class Submit internal constructor() : ImportIntent()
    class DiscardResponse internal constructor() : ImportIntent()
    data class AcceptArchive(val review: ArchiveReview, val subscriptions: Boolean) : ImportIntent()
    class CancelArchive internal constructor() : ImportIntent()
}

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val coordinator: ImportCoordinator,
    private val repository: ConfigRepository,
    private val settingsStore: SettingsStore,
    private val subscriptions: SubscriptionAutoRefresh,
    private val expertCoordinator: ExpertCoordinator,
    private val saved: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    // Only the destination ID belongs in the back stack. Credentials and file handles stay in memory.
    private val _state = MutableStateFlow(ImportUiState(destinationId = saved[Dest.Import.FOLDER]))
    val state = _state.asStateFlow()
    private var classifyJob: Job? = null
    private var readJob: Job? = null
    private val writes get() = (context as LerNetApp).libraryWrites

    private inline fun change(reduce: (ImportUiState) -> ImportUiState) {
        _state.update { state -> reduce(state).copy(actions = ImportActions()) }
    }

    fun onIntent(intent: ImportIntent) {
        val current = _state.value
        if (current.busy && intent !== current.cancelDownload) return
        when (intent) {
            is ImportIntent.Edit -> editInput(current, intent)
            is ImportIntent.Read -> read(intent)
            is ImportIntent.CancelRead -> cancelRead(current, intent)
            is ImportIntent.CancelDownload -> cancelDownload(current, intent)
            is ImportIntent.Submit -> if (current.actions.submit === intent) submit()
            is ImportIntent.DiscardResponse -> discardResponse(current, intent)
            is ImportIntent.CancelArchive -> if (current.actions.cancelArchive === intent) {
                change { it.copy(archiveReview = null) }
            }
            is ImportIntent.AcceptArchive -> if (current.archiveReview === intent.review) submit(intent)
        }
    }

    private fun editInput(current: ImportUiState, intent: ImportIntent.Edit) {
        when (intent) {
            is ImportIntent.SetMode -> if (intent.mode != current.modeOverride) {
                onInput(current.input, current.concealed, intent.mode)
            }
            is ImportIntent.SetInput -> onInput(intent.value, intent.conceal, current.modeOverride)
            is ImportIntent.SetDisplayName -> change { it.copy(displayName = intent.value, done = false) }
            is ImportIntent.SetDestination -> {
                saved[Dest.Import.FOLDER] = intent.folderId
                change { it.copy(destinationId = intent.folderId, errors = it.errors.filterNot { e -> e.field == "folder" }) }
            }
        }
    }

    private fun cancelRead(current: ImportUiState, intent: ImportIntent.CancelRead) {
        if (!current.reading || current.actions.cancelRead !== intent) return
        readJob?.cancel()
        change { it.copy(reading = false) }
    }

    private fun cancelDownload(current: ImportUiState, intent: ImportIntent.CancelDownload) {
        if (current.cancelDownload !== intent) return
        val job = readJob
        readJob = null
        change { it.copy(busy = false, cancelDownload = null) }
        job?.cancel()
    }

    private fun discardResponse(current: ImportUiState, intent: ImportIntent.DiscardResponse) {
        if (current.actions.discard !== intent || current.reading || current.plan?.ready == null) return
        change { it.copy(plan = it.plan?.discardResponse(), errors = emptyList()) }
    }

    private fun read(request: ImportIntent.Read) {
        readJob?.cancel()
        change { it.copy(reading = true, done = false, errors = emptyList()) }
        readJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (request.picture) {
                    ImportSources.readQr(context.contentResolver, request.uri) { ensureActive() }
                } else {
                    ImportSources.readText(context.contentResolver, request.uri) { ensureActive() }
                }
            }
            ensureActive()
            readJob = null
            if (result is ImportSources.Result.Text) {
                onInput(result.value, true, null)
            } else {
                val error = requireNotNull(result.problem(request.picture))
                change { it.copy(reading = false, errors = listOf(FieldError("input", context.getString(error)))) }
            }
        }
    }

    private fun onInput(value: String, conceal: Boolean, mode: ImportMode?) {
        readJob?.cancel()
        classifyJob?.cancel()
        val check = value.isNotBlank()
        change {
            it.copy(
                input = value, modeOverride = mode, plan = null, archiveReview = null,
                errors = emptyList(), done = false, skipped = null, checking = check, reading = false, concealed = check && conceal
            )
        }
        if (!check) return
        classifyJob = viewModelScope.launch {
            delay(180)
            try {
                val plan = withContext(Dispatchers.Default) { ImportPlan.review(value, mode) }
                change { it.copy(plan = plan, checking = false, errors = plan?.errors.orEmpty()) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                LerNetLog.w("LerNet.Import", "classification failed: ${error.javaClass.simpleName}")
                change { it.copy(checking = false, errors = listOf(FieldError("input", "Не удалось проверить формат."))) }
            }
        }
    }

    private fun download(plan: ImportPlan) {
        val stop = ImportIntent.CancelDownload()
        val job = viewModelScope.launch(stop.progress, start = CoroutineStart.LAZY) {
            try {
                val response = subscriptions.download(plan)
                ensureActive()
                change { it.copy(plan = response, errors = response.errors) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                val reason = context.getString(R.string.import_download_failed)
                change { it.copy(errors = listOf(FieldError("input", reason))) }
            } finally {
                if (readJob === coroutineContext[Job]) {
                    readJob = null
                    change { it.copy(busy = false, cancelDownload = null) }
                }
            }
        }
        readJob = job
        change { it.copy(busy = true, cancelDownload = stop, errors = emptyList(), done = false, concealed = true) }
        job.start()
    }

    private fun submit(accept: ImportIntent.AcceptArchive? = null) {
        val current = _state.value
        if (!current.canSubmit || (current.archiveReview != null && accept == null)) return
        val plan = current.plan ?: return
        if (plan.needsDownload) return download(plan)
        change { it.copy(busy = true, errors = emptyList(), done = false, archiveReview = null) }
        viewModelScope.launch {
            try {
                when {
                    plan.inspection.archive -> {
                        if (accept == null) {
                            val review = withContext(Dispatchers.IO) { repository.archives.review(current.input.trim()) }
                            change { it.copy(archiveReview = review) }
                        } else {
                            val notice = withContext(Dispatchers.IO) {
                                writes.withLock {
                                    accept.review.importInto(repository, settingsStore, expertCoordinator, accept.subscriptions)
                                }
                            }
                            _state.value = ImportUiState(
                                destinationId = current.destinationId,
                                busy = true, done = true, savedCount = accept.review.profiles,
                                errors = listOfNotNull(notice?.let { FieldError("input", it) }),
                            )
                        }
                    }
                    else -> save(current, requireNotNull(plan.ready))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: SubscriptionChanged) {
                change {
                    it.copy(
                        plan = plan.discardResponse(),
                        errors = listOf(FieldError("subscription", "Список изменился. Загрузите его ещё раз для просмотра."))
                    )
                }
            } catch (error: SubscriptionInUse) {
                change { it.copy(errors = listOf(FieldError("subscription", error.message.orEmpty()))) }
            } catch (_: ImportFolderUnavailable) {
                change { it.copy(errors = listOf(FieldError("folder", "Папка недоступна. Выберите другую папку."))) }
            } catch (error: Exception) {
                LerNetLog.e("LerNet.Import", "import failed: ${error.javaClass.simpleName}")
                change {
                    it.copy(errors = listOf(FieldError("input", "Не удалось импортировать. Черновик сохранён на экране.")))
                }
            } finally {
                change { it.copy(busy = false) }
            }
        }
    }

    private suspend fun save(current: ImportUiState, result: ImportResult.Success) = withContext(Dispatchers.IO) {
        val remote = current.plan?.inspection?.remote == true
        val named = if (remote) result else coordinator.withDisplayName(result, current.displayName) as ImportResult.Success
        val destination = current.destinationId.takeUnless { remote }
        val preferences = settingsStore.settings.first()
        val before = LibrarySource(preferences)
        val installation = if (remote) subscriptions.install(requireNotNull(current.plan), preferences.defaultDnsPolicy) else null
        val ids = installation?.ids ?: writes.withLock {
            repository.importDrafts(named.drafts, preferences.defaultDnsPolicy, destinationId = destination)
        }
        // Never tell the user to retry an insertion already committed to Room.
        val selectionNotice = if (ids.isEmpty()) {
            null
        } else {
            try {
                val after = when {
                    before.folder != null -> repository.readLibrary().let { before.resolve(it.profiles, it.groups) }
                    before.profile == null || repository.getProfile(before.profile) == null ->
                        LibrarySource(ids.first(), destination)
                    else -> before
                }
                if (before != after) settingsStore.reconcileSelection(before.profile, before.folder, after.profile, after.folder)
                null
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                "Кассеты сохранены. Выберите источник на пульте."
            }
        }
        _state.value = ImportUiState(
            destinationId = current.destinationId, busy = true, savedCount = ids.size, done = true,
            firstSavedId = ids.firstOrNull(),
            unusedParts = named.unusedParts, skipped = ImportReport.skipped(result.skipped),
            errors = listOfNotNull(installation?.notice, selectionNotice).distinct().map { FieldError("input", it) },
        )
    }
}
