package app.lernet.ui.config

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.ConnectionController
import app.lernet.engine.RunMode
import app.lernet.engine.compile.ConfigTruth
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.OutboundPatch
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.toRuleNode
import app.lernet.routing.CompiledRoute
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RuleNode
import app.lernet.settings.SettingsStore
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

data class ConfigEditorUiState(
    val loading: Boolean = true,
    val missing: Boolean = false,
    val profileName: String = "",
    val extensions: String = "{}",
    val server: String = "",
    val port: String = "",
    val sni: String = "",
    val path: String = "",
    val mode: String = "",
    val hasTransport: Boolean = false,
    val transportType: String = "",
    /** TLS outbound: the uTLS fingerprint applies and can be changed. */
    val hasTls: Boolean = false,
    /** uTLS fingerprint written in the profile; "" = LerNET's default. */
    val fingerprint: String = "",
    val dnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
    val dnsServers: List<DnsServerDraft> = emptyList(),
    val fields: List<FieldView> = emptyList(),
    val engineJson: String = "",
    val fullEngineJson: String = "",
    val assembleError: String? = null,
    /** What LerNET changed in this profile's config (DNS), shown under the DNS card. */
    val configChanges: List<String> = emptyList(),
    val fieldError: ConfigFieldError? = null,
    val confirmProfileDns: Boolean = false,
    val showEngine: Boolean = false,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    /** Set when the config came from a subscription: the editor offers «Обновить подписку». */
    val subscriptionUrl: String? = null,
    val subscriptionNote: String? = null,
    val subscriptionBusy: Boolean = false,
)

enum class ConfigFieldError {
    SERVER,
    PORT,
    DNS,
    EXTENSIONS,
}

sealed class ConfigEditorIntent {
    data class Extensions(val value: String) : ConfigEditorIntent()

    data class Server(val value: String) : ConfigEditorIntent()

    data class Port(val value: String) : ConfigEditorIntent()

    data class Sni(val value: String) : ConfigEditorIntent()

    data class Path(val value: String) : ConfigEditorIntent()

    data class Mode(val value: String) : ConfigEditorIntent()

    data class Fingerprint(val value: String) : ConfigEditorIntent()

    data class DnsRows(val rows: List<DnsServerDraft>) : ConfigEditorIntent()

    data class DnsServer(val index: Int, val value: String) : ConfigEditorIntent()

    data class DnsType(val index: Int, val value: String) : ConfigEditorIntent()

    data object KeepSystemDns : ConfigEditorIntent()
    data object TunnelDns : ConfigEditorIntent()

    data object RequestProfileDns : ConfigEditorIntent()

    data object ConfirmProfileDns : ConfigEditorIntent()

    data object DismissProfileDns : ConfigEditorIntent()

    data object ToggleEngine : ConfigEditorIntent()

    data object Save : ConfigEditorIntent()

    data object RefreshSubscription : ConfigEditorIntent()

    data object CopySubscription : ConfigEditorIntent()
}

sealed class ConfigEditorEvent {
    data object Saved : ConfigEditorEvent()

    data object SaveFailed : ConfigEditorEvent()

    data object Copied : ConfigEditorEvent()
}

@HiltViewModel
class ConfigEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ConfigRepository,
    private val settingsStore: SettingsStore,
    private val controller: ConnectionController,
    private val subscriptions: app.lernet.subscription.SubscriptionAutoRefresh,
) : ViewModel() {
    private val profileId: String = checkNotNull(savedStateHandle["profileId"])
    private val _state = MutableStateFlow(ConfigEditorUiState())
    val state: StateFlow<ConfigEditorUiState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<ConfigEditorEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<ConfigEditorEvent> = _events.asSharedFlow()
    private var baseline: Baseline? = null
    private var savedDraft: DraftSnapshot? = null
    private var previewJob: Job? = null

    init {
        viewModelScope.launch { load() }
    }

    fun onIntent(intent: ConfigEditorIntent) {
        when (intent) {
            is ConfigEditorIntent.Extensions,
            is ConfigEditorIntent.Server,
            is ConfigEditorIntent.Port,
            is ConfigEditorIntent.Sni,
            is ConfigEditorIntent.Path,
            is ConfigEditorIntent.Mode,
            is ConfigEditorIntent.Fingerprint,
            -> edit { withField(it, intent).copy(fieldError = null) }
            is ConfigEditorIntent.DnsRows -> edit { it.copy(dnsServers = intent.rows, fieldError = null) }
            is ConfigEditorIntent.DnsServer -> editDns(intent.index) { it.copy(server = intent.value) }
            is ConfigEditorIntent.DnsType -> editDns(intent.index) { it.copy(type = intent.value) }
            ConfigEditorIntent.TunnelDns -> edit {
                it.copy(dnsPolicy = DnsPolicy.TUNNEL, confirmProfileDns = false, fieldError = null)
            }
            ConfigEditorIntent.KeepSystemDns -> edit {
                it.copy(dnsPolicy = DnsPolicy.UNDERLAY, confirmProfileDns = false, fieldError = null)
            }
            ConfigEditorIntent.RequestProfileDns -> requestProfileDns()
            ConfigEditorIntent.ConfirmProfileDns -> confirmProfileDns()
            ConfigEditorIntent.DismissProfileDns -> _state.update { it.copy(confirmProfileDns = false) }
            ConfigEditorIntent.ToggleEngine -> _state.update { it.copy(showEngine = !it.showEngine) }
            ConfigEditorIntent.Save -> save()
            ConfigEditorIntent.RefreshSubscription -> refreshSubscription()
            ConfigEditorIntent.CopySubscription -> copySubscription()
        }
    }

    private fun locked(): Boolean = SubscriptionFolders.owned(_state.value.subscriptionUrl)

    private fun withField(state: ConfigEditorUiState, intent: ConfigEditorIntent): ConfigEditorUiState = when (intent) {
        is ConfigEditorIntent.Extensions -> state.copy(extensions = intent.value)
        is ConfigEditorIntent.Server -> state.copy(server = intent.value)
        is ConfigEditorIntent.Port -> state.copy(port = intent.value)
        is ConfigEditorIntent.Sni -> state.copy(sni = intent.value)
        is ConfigEditorIntent.Path -> state.copy(path = intent.value)
        is ConfigEditorIntent.Mode -> state.copy(mode = intent.value)
        is ConfigEditorIntent.Fingerprint -> state.copy(fingerprint = intent.value)
        else -> state
    }

    private suspend fun load() {
        val profile = repository.getProfile(profileId)
        val outbound = profile?.selectedOutbound()
        if (profile == null || outbound == null) {
            _state.update { it.copy(loading = false, missing = true) }
            return
        }
        val settings = settingsStore.settings.first()
        val (routingOwner, _) = repository.routingOwnerForProfile(profileId)
        val nodes = repository.ensureDefaultElse(routingOwner)
        val owned = OutboundPatch.read(outbound.singBoxJson)
        baseline = Baseline(
            outboundId = outbound.id,
            tag = outbound.tag,
            type = outbound.type,
            json = outbound.singBoxJson,
            dnsJson = profile.dnsJson,
            policy = profile.dnsPolicy, extensionsJson = profile.extensionsJson,
            route = RouteCompiler.compile(nodes.toRouting(), RoutePlatform.ANDROID),
            mode = settings.mode,
            logLevel = settings.logLevel,
            defaults = settings.engineDefaults,
        )
        val loaded = ConfigEditorUiState(
            loading = false,
            profileName = profile.name,
            extensions = profile.extensionsJson ?: "{}",
            server = owned.server,
            port = owned.port,
            sni = owned.sni,
            path = owned.path,
            mode = owned.mode,
            hasTransport = owned.hasTransport,
            transportType = owned.transportType,
            hasTls = owned.hasTls,
            fingerprint = owned.fingerprint,
            dnsPolicy = profile.dnsPolicy,
            dnsServers = DnsDraft.read(profile.dnsJson),
            subscriptionUrl = profile.subscriptionUrl?.takeIf(String::isNotBlank),
            subscriptionNote = profile.subscriptionUrl?.takeIf(String::isNotBlank)?.let { subscriptionNote(it) },
        )
        savedDraft = DraftSnapshot.of(loaded)
        _state.value = withContext(Dispatchers.Default) { refresh(loaded) }
    }

    private fun subscriptionNote(url: String): String {
        val entry = subscriptions.entry(url)
        val hours = entry?.intervalHours ?: app.lernet.config.subscription.SubscriptionSchedule.DEFAULT_HOURS
        val schedule = "Подписка обновляется сама примерно раз в ${hours} ч; изменения вступят в силу при следующем подключении."
        return listOfNotNull(entry?.lastMessage, schedule).joinToString("\n")
    }

    private fun refreshSubscription() {
        val current = _state.value
        val url = current.subscriptionUrl ?: return
        if (current.subscriptionBusy || current.saving) return
        _state.update { it.copy(subscriptionBusy = true) }
        viewModelScope.launch {
            val message = subscriptions.refresh(url)
            if (repository.getProfile(profileId) == null) {
                _state.update { it.copy(subscriptionBusy = false, missing = true, subscriptionNote = message) }
                return@launch
            }
            load()
            _state.update { it.copy(subscriptionBusy = false, subscriptionNote = message) }
        }
    }

    private fun edit(block: (ConfigEditorUiState) -> ConfigEditorUiState) {
        if (locked()) return
        _state.update { current ->
            val next = block(current)
            next.copy(dirty = savedDraft?.let { DraftSnapshot.of(next) != it } ?: false)
        }
        schedulePreview()
    }

    private fun schedulePreview() {
        previewJob?.cancel()
        val draft = _state.value
        previewJob = viewModelScope.launch {
            delay(PREVIEW_DEBOUNCE_MS)
            val rendered = withContext(Dispatchers.Default) { refresh(draft) }
            _state.update { current ->
                current.copy(
                    fields = rendered.fields,
                    engineJson = rendered.engineJson,
                    fullEngineJson = rendered.fullEngineJson,
                    assembleError = rendered.assembleError,
                    configChanges = rendered.configChanges,
                )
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
        if (locked()) return
        val current = _state.value
        if (current.dnsPolicy == DnsPolicy.PROFILE) return
        _state.update { it.copy(confirmProfileDns = true) }
    }

    private fun confirmProfileDns() {
        if (locked()) return
        _state.update { current ->
            val seeded = current.dnsServers.ifEmpty {
                listOf(DnsServerDraft(index = 0, type = "udp", tag = "dns-remote", server = "", detour = ""))
            }
            current.copy(
                dnsPolicy = DnsPolicy.PROFILE,
                confirmProfileDns = false,
                dnsServers = seeded,
                fieldError = null,
                dirty = savedDraft?.let {
                    DraftSnapshot.of(current.copy(dnsPolicy = DnsPolicy.PROFILE, dnsServers = seeded)) != it
                } ?: false,
            )
        }
        schedulePreview()
    }

    private fun copySubscription() {
        if (!locked()) return
        viewModelScope.launch {
            val copyId = withContext(Dispatchers.IO) { repository.duplicateProfile(profileId) } ?: return@launch
            if (copyId.isNotEmpty()) _events.emit(ConfigEditorEvent.Copied)
        }
    }

    private fun save() {
        val current = _state.value
        if (!current.dirty || current.saving || locked()) return
        val error = validate(current)
        if (error != null) {
            _state.update { it.copy(fieldError = error) }
            return
        }
        val port = current.port.toInt()
        val base = baseline ?: return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                val (json, dns) = withContext(Dispatchers.Default) {
                    OutboundPatch.write(
                        base.json, current.server, port, current.sni, current.path, current.mode,
                        changedFingerprint(base.json, current.fingerprint),
                    ) to
                        if (current.dnsPolicy == DnsPolicy.PROFILE) DnsDraft.writeAll(base.dnsJson, current.dnsServers) else base.dnsJson
                }
                repository.saveEditor(profileId, base.outboundId, json, dns, current.dnsPolicy, current.extensions,
                    app.lernet.config.repo.EditorRevision(base.json, base.dnsJson, base.policy, base.extensionsJson))
                baseline = base.copy(json = json, dnsJson = dns, policy = current.dnsPolicy,
                    extensionsJson = app.lernet.config.model.ProfileExtensions.stored(current.extensions))
                val committed = current.copy(dnsServers = DnsDraft.read(dns))
                savedDraft = DraftSnapshot.of(committed)
                _state.update { edited ->
                    val next = if (edited.dnsServers == current.dnsServers) edited.copy(dnsServers = committed.dnsServers) else edited
                    next.copy(fieldError = null, dirty = DraftSnapshot.of(next) != savedDraft)
                }
                schedulePreview()
                _events.emit(ConfigEditorEvent.Saved)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LerNetLog.e("LerNet.ConfigEditor", "save failed", error)
                _events.emit(ConfigEditorEvent.SaveFailed)
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    private fun validate(state: ConfigEditorUiState): ConfigFieldError? {
        if (runCatching { app.lernet.config.model.ProfileExtensions.parse(state.extensions) }.isFailure) return ConfigFieldError.EXTENSIONS
        if (app.lernet.routing.policy.PolicyDestinationAddress.normalize(state.server.trim()) == null) return ConfigFieldError.SERVER
        val port = state.port.toIntOrNull()
        if (port == null || port !in 1..65535) return ConfigFieldError.PORT
        val missingDns = state.dnsPolicy == DnsPolicy.PROFILE &&
            state.dnsServers.any { !DnsDraft.valid(it) }
        if (missingDns) return ConfigFieldError.DNS
        return null
    }

    private fun refresh(state: ConfigEditorUiState): ConfigEditorUiState {
        val base = baseline ?: return state
        if (state.loading || state.missing) return state
        val port = state.port.toIntOrNull()
        if (app.lernet.routing.policy.PolicyDestinationAddress.normalize(state.server.trim()) == null ||
            port == null || port !in 1..65535) {
            return state.copy(
                engineJson = "", fullEngineJson = "",
                assembleError = "Укажите сервер и порт от 1 до 65535"
            )
        }
        if (state.dnsPolicy == DnsPolicy.PROFILE &&
            state.dnsServers.any { !DnsDraft.valid(it) }
        ) {
            return state.copy(
                engineJson = "", fullEngineJson = "",
                assembleError = "Проверьте адрес и порт DNS профиля"
            )
        }
        val json = OutboundPatch.write(
            base.json, state.server, port, state.sni, state.path, state.mode,
            changedFingerprint(base.json, state.fingerprint),
        )
        val dns = if (state.dnsPolicy == DnsPolicy.PROFILE) DnsDraft.writeAll(base.dnsJson, state.dnsServers) else base.dnsJson
        val outbound = NormalizedOutbound(base.outboundId, base.tag, base.type, json)
        val preview = ConfigTruth.preview(
            outbound = outbound,
            route = base.route,
            mode = base.mode,
            logLevel = base.logLevel,
            dnsJson = dns,
            dnsPolicy = state.dnsPolicy,
            defaults = base.defaults,
            ruleSetDirectory = controller.ruleSetDirectoryPath,
        )
        return state.copy(
            fields = preview.fields,
            engineJson = preview.engineJson,
            fullEngineJson = preview.fullEngineJson,
            assembleError = preview.errors.firstOrNull(),
            configChanges = preview.userChanges,
        )
    }

    private fun List<RuleNodeRecord>.toRouting(): List<RuleNode> = map { it.toRuleNode() }

    private data class Baseline(
        val outboundId: String,
        val tag: String,
        val type: String,
        val json: String,
        val dnsJson: String?,
        val policy: DnsPolicy, val extensionsJson: String?,
        val route: CompiledRoute,
        val mode: RunMode,
        val logLevel: String,
        val defaults: EngineDefaults,
    )

    /** Only a fingerprint the user changed is written; an untouched profile keeps its own TLS block as is. */
    private fun changedFingerprint(json: String, fingerprint: String): String? =
        fingerprint.takeIf { it != OutboundPatch.read(json).fingerprint }

    private data class DraftSnapshot(
        val extensions: String,
        val server: String,
        val port: String,
        val sni: String,
        val path: String,
        val mode: String,
        val fingerprint: String,
        val dnsPolicy: DnsPolicy,
        val dnsServers: List<DnsServerDraft>,
    ) {
        companion object {
            fun of(state: ConfigEditorUiState) = DraftSnapshot(
                state.extensions,
                state.server,
                state.port,
                state.sni,
                state.path,
                state.mode,
                state.fingerprint,
                state.dnsPolicy,
                state.dnsServers,
            )
        }
    }

    private companion object {
        const val PREVIEW_DEBOUNCE_MS = 120L
    }
}
