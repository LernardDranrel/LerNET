package app.lernet.config.model

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Hysteria 2 pins the DER leaf. A hash of the public key would mean a different trust decision. */
@ConsistentCopyVisibility
data class ServerCertificate private constructor(
    val check: Check,
    val sha256: String? = null,
    val publicKeys: List<String> = emptyList(),
) {
    enum class Check { PIN_AND_CHAIN, PIN_ONLY, PUBLIC_KEYS, UNVERIFIED, INVALID, INVALID_KEYS }

    override fun toString(): String = "ServerCertificate($check)"

    fun encode(): JsonObject = buildJsonObject {
        put("sha256", requireNotNull(sha256))
        put("pin_only", check == Check.PIN_ONLY)
    }

    companion object {
        const val FIELD = "lernet_certificate"
        const val ERROR = "Проверьте pinSHA256. Нужен один отпечаток сертификата из 64 шестнадцатеричных цифр."
        const val PUBLIC_KEY_FIELD = "certificate_public_key_sha256"
        const val PUBLIC_KEY_ERROR = "Проверьте отпечатки открытых ключей. Для каждого нужен SHA-256 в Base64."
        private val hex = Regex("[0-9a-fA-F]{64}")
        private val pairs = Regex("[0-9a-fA-F]{2}([:-])[0-9a-fA-F]{2}(?:\\1[0-9a-fA-F]{2}){30}")
        private val invalid = ServerCertificate(Check.INVALID)
        private val fields = setOf("sha256", "pin_only")
        private val yes = JsonPrimitive(true)
        private val no = JsonPrimitive(false)

        fun supportsPin(root: JsonObject): Boolean {
            val tls = root["tls"] as? JsonObject ?: return false
            return root["type"] == JsonPrimitive("hysteria2") && compatible(tls)
        }

        fun fromLink(raw: String, pinOnly: Boolean): ServerCertificate? {
            val value = when {
                hex.matches(raw) -> raw
                pairs.matches(raw) -> raw.replace(":", "").replace("-", "")
                else -> return null
            }
            return ServerCertificate(if (pinOnly) Check.PIN_ONLY else Check.PIN_AND_CHAIN, value.lowercase())
        }

        /** Only parse affected profiles on a subscription preview, which can contain thousands of entries. */
        fun read(raw: String): ServerCertificate? {
            if (FIELD !in raw && "insecure" !in raw && PUBLIC_KEY_FIELD !in raw && "\\u" !in raw) return null
            return parse(raw)?.let(::read)
        }

        /** A removed TLS section is a change even when both configurations omit a certificate pin. */
        internal class Protection(val active: Boolean, val certificate: ServerCertificate?)

        internal fun protection(raw: String): Protection {
            if ("tls" !in raw && FIELD !in raw && "\\u" !in raw) return Protection(false, null)
            val root = parse(raw) ?: return Protection(false, null)
            return Protection(OutboundTls.enabled(root["tls"] as? JsonObject), read(root))
        }

        private fun parse(raw: String) = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

        fun read(root: JsonObject): ServerCertificate? {
            val tls = root["tls"] as? JsonObject
            if (FIELD !in root) return trust(tls)
            if (!supportsPin(root) || tls?.get("insecure") == yes) return invalid
            return readPin(root[FIELD] as? JsonObject ?: return invalid)
        }

        private fun readPin(pin: JsonObject): ServerCertificate? {
            val digest = (pin["sha256"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val only = pin["pin_only"] ?: no
            if (pin.keys.any { it !in fields } || only != yes && only != no) return invalid
            if (digest == null || !hex.matches(digest)) return invalid
            return fromLink(digest, only == yes)
        }

        private fun trust(tls: JsonObject?): ServerCertificate? {
            if (tls == null || !OutboundTls.enabled(tls) || OutboundTls.realityEnabled(tls)) return null
            val input = tls[PUBLIC_KEY_FIELD]
            if (input == null || input === JsonNull) return if (tls["insecure"] == yes) ServerCertificate(Check.UNVERIFIED) else null
            // The core tries one []byte before a list of []byte. [] is one empty digest, not a missing key.
            val hashes = if (input is JsonArray && input.any { it is JsonArray || it is JsonPrimitive && it.isString }) {
                input
            } else {
                listOf(input)
            }
            val keys = sortedSetOf<String>()
            for (hash in hashes) {
                val key = keyDigest(hash) ?: return ServerCertificate(Check.INVALID_KEYS)
                keys.add(key)
            }
            return ServerCertificate(Check.PUBLIC_KEYS, publicKeys = keys.toList())
        }

        private fun keyDigest(hash: JsonElement): String? = when {
            hash is JsonArray -> byteDigest(hash)
            hash is JsonPrimitive && hash.isString -> base64Digest(hash.content)
            else -> null
        }

        private fun byteDigest(hash: JsonArray): String? {
            if (hash.size != 32) return null
            val bytes = ByteArray(32)
            for ((index, item) in hash.withIndex()) {
                val byte = when {
                    item === JsonNull -> 0
                    item is JsonPrimitive && !item.isString -> item.content.toIntOrNull()
                    else -> null
                }
                if (byte == null || byte !in 0..255) return null
                bytes[index] = byte.toByte()
            }
            return bytes.toHexString()
        }

        private fun base64Digest(encoded: String): String? {
            val value = encoded.replace("\r", "").replace("\n", "")
            if (value.length != 44) return null
            val bytes = try {
                Base64.getDecoder().decode(value)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return bytes.takeIf { it.size == 32 }?.toHexString()
        }

        private fun compatible(tls: JsonObject): Boolean {
            val alternate = listOf("utls", "reality", "ech").any {
                (tls[it] as? JsonObject)?.get("enabled") == yes
            }
            val engine = (tls["engine"] as? JsonPrimitive)?.content.orEmpty()
            val supported = !alternate && (engine.isEmpty() || engine == "go")
            return supported && tls["enabled"] == yes && tls["disable_sni"] != yes && tls[PUBLIC_KEY_FIELD] == null
        }
    }
}
