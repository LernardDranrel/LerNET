package app.lernet.config.parse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class GuessedMode {
    VLESS,
    JSON_PASTE,
    JSON_URL,
    SUBSCRIPTION,
}

enum class SoftHint {
    NONE,
    MAYBE_SUBSCRIPTION,
}

data class ImportGuess(
    val mode: GuessedMode? = null,
    val soft: SoftHint = SoftHint.NONE,
    val needsFetch: Boolean = false,
    val document: Boolean = false,
) {
    companion object {
        val EMPTY = ImportGuess()
    }
}

object ImportHint {
    private val json = Json { ignoreUnknownKeys = true }

    fun detect(text: String): ImportGuess {
        val trimmed = text.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return ImportGuess.EMPTY
        return fromUrl(trimmed)
            ?: fromJson(trimmed)
            ?: fromVless(trimmed)
            ?: fromBase64(trimmed)
            ?: ImportGuess(mode = null, soft = SoftHint.MAYBE_SUBSCRIPTION)
    }

    fun classifyFetched(contentType: String?, body: String): ImportGuess {
        val type = contentType.orEmpty().lowercase()
        val trimmed = body.trim()
        val jsonBody = type.contains("json") || trimmed.startsWith("{") || trimmed.startsWith("[")
        return if (jsonBody) {
            ImportGuess(GuessedMode.JSON_URL, SoftHint.NONE)
        } else {
            ImportGuess(GuessedMode.SUBSCRIPTION, SoftHint.MAYBE_SUBSCRIPTION)
        }
    }

    fun isHttpUrl(text: String): Boolean {
        val trimmed = text.trim()
        val http = trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        return http && trimmed.none { it.isWhitespace() || it.isISOControl() || it == '\\' } &&
            trimmed.substringAfter("://").firstOrNull()?.let { it !in "/?#" } == true && trimmed.toHttpUrlOrNull() != null
    }

    /** Share links of any supported protocol: one link, or several (a pasted list = a subscription document). */
    private fun fromVless(text: String): ImportGuess? {
        val count = ShareLinkParser.countLinks(text)
        if (count == 0) return null
        if (count == 1 && ShareLinkParser.isShareLink(text) && !text.contains('\n')) {
            return ImportGuess(GuessedMode.VLESS, SoftHint.NONE)
        }
        if (count > 1 || text.contains('\n')) {
            return ImportGuess(GuessedMode.SUBSCRIPTION, SoftHint.NONE, document = true)
        }
        return null
    }

    private fun fromJson(text: String): ImportGuess? {
        if (!text.startsWith("{") && !text.startsWith("[")) return null
        val parsed = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val matches = when (parsed) {
            is JsonArray -> parsed.any { it is JsonObject && "type" in it }
            is JsonObject -> "type" in parsed || parsed["outbounds"] is JsonArray
            else -> false
        }
        if (!matches) return null
        return ImportGuess(GuessedMode.JSON_PASTE, SoftHint.NONE)
    }

    private fun fromUrl(text: String): ImportGuess? {
        if (!isHttpUrl(text)) return null
        val path = text.substringBefore('?').substringBefore('#')
        if (path.endsWith(".json", ignoreCase = true)) {
            return ImportGuess(GuessedMode.JSON_URL, SoftHint.NONE)
        }
        return ImportGuess(mode = null, soft = SoftHint.NONE, needsFetch = true)
    }

    private fun fromBase64(text: String): ImportGuess? {
        val decoded = SubscriptionParser.decodeMaybeBase64(text)
        if (decoded == text || ShareLinkParser.countLinks(decoded) == 0) return null
        return ImportGuess(GuessedMode.SUBSCRIPTION, SoftHint.NONE, document = true)
    }
}
