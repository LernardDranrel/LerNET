package app.lernet.config.model

import java.net.IDN
import java.net.URI
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
data class FolderBoost(
    val enabled: Boolean = false,
    val preferSameCountry: Boolean = true,
    val services: List<BoostService> = emptyList(),
    // Existing folders with named services keep their former scope until enabled explicitly.
    val discoverOtherDomains: Boolean = services.isEmpty(),
) {
    val discoversDomains: Boolean get() = services.isEmpty() || discoverOtherDomains

    fun validationError(): String? {
        if (services.size > MAX_SERVICES) return "В папке можно настроить до $MAX_SERVICES сервисов."
        val ids = HashSet<String>()
        val domains = HashSet<String>()
        for (service in services) {
            if (!ids.add(service.id) || !service.valid()) return "Проверьте название, домены и HTTPS-адрес проверки."
            if (service.domains.any { !domains.add(it) }) return "Один домен может принадлежать только одному сервису."
        }
        return null
    }

    companion object {
        const val MAX_SERVICES = 24
    }
}

@Serializable
data class BoostService(
    val id: String,
    val name: String,
    val domains: List<String>,
    val probeUrl: String,
) {
    fun valid(): Boolean = draft(id, name, domains.joinToString("\n"), probeUrl) == this

    companion object {
        private val localSuffixes = setOf("local", "localhost", "internal", "lan", "home", "arpa", "onion")

        fun observedDomain(value: String): String? = domain(value)?.takeUnless {
            it.substringAfterLast('.') in localSuffixes
        }

        fun draft(id: String, name: String, domains: String, probeUrl: String): BoostService? {
            val label = name.trim().takeIf { it.isNotEmpty() && it.length <= 80 && it.none(Char::isISOControl) } ?: return null
            if (id.isBlank() || id.length > 80 || id.any(Char::isISOControl) || domains.length > 4096) return null
            val hosts = domains.split(Regex("[\\s,]+")).filter(String::isNotBlank)
                .map { domain(it) ?: return null }.distinct()
            if (hosts.isEmpty() || hosts.size > 24) return null
            val url = probeUrl.trim().ifEmpty { "https://${hosts.first()}/" }
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val host = domain(uri.host ?: return null) ?: return null
            if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
                uri.port !in setOf(-1, 443) || url.length > 512 || hosts.none { host == it || host.endsWith(".$it") }
            ) return null
            val path = URI(uri.toASCIIString()).rawPath.ifEmpty { "/" }
            val authority = host + if (uri.port == 443) ":443" else ""
            return BoostService(id, label, hosts, "https://$authority$path")
        }

        private fun domain(value: String): String? {
            val ascii = runCatching { IDN.toASCII(value.trimEnd('.'), IDN.USE_STD3_ASCII_RULES) }.getOrNull()
                ?.lowercase(Locale.ROOT) ?: return null
            return ascii.takeIf { it.length <= 253 && '.' in it && it.substringAfterLast('.').any(Char::isLetter) &&
                it.split('.').all { part -> part.length in 1..63 && part.all { c -> c.isLetterOrDigit() || c == '-' } }
            }
        }
    }
}
