package app.lernet.ui.config

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.config.model.DnsPolicy
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.EditorConflictException
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.config.subscription.SubscriptionSchedule
import app.lernet.engine.ConnectionController
import app.lernet.engine.RunMode
import app.lernet.engine.compile.ConfigPreview
import app.lernet.engine.compile.ConfigPreviewContext
import app.lernet.engine.compile.ConfigTruth
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.EditorPathReview
import app.lernet.engine.compile.PreparedProfile
import app.lernet.engine.compile.ProfileConflict
import app.lernet.engine.compile.ProfileDns
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.compile.ProfileEditSource
import app.lernet.engine.compile.ProfileOutbounds
import app.lernet.engine.compile.ProfilePart
import app.lernet.engine.compile.ProfileSelection
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.toRuleNode
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleNode
import app.lernet.settings.SettingsStore
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.ui.nav.PROFILE_ID_ARGUMENT
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class ConfigEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ConfigRepository,
    private val settingsStore: SettingsStore,
    private val controller: ConnectionController,
    private val subscriptions: SubscriptionAutoRefresh,
) : ViewModel() {
    private val profileId: String = checkNotNull(savedStateHandle[PROFILE_ID_ARGUMENT])
    private val _state = MutableStateFlow(ConfigEditorUiState())
    val state: StateFlow<ConfigEditorUiState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<ConfigEditorEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<ConfigEditorEvent> = _events.asSharedFlow()
    private var baseline: ConfigEditorBaseline? = null
    private var reviewedLibrary: ConfigEditorBaseline? = null
    private var previewJob: Job? = null
    private var reloadJob: Job? = null

    init {
        reload()
    }

    fun onIntent(intent: ConfigEditorIntent) {
        if (_state.value.pathReview != null && intent !is ConfigEditorIntent.DismissPathReview) return
        when (intent) {
            is ConfigEditorIntent.Restore -> baseline?.let { base ->
                choose(base, base.exits.restore(intent.part, _state.value.draft(), intent.exitId))
            }
            is ConfigEditorIntent.SelectExit -> baseline?.let { base ->
                choose(base, base.exits.select(intent.outboundId, _state.value.draft()))
            }
            is ConfigEditorIntent.Review -> handleReview(intent)
            is ConfigEditorIntent.Field -> edit { it.withField(intent) }
            is ConfigEditorIntent.Dns -> handleDns(intent)
            ConfigEditorIntent.Save -> save()
            ConfigEditorIntent.RefreshSubscription -> refreshSubscription()
            ConfigEditorIntent.CopySubscription -> copySubscription()
        }
    }

    private fun handleReview(intent: ConfigEditorIntent.Review) {
        when (intent) {
            ConfigEditorIntent.DismissInactiveIssue -> _state.update { it.copy(inactiveIssue = null) }
            is ConfigEditorIntent.DismissPathReview -> _state.update {
                if (it.pathReview === intent.shown) it.copy(pathReview = null) else it
            }
            is ConfigEditorIntent.Answer -> resolve(intent)
            ConfigEditorIntent.Reload -> if (!_state.value.busy && _state.value.review == null) reload()
        }
    }

    private fun locked(): Boolean = SubscriptionFolders.owned(_state.value.subscriptionUrl)

    private fun handleDns(intent: ConfigEditorIntent.Dns) {
        when (intent) {
            is ConfigEditorIntent.DnsRows -> edit { it.copy(dnsServers = intent.rows, fieldError = null) }
            is ConfigEditorIntent.DnsServer -> editDns(intent.index) { it.copy(server = intent.value) }
            is ConfigEditorIntent.DnsType -> editDns(intent.index) { it.copy(type = intent.value) }
            ConfigEditorIntent.TunnelDns -> edit { it.defaultDns(DnsPolicy.TUNNEL) }
            ConfigEditorIntent.KeepSystemDns -> edit { it.defaultDns(DnsPolicy.UNDERLAY) }
            ConfigEditorIntent.RequestProfileDns -> requestProfileDns()
            ConfigEditorIntent.ConfirmProfileDns -> confirmProfileDns()
            ConfigEditorIntent.DismissProfileDns -> _state.update { it.copy(confirmProfileDns = false) }
        }
    }

    private fun resolve(answer: ConfigEditorIntent.Answer) {
        val state = _state.value
        if (state.review !== answer.review || state.busy || state.loading) return
        val latest = reviewedLibrary
        if (answer is ConfigEditorIntent.Answer.Combine && (answer.selection == null || latest == null)) return
        reviewedLibrary = null
        val editing = state.copy(review = null)
        when (answer) {
            is ConfigEditorIntent.Answer.Stay -> _state.value = editing
            is ConfigEditorIntent.Answer.Reload -> reload()
            is ConfigEditorIntent.Answer.Combine -> {
                val selection = requireNotNull(answer.selection)
                val exits = selection.exits
                val draft = selection.draft
                val next = requireNotNull(latest).copy(exits = exits)
                baseline = next
                updateDraft(next, editing.active(exits, draft).copy(defaultMode = next.mode, loadFailed = false))
            }
        }
    }

    private fun reload() {
        reloadJob?.cancel()
        previewJob?.cancel()
        reloadJob = viewModelScope.launch {
            val previous = _state.value.copy(review = null)
            _state.value = previous.copy(loading = true)
            try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.value = previous.copy(loading = false, missing = baseline == null, loadFailed = true)
            }
        }
    }

    private suspend fun readBaseline(): ConfigEditorBaseline? {
        val routes = repository.routes.profileRoutes(profileId) ?: return null
        val profile = routes.profile
        val outbound = profile.selectedOutbound() ?: return null
        val settings = settingsStore.settings.first()
        return ConfigEditorBaseline(
            routes = routes,
            exits = ProfileOutbounds(
                ProfileEditSource(
                    profile.name, outbound.id, outbound.singBoxJson, profile.dnsJson,
                    profile.dnsPolicy, profile.extensionsJson, profile.modeOverride
                ),
                profile.outbounds
            ),
            route = RouteCompiler.compile(routes.effective.toRouting(), RoutePlatform.ANDROID),
            mode = settings.mode, logLevel = settings.logLevel, defaults = settings.engineDefaults,
            subscription = profile.subscriptionUrl?.takeIf(String::isNotBlank),
        )
    }

    private suspend fun load() {
        val base = withContext(Dispatchers.IO) { readBaseline() }
        if (base == null) {
            baseline = null
            _state.value = ConfigEditorUiState(loading = false, missing = true)
            return
        }
        val state = ConfigEditorUiState(
            loading = false, defaultMode = base.mode, subscriptionUrl = base.subscription,
            subscriptionNote = base.subscription?.let { withContext(Dispatchers.IO) { subscriptionNote(it) } },
        ).active(base.exits, base.exits.source.draft)
        val rendered = withContext(Dispatchers.Default) { refresh(state, base) }
        baseline = base
        _state.value = rendered
    }

    private fun subscriptionNote(url: String): String {
        val entry = try {
            subscriptions.entry(url)
        } catch (
            _: Exception
        ) {
            return "Расписание недоступно. Фоновое обновление приостановлено."
        }
            ?: return "Расписание пока не настроено."
        if (entry.waitingForIdle) return SubscriptionInUse.DESCRIPTION
        val hours = SubscriptionSchedule.intervalMs(entry.localHours ?: entry.intervalHours) / 3_600_000L
        val schedule = if (entry.manualOnly) {
            "Обновление только вручную."
        } else {
            "Автообновление примерно раз в " + hours + " ч."
        }
        return listOfNotNull(
            entry.lastMessage.takeIf(String::isNotBlank),
            schedule + " Новые настройки начнут действовать при следующем подключении."
        ).joinToString("\n")
    }

    private fun refreshSubscription() {
        val current = _state.value
        val url = current.subscriptionUrl ?: return
        if (!current.canUseSubscription) return
        _state.update { it.copy(subscriptionWork = EditorSubscriptionWork.REFRESH) }
        viewModelScope.launch {
            try {
                val message = subscriptions.refresh(url)
                load()
                _state.update { it.copy(subscriptionNote = message) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(subscriptionNote = "Не удалось обновить подписку. Повторите позже.") }
            } finally {
                _state.update { it.copy(subscriptionWork = null) }
            }
        }
    }

    private fun choose(base: ConfigEditorBaseline, selection: ProfileSelection) {
        val current = _state.value
        if (current.busy || current.loading || current.conflict != null) return
        if (locked() && selection.draft != selection.exits.source.draft) return
        val next = base.copy(exits = selection.exits)
        baseline = next
        updateDraft(next, current.active(selection.exits, selection.draft))
    }

    private fun edit(block: (ConfigEditorUiState) -> ConfigEditorUiState) {
        val base = baseline ?: return
        val state = _state.value
        if (locked() || state.saving || state.loading || state.conflict != null) return
        updateDraft(base, block(state))
    }

    private fun updateDraft(base: ConfigEditorBaseline, next: ConfigEditorUiState) {
        val changes = base.exits.changes(next.draft())
        _state.value = next
            .copy(
                changes = changes, dirty = changes.isNotEmpty(), previewPending = true, fieldError = null, inactiveIssue = null,
                engineJson = "", fullEngineJson = "", fields = emptyList(), configChanges = emptyList(),
                assembleError = null, previewIssue = null
            )
        schedulePreview(base)
    }

    private fun schedulePreview(base: ConfigEditorBaseline) {
        previewJob?.cancel()
        val state = _state.value
        previewJob = viewModelScope.launch {
            delay(PREVIEW_DEBOUNCE_MS)
            val rendered = withContext(Dispatchers.Default) { refresh(state, base) }
            _state.update { current ->
                if (base !== baseline || current.draft() != state.draft()) {
                    current
                } else {
                    current.copy(
                        fields = rendered.fields, engineJson = rendered.engineJson,
                        fullEngineJson = rendered.fullEngineJson, assembleError = rendered.assembleError,
                        configChanges = rendered.configChanges, previewIssue = rendered.previewIssue, previewPending = false
                    )
                }
            }
        }
    }

    private fun editDns(index: Int, block: (DnsServerDraft) -> DnsServerDraft) {
        edit { state ->
            state.copy(
                dnsServers = state.dnsServers.map { draft -> if (draft.index == index) block(draft) else draft },
                fieldError = null,
            )
        }
    }

    private fun requestProfileDns() {
        if (locked() || _state.value.saving || _state.value.loading || _state.value.review != null) return
        val current = _state.value
        if (current.dnsPolicy == DnsPolicy.PROFILE) return
        _state.update { it.copy(confirmProfileDns = true) }
    }

    private fun confirmProfileDns() = edit { current ->
        current.copy(
            dnsPolicy = DnsPolicy.PROFILE, confirmProfileDns = false,
            dnsServers = current.dnsServers.ifEmpty { DnsDraft.add(emptyList()) }
        )
    }

    private fun copySubscription() {
        val initial = baseline ?: return
        val original = initial.profile
        if (!locked() || !_state.value.canUseSubscription) return
        _state.update { it.copy(subscriptionWork = EditorSubscriptionWork.COPY) }
        viewModelScope.launch {
            val receipt = try {
                val id = withContext(Dispatchers.IO) { repository.cassettes.duplicate(profileId, original) }
                if (id.isNullOrEmpty()) ConfigEditorEvent.CopyFailed else ConfigEditorEvent.Copied(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: EditorConflictException) {
                showConflict(initial, null)
                null
            } catch (_: Exception) {
                ConfigEditorEvent.CopyFailed
            } finally {
                _state.update { it.copy(subscriptionWork = null) }
            }
            if (receipt != null) _events.emit(receipt)
        }
    }

    private fun save() {
        val current = _state.value
        val initial = baseline ?: return
        if (!current.canSave) return
        if (locked() && current.changes != setOf(ProfilePart.SELECTION)) return
        val draft = current.draft()
        val issue = initial.exits.issue(draft)
        if (issue != null) {
            _state.update {
                if (issue.outboundId == initial.source.outboundId) {
                    it.copy(fieldError = issue.part, previewIssue = issue.part)
                } else {
                    it.copy(inactiveIssue = issue)
                }
            }
            return
        }
        previewJob?.cancel()
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                persist(initial, current, draft)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: EditorConflictException) {
                resolveSaveConflict(initial, current, draft)
            } catch (failure: Exception) {
                LerNetLog.e("LerNet.ConfigEditor", "save failed: " + failure.javaClass.simpleName)
                _state.update { it.copy(previewPending = false) }
                _events.emit(ConfigEditorEvent.SaveFailed)
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    private suspend fun resolveSaveConflict(initial: ConfigEditorBaseline, current: ConfigEditorUiState, draft: ProfileDraft) {
        val latest = try {
            withContext(Dispatchers.IO) { readBaseline() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (latest != null && initial.sameProfile(latest)) {
            val updated = latest.copy(exits = initial.exits)
            val review = initial.changedInputs(latest, draft).ifEmpty { listOf("Библиотека обновилась") }
            val rendered = withContext(Dispatchers.Default) { refresh(current, updated) }
            presentRevision(updated, rendered, review)
        } else {
            showConflict(initial, latest)
        }
    }

    private suspend fun persist(initial: ConfigEditorBaseline, current: ConfigEditorUiState, draft: ProfileDraft) {
        val fresh = withContext(Dispatchers.IO) { readBaseline() } ?: throw EditorConflictException()
        if (!initial.sameProfile(fresh)) throw EditorConflictException()
        val editing = fresh.copy(exits = initial.exits)
        val (commit, preview, changes) = withContext(Dispatchers.Default) {
            val commit = initial.exits.prepare(draft)
            val context = ConfigPreviewContext(controller.ruleSetDirectoryPath)
            val preview = render(editing, commit.active, context)
            val changes = initial.changedInputs(fresh, draft).takeIf { reasons ->
                reasons.isNotEmpty() &&
                    (
                        initial.routes.owner != fresh.routes.owner ||
                            render(initial, commit.active, context).fullEngineJson != preview.fullEngineJson
                        )
            }.orEmpty()
            Triple(commit, preview, changes)
        }
        if (changes.isNotEmpty()) {
            presentRevision(editing, current.rendered(preview), changes)
            return
        }
        if (preview.errors.isNotEmpty() || preview.fullEngineJson.isBlank()) {
            _state.update { it.rejected(preview.errors.firstOrNull()).copy(fieldError = ProfilePart.OUTBOUND) }
            return
        }
        val stored = repository.routes.saveEditor(fresh.routes, editing.update(commit))
        val saved = initial.exits.committed(commit)
        baseline = fresh.copy(exits = saved, routes = stored)
        _state.value = current.active(saved, saved.source.draft).rendered(preview).copy(
            defaultMode = fresh.mode, fieldError = null, dirty = false, changes = emptySet(), loadFailed = false
        )
        _events.emit(ConfigEditorEvent.Saved)
    }

    private fun presentRevision(base: ConfigEditorBaseline, rendered: ConfigEditorUiState, reasons: List<String>) {
        baseline = base
        val before = _state.value.let { if (it.previewPending) emptyList() else it.fields }
        _state.value = rendered.copy(defaultMode = base.mode, pathReview = EditorPathReview(reasons, before))
    }

    private suspend fun showConflict(initial: ConfigEditorBaseline, latest: ConfigEditorBaseline?) {
        val pending = ProfileSelection(initial.exits, _state.value.draft())
        val same = latest != null && initial.sameLocalSource(latest)
        val review = withContext(Dispatchers.Default) { ProfileConflict(pending, latest?.exits, same) }
        reviewedLibrary = latest.takeIf { review.canCombine }
        _state.update { it.copy(review = review, previewPending = false) }
    }

    private fun render(
        base: ConfigEditorBaseline,
        draft: PreparedProfile,
        context: ConfigPreviewContext = ConfigPreviewContext(controller.ruleSetDirectoryPath),
    ): ConfigPreview =
        ConfigTruth.preview(
            outbound = base.exits.current.copy(singBoxJson = draft.outboundJson),
            route = base.route,
            mode = RunMode.resolve(draft.modeOverride, base.mode),
            logLevel = base.logLevel,
            dns = ProfileDns(draft.dnsJson, draft.policy),
            defaults = base.defaults,
            context = context,
        )

    private fun ConfigEditorUiState.rendered(preview: ConfigPreview): ConfigEditorUiState {
        if (preview.errors.isNotEmpty() || preview.fullEngineJson.isBlank()) return rejected(preview.errors.firstOrNull())
        return copy(
            fields = preview.fields, engineJson = preview.engineJson, fullEngineJson = preview.fullEngineJson,
            assembleError = null, previewIssue = null, configChanges = preview.userChanges, previewPending = false
        )
    }

    private fun ConfigEditorUiState.rejected(error: String?) = copy(
        fields = emptyList(), engineJson = "", fullEngineJson = "", previewPending = false, previewIssue = ProfilePart.OUTBOUND,
        assembleError = error ?: "Не удалось собрать конфигурацию. Проверьте исходные параметры.",
        configChanges = emptyList()
    )

    private fun refresh(state: ConfigEditorUiState, base: ConfigEditorBaseline): ConfigEditorUiState {
        val draft = state.draft()
        val issue = base.exits.issue(draft)
        if (issue != null) return state.rejected("Проверьте поле «" + issue.part.title + "»").copy(previewIssue = issue.part)
        return try {
            state.rendered(render(base, base.source.prepare(draft)))
        } catch (_: Exception) {
            state.rejected(null)
        }
    }

    private fun List<RuleNodeRecord>.toRouting(): List<RuleNode> = map { it.toRuleNode() }

    private companion object {
        const val PREVIEW_DEBOUNCE_MS = 120L
    }
}
