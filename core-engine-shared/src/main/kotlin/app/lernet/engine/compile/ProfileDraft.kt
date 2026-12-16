package app.lernet.engine.compile

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.ProfileExtensions
import app.lernet.config.model.ServerCertificate
import app.lernet.engine.RunMode
import app.lernet.engine.compile.OutboundPatch.FingerprintEdit
import app.lernet.routing.policy.PolicyDestinationAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Only these labels cross into change summaries. No raw fields, keys, paths or credentials. */
enum class ProfilePart(val title: String) {
    NAME("Название"),
    RUN_MODE("Режим работы"),
    SERVER("Сервер"),
    PORT("Порт"),
    SNI("Имя TLS"),
    FINGERPRINT("Отпечаток TLS"),
    PATH("Путь транспорта"),
    SERVICE("Сервис gRPC"),
    CERTIFICATE("Сертификат сервера"),
    MODE("Режим XHTTP"),
    DNS("DNS"),
    EXTENSIONS("Расширения"),
    OUTBOUND("Параметры выхода"),
    SELECTION("Выбранный выход"),
    OTHER_EXITS("Правки других выходов"),
    SOURCE("Источник профиля")
}

class ProfileEditSource(
    val name: String,
    val outboundId: String,
    val outboundJson: String,
    val dnsJson: String?,
    val policy: DnsPolicy,
    val extensions: String?,
    val modeOverride: String?,
) {
    val owned = OutboundPatch.read(outboundJson)
    val draft = ProfileDraft(
        name, modeOverride, owned.server, owned.port, owned.sni, owned.path, owned.mode, owned.fingerprint,
        policy, DnsDraft.read(dnsJson), extensions ?: "{}", owned.certificate, owned.utlsDisabled
    )

    /** Include out-of-band edits even if the basic editor has no control for the affected value. */
    fun changedSince(original: ProfileEditSource): Set<ProfilePart> {
        val changes = draft.changesFrom(original.draft, owned).toMutableSet()
        if (dnsJson != original.dnsJson) changes += ProfilePart.DNS
        if (outboundId != original.outboundId ||
            outboundJson != original.outboundJson &&
            runCatching { Json.parseToJsonElement(original.patch(draft)) != Json.parseToJsonElement(outboundJson) }.getOrDefault(true)
        ) {
            changes += ProfilePart.OUTBOUND
        }
        return changes.ifEmpty { setOf(ProfilePart.SOURCE) }
    }

    internal fun patch(edit: ProfileDraft): String {
        val keepTransport = edit.matchesTransport(owned)
        val raw = if (keepTransport) {
            outboundJson
        } else {
            OutboundPatch.write(
                outboundJson, edit.server, edit.port.toInt(),
                edit.sni, edit.path, edit.mode,
                fingerprint = edit.fingerprintEdit(owned),
            )
        }
        return if (edit.certificate == owned.certificate) raw else OutboundPatch.changeCertificate(raw, edit.certificate)
    }

    /** Preview and commit use the same normalized result. Changing just the name never rewrites DNS or TLS. */
    fun prepare(edit: ProfileDraft): PreparedProfile {
        check(edit.issue(owned) == null)
        check(Json.parseToJsonElement(outboundJson) is JsonObject)
        val editedDns = if (edit.dnsPolicy == DnsPolicy.PROFILE && edit.dnsRows != draft.dnsRows) {
            DnsDraft.writeAll(dnsJson, edit.dnsRows)
        } else {
            dnsJson
        }
        return PreparedProfile(
            edit.name.trim(), edit.modeOverride, patch(edit), editedDns, edit.dnsPolicy,
            if (draft.extensions == edit.extensions) extensions else ProfileExtensions.stored(edit.extensions)
        )
    }
}

class PreparedProfile(
    val name: String,
    val modeOverride: String?,
    val outboundJson: String,
    val dnsJson: String?,
    val policy: DnsPolicy,
    val extensions: String?
)

data class ProfileDraft(
    val name: String,
    val modeOverride: String?,
    val server: String,
    val port: String,
    val sni: String,
    val path: String,
    val mode: String,
    val fingerprint: String,
    val dnsPolicy: DnsPolicy,
    val dnsRows: List<DnsServerDraft>,
    val extensions: String,
    val certificate: ServerCertificate? = null,
    val utlsDisabled: Boolean = false,
) {
    override fun toString() = "ProfileDraft(…)"

    fun issue(owned: OwnedOutbound): ProfilePart? = when {
        name.isBlank() || name.any(Char::isISOControl) -> ProfilePart.NAME
        modeOverride != null && RunMode.entries.none { it.name == modeOverride } -> ProfilePart.RUN_MODE
        else -> exitIssue(owned) ?: settingsIssue()
    }

    private fun settingsIssue(): ProfilePart? = when {
        dnsPolicy == DnsPolicy.PROFILE && !DnsDraft.validAll(dnsRows) -> ProfilePart.DNS
        runCatching { ProfileExtensions.parse(extensions) }.isFailure -> ProfilePart.EXTENSIONS
        else -> null
    }

    internal fun matchesTransport(owned: OwnedOutbound): Boolean =
        server == owned.server && port == owned.port && sni == owned.sni &&
            path == owned.path && mode == owned.mode && fingerprintEdit(owned) == FingerprintEdit.Unchanged

    internal fun fingerprintEdit(owned: OwnedOutbound): FingerprintEdit = when {
        utlsDisabled && !owned.utlsDisabled -> FingerprintEdit.Disable
        fingerprint == owned.fingerprint && utlsDisabled == owned.utlsDisabled -> FingerprintEdit.Unchanged
        else -> FingerprintEdit.Use(fingerprint)
    }

    internal fun exitIssue(owned: OwnedOutbound): ProfilePart? = when {
        PolicyDestinationAddress.normalize(server.trim()) == null -> ProfilePart.SERVER
        port.isEmpty() || port.any { it !in '0'..'9' } || port.toIntOrNull() !in 1..65535 -> ProfilePart.PORT
        owned.hasTls && !validTlsName(sni) -> ProfilePart.SNI
        !owned.accepts(certificate) -> ProfilePart.CERTIFICATE
        !acceptsFingerprint(owned) -> ProfilePart.FINGERPRINT
        else -> transportIssue(owned)
    }

    private fun acceptsFingerprint(owned: OwnedOutbound): Boolean {
        if (utlsDisabled != owned.utlsDisabled && (!owned.supportsFingerprint || utlsDisabled && !owned.canDisableUtls)) return false
        return fingerprint == owned.fingerprint || owned.supportsFingerprint && !utlsDisabled && fingerprint in TlsHandshake.CHOICES
    }

    private fun transportIssue(owned: OwnedOutbound): ProfilePart? = when {
        owned.transportField == TransportField.PATH && !validPath(path) -> ProfilePart.PATH
        owned.transportField == TransportField.SERVICE && path.any { it.isISOControl() || it.isWhitespace() } -> ProfilePart.SERVICE
        owned.transportType in setOf("xhttp", "splithttp") && mode !in XhttpMode.choices(owned.mode) -> ProfilePart.MODE
        else -> null
    }

    fun changesFrom(base: ProfileDraft, owned: OwnedOutbound): Set<ProfilePart> = buildSet {
        if (name != base.name) add(ProfilePart.NAME)
        if (modeOverride != base.modeOverride) add(ProfilePart.RUN_MODE)
        addAll(exitChanges(base, owned))
        if (dnsPolicy != base.dnsPolicy || dnsPolicy == DnsPolicy.PROFILE && dnsRows != base.dnsRows) add(ProfilePart.DNS)
        if (extensions != base.extensions) add(ProfilePart.EXTENSIONS)
    }

    private fun exitChanges(base: ProfileDraft, owned: OwnedOutbound): Set<ProfilePart> = buildSet {
        if (server != base.server) add(ProfilePart.SERVER)
        if (port != base.port) add(ProfilePart.PORT)
        if (sni != base.sni) add(ProfilePart.SNI)
        if (path != base.path) add(if (owned.transportField == TransportField.SERVICE) ProfilePart.SERVICE else ProfilePart.PATH)
        if (mode != base.mode) add(ProfilePart.MODE)
        if (fingerprint != base.fingerprint || utlsDisabled != base.utlsDisabled) add(ProfilePart.FINGERPRINT)
        if (certificate != base.certificate) add(ProfilePart.CERTIFICATE)
    }

    fun restore(part: ProfilePart, base: ProfileDraft): ProfileDraft = when (part) {
        ProfilePart.NAME -> copy(name = base.name)
        ProfilePart.RUN_MODE -> copy(modeOverride = base.modeOverride)
        ProfilePart.SERVER -> copy(server = base.server)
        ProfilePart.PORT -> copy(port = base.port)
        ProfilePart.SNI -> copy(sni = base.sni)
        ProfilePart.PATH, ProfilePart.SERVICE -> copy(path = base.path)
        ProfilePart.MODE -> copy(mode = base.mode)
        ProfilePart.FINGERPRINT -> copy(fingerprint = base.fingerprint, utlsDisabled = base.utlsDisabled)
        ProfilePart.CERTIFICATE -> copy(certificate = base.certificate)
        ProfilePart.DNS -> copy(dnsPolicy = base.dnsPolicy, dnsRows = base.dnsRows)
        ProfilePart.EXTENSIONS -> copy(extensions = base.extensions)
        ProfilePart.SELECTION, ProfilePart.OTHER_EXITS, ProfilePart.OUTBOUND, ProfilePart.SOURCE -> this
    }

    companion object {
        fun validTlsName(value: String): Boolean =
            value.isBlank() || PolicyDestinationAddress.normalize(value.trim()) != null

        fun validPath(value: String): Boolean = value.none { it.isISOControl() || it.isWhitespace() } &&
            !value.contains("://") &&
            '#' !in value
    }
}
