package app.lernet.config.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The profile comparison, editor and assembler must agree on which TLS client is active. */
object OutboundTls {
    private val browserClients = setOf("vless", "vmess", "trojan", "anytls", "http")

    fun supportsFingerprint(protocol: String?): Boolean = protocol in browserClients

    fun enabled(block: JsonObject?): Boolean = block?.get("enabled") == JsonPrimitive(true)

    fun goEngine(tls: JsonObject?): Boolean =
        tls?.get("engine") == null || tls["engine"] == JsonPrimitive("") || tls["engine"] == JsonPrimitive("go")

    fun realityEnabled(tls: JsonObject?): Boolean = enabled(tls?.get("reality") as? JsonObject)

    fun disabledUtls(tls: JsonObject?): Boolean = (tls?.get("utls") as? JsonObject)?.let { !enabled(it) } == true
}
