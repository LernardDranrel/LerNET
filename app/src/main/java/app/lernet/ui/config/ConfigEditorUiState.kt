package app.lernet.ui.config

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.ServerCertificate
import app.lernet.engine.RunMode
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.EditorPathReview
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.ProfileConflict
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.compile.ProfileOutbounds
import app.lernet.engine.compile.ProfilePart
import app.lernet.engine.compile.ProfileProblem

data class ConfigEditorUiState(
    val loading: Boolean = true,
    val missing: Boolean = false,
    val profileName: String = "",
    val protocol: String = "",
    val modeOverride: String? = null,
    val defaultMode: RunMode = RunMode.FULL_VPN,
    val changes: Set<ProfilePart> = emptySet(),
    val review: ProfileConflict? = null,
    val pathReview: EditorPathReview? = null,
    val previewPending: Boolean = false,
    val previewIssue: ProfilePart? = null,
    val reality: Boolean = false,
    val extensions: String = "{}",
    val server: String = "",
    val port: String = "",
    val sni: String = "",
    val path: String = "",
    val mode: String = "",
    val hasTransport: Boolean = false,
    val transportType: String = "",
    /** Active TLS on the selected exit. The protocol and TLS engine determine its editable options. */
    val hasTls: Boolean = false,
    /** uTLS fingerprint written in the profile; "" = LerNET's default. */
    val fingerprint: String = "",
    val utlsDisabled: Boolean = false,
    val certificate: ServerCertificate? = null,
    val dnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
    val dnsServers: List<DnsServerDraft> = emptyList(),
    val fields: List<FieldView> = emptyList(),
    val engineJson: String = "",
    val fullEngineJson: String = "",
    val assembleError: String? = null,
    /** What LerNET changed in this profile's config (DNS), shown under the DNS card. */
    val configChanges: List<String> = emptyList(),
    val fieldError: ProfilePart? = null,
    val inactiveIssue: ProfileProblem? = null,
    val confirmProfileDns: Boolean = false,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    /** Set when the config came from a subscription: the editor offers «Обновить подписку». */
    val subscriptionUrl: String? = null,
    val subscriptionNote: String? = null,
    val subscriptionWork: EditorSubscriptionWork? = null,
    val exits: ProfileOutbounds? = null,
    val loadFailed: Boolean = false,
) {
    val conflict: Set<ProfilePart>? get() = review?.external
    val subscriptionBusy: Boolean get() = subscriptionWork != null
    val busy: Boolean get() = saving || subscriptionBusy
    val canUseSubscription: Boolean get() = !busy && !loading && !missing && !dirty && conflict == null && subscriptionUrl != null

    internal val canSave: Boolean
        get() = dirty && !busy && !loading && conflict == null

    override fun toString() = "ConfigEditorUiState(loading=$loading, dirty=$dirty, missing=$missing)"
}

enum class EditorSubscriptionWork { REFRESH, COPY }

internal fun ConfigEditorUiState.draft() = ProfileDraft(
    profileName, modeOverride, server, port, sni, path,
    mode, fingerprint, dnsPolicy, dnsServers, extensions, certificate, utlsDisabled
)

internal fun ConfigEditorUiState.active(choices: ProfileOutbounds, edit: ProfileDraft) = copy(
    exits = choices, protocol = choices.source.owned.protocol, hasTransport = choices.source.owned.hasTransport,
    transportType = choices.source.owned.transportType, hasTls = choices.source.owned.hasTls,
    reality = choices.source.owned.reality == OwnedOutbound.REALITY_PRESENT,
    profileName = edit.name, modeOverride = edit.modeOverride, server = edit.server, port = edit.port,
    sni = edit.sni, path = edit.path, mode = edit.mode, fingerprint = edit.fingerprint, utlsDisabled = edit.utlsDisabled,
    certificate = edit.certificate,
    dnsPolicy = edit.dnsPolicy, dnsServers = edit.dnsRows, extensions = edit.extensions
)

internal fun ConfigEditorUiState.withField(intent: ConfigEditorIntent.Field) = when (intent) {
    is ConfigEditorIntent.Name -> copy(profileName = intent.value)
    is ConfigEditorIntent.OverrideMode -> copy(modeOverride = intent.value)
    is ConfigEditorIntent.Extensions -> copy(extensions = intent.value)
    is ConfigEditorIntent.Server -> copy(server = intent.value)
    is ConfigEditorIntent.Port -> copy(port = intent.value)
    is ConfigEditorIntent.Sni -> copy(sni = intent.value)
    is ConfigEditorIntent.Path -> copy(path = intent.value)
    is ConfigEditorIntent.Mode -> copy(mode = intent.value)
    is ConfigEditorIntent.Fingerprint -> copy(
        fingerprint = intent.value ?: exits?.source?.owned?.fingerprint.orEmpty(),
        utlsDisabled = intent.value == null
    )
    is ConfigEditorIntent.Certificate -> copy(certificate = intent.value)
}

internal fun ConfigEditorUiState.defaultDns(policy: DnsPolicy) = copy(
    dnsPolicy = policy, dnsServers = exits?.initial?.draft?.dnsRows ?: dnsServers,
    confirmProfileDns = false, fieldError = null,
)
