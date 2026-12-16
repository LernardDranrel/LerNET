package app.lernet.engine.compile

import app.lernet.config.model.OutboundTls
import app.lernet.config.model.ServerCertificate
import app.lernet.routing.policy.PolicyDestinationAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

enum class TransportField(val jsonKey: String) {
    NONE(""),
    PATH("path"),
    SERVICE("service_name");

    companion object {
        fun forType(type: String): TransportField = when (type.lowercase()) {
            "grpc" -> SERVICE
            "http", "ws", "httpupgrade", "xhttp", "splithttp" -> PATH
            else -> NONE
        }
    }
}

/** Match the host that validation accepted. Keep an IPv6 literal in the user's compact spelling. */
internal fun editedHost(raw: String): String {
    val host = raw.trim()
    return if (':' in host) host else PolicyDestinationAddress.normalize(host) ?: host
}

data class OwnedOutbound(
    val server: String = "",
    val port: String = "",
    val sni: String = "",
    val path: String = "",
    val mode: String = "",
    val reality: String = REALITY_ABSENT,
    val hasTransport: Boolean = false,
    val transportType: String = "",
    val xmuxConcurrency: String = "",
    /** A TLS server name is relevant even when the protocol cannot use uTLS. */
    val hasTls: Boolean = false,
    /** uTLS fingerprint written in the profile; "" = LerNET's default ([TlsHandshake.DEFAULT_FINGERPRINT]). */
    val fingerprint: String = "",
    val protocol: String = "",
    val certificate: ServerCertificate? = null,
    val supportsPin: Boolean = false,
    val utlsDisabled: Boolean = false,
    val inactiveTls: Boolean = false,
    val goTlsEngine: Boolean = true,
) {
    fun accepts(choice: ServerCertificate?): Boolean = when {
        choice == certificate -> true
        !hasTls -> false
        certificate?.check == ServerCertificate.Check.PUBLIC_KEYS || certificate?.check == ServerCertificate.Check.INVALID_KEYS -> false
        choice == null -> true
        else -> supportsPin && choice.sha256 != null
    }

    val transportField: TransportField get() = TransportField.forType(transportType)
    val supportsFingerprint: Boolean get() = hasTls && goTlsEngine && OutboundTls.supportsFingerprint(protocol)
    val canDisableUtls: Boolean get() = supportsFingerprint && reality != REALITY_PRESENT
    companion object {
        const val REALITY_PRESENT = "present"
        const val REALITY_ABSENT = "absent"
    }
}

object OutboundPatch {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(singBoxJson: String): OwnedOutbound {
        val root = parse(singBoxJson) ?: return OwnedOutbound()
        val tls = root["tls"] as? JsonObject
        val transport = root["transport"] as? JsonObject
        val xmux = transport?.get("xmux") as? JsonObject
        val type = transport?.let { text(it, "type") }.orEmpty()
        val active = OutboundTls.enabled(tls)
        val reality = if (active && OutboundTls.realityEnabled(tls)) {
            OwnedOutbound.REALITY_PRESENT
        } else {
            OwnedOutbound.REALITY_ABSENT
        }
        return OwnedOutbound(
            server = text(root, "server"),
            port = text(root, "server_port"),
            sni = tls?.let { text(it, "server_name") }.orEmpty(),
            path = transport?.let { text(it, TransportField.forType(type).jsonKey) }.orEmpty(),
            mode = transport?.let { text(it, "mode") }.orEmpty(),
            reality = reality,
            hasTransport = transport != null,
            transportType = type,
            xmuxConcurrency = xmux?.let { text(it, "max_connections").ifBlank { text(it, "max_concurrency") } }.orEmpty(),
            hasTls = active,
            fingerprint = (tls?.get("utls") as? JsonObject)?.let { text(it, "fingerprint") }.orEmpty(),
            protocol = text(root, "type"),
            certificate = ServerCertificate.read(root),
            supportsPin = ServerCertificate.supportsPin(root),
            utlsDisabled = OutboundTls.disabledUtls(tls),
            inactiveTls = tls != null && !active,
            goTlsEngine = OutboundTls.goEngine(tls),
        )
    }

    /** Unchanged preserves the original block, including unknown vendor options. */
    sealed interface FingerprintEdit {
        data object Unchanged : FingerprintEdit
        data object Disable : FingerprintEdit
        class Use(val name: String) : FingerprintEdit
    }

    fun write(
        singBoxJson: String,
        server: String,
        port: Int,
        sni: String,
        path: String,
        mode: String,
        fingerprint: FingerprintEdit = FingerprintEdit.Unchanged,
    ): String {
        val root = parse(singBoxJson) ?: return singBoxJson
        val next = root.toMutableMap()
        if (text(root, "server") != server) next["server"] = JsonPrimitive(editedHost(server))
        next["server_port"] = JsonPrimitive(port)
        val tls = root["tls"] as? JsonObject
        if (tls != null && OutboundTls.enabled(tls)) {
            if (sni != text(tls, "server_name")) {
                next["tls"] = JsonObject(
                    tls.toMutableMap().apply {
                        if (sni.isBlank()) remove("server_name") else put("server_name", JsonPrimitive(editedHost(sni)))
                    }
                )
            }
            if (fingerprint != FingerprintEdit.Unchanged &&
                OutboundTls.supportsFingerprint(text(root, "type")) &&
                OutboundTls.goEngine(tls)
            ) {
                require(fingerprint != FingerprintEdit.Disable || !OutboundTls.realityEnabled(tls))
                writeFingerprint(next, fingerprint)
            }
        }
        writeTransport(root, next, path, mode)
        return JsonObject(next).toString()
    }

    /** Clearing a pin restores ordinary TLS. The editor never writes insecure=true. */
    internal fun changeCertificate(raw: String, choice: ServerCertificate?): String {
        val root = requireNotNull(parse(raw))
        require(read(raw).accepts(choice))
        val tls = root.getValue("tls") as JsonObject
        val updated = root.toMutableMap()
        updated["tls"] = JsonObject(tls - "insecure")
        if (choice == null) {
            updated.remove(ServerCertificate.FIELD)
        } else {
            updated[ServerCertificate.FIELD] = choice.encode()
        }
        return JsonObject(updated).toString()
    }

    private fun writeFingerprint(next: MutableMap<String, JsonElement>, edit: FingerprintEdit) {
        val tls = next["tls"] as? JsonObject ?: return
        val utls = (tls["utls"] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        when (edit) {
            FingerprintEdit.Unchanged -> return
            FingerprintEdit.Disable -> utls["enabled"] = JsonPrimitive(false)
            is FingerprintEdit.Use -> {
                val name = edit.name.trim().lowercase()
                utls["enabled"] = JsonPrimitive(true)
                if (name.isBlank()) utls.remove("fingerprint") else utls["fingerprint"] = JsonPrimitive(name)
            }
        }
        val tlsNext = tls.toMutableMap()
        tlsNext["utls"] = JsonObject(utls)
        next["tls"] = JsonObject(tlsNext)
    }

    private fun writeTransport(
        root: JsonObject,
        next: MutableMap<String, JsonElement>,
        path: String,
        mode: String,
    ) {
        val transport = root["transport"] as? JsonObject ?: return
        val type = text(transport, "type")
        val field = TransportField.forType(type)
        val transportNext = transport.toMutableMap().apply {
            if (field != TransportField.NONE && path != text(transport, field.jsonKey)) {
                if (path.isEmpty()) remove(field.jsonKey) else put(field.jsonKey, JsonPrimitive(path))
            }
            if (type in setOf("xhttp", "splithttp") && mode != text(transport, "mode")) {
                if (mode.isBlank()) remove("mode") else put("mode", JsonPrimitive(mode))
            }
        }
        next["transport"] = JsonObject(transportNext)
    }

    private fun parse(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()

    private fun text(obj: JsonObject?, key: String): String =
        (obj?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
}
