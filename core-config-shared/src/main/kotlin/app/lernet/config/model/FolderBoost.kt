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

    /** Deleting a final manual-only target cannot opt the owner into discovery. */
    fun withoutService(id: String): FolderBoost {
        val remaining = services.filterNot { it.id == id }
        if (remaining.size == services.size) return this
        return copy(services = remaining, enabled = enabled && (remaining.isNotEmpty() || discoversDomains))
    }
}

enum class BoostInputProblem(val hint: String) {
    NAME("Название должно содержать от 1 до 80 символов без переносов."),
    REQUIRED("Укажите хотя бы один домен."),
    TOO_LONG("Список доменов длиннее 4096 символов."),
    TOO_MANY("Укажите не больше 24 разных доменов."),
    DOMAIN("Нужны домены без порта, пути или маски, например video.example."),
    DUPLICATE("Этот домен уже указан у другого сервиса."),
    ADDRESS("Укажите HTTPS-адрес на порту 443 без логина, параметров и #."),
    FOREIGN("Адрес проверки должен принадлежать одному из доменов выше или его поддомену."),
    ADDRESS_SIZE("Сократите адрес проверки до 512 символов."),
}

class BoostServiceReview(
    val service: BoostService? = null,
    val problem: BoostInputProblem? = null,
    val hosts: List<String> = emptyList(),
    val pastedHost: String? = null,
)

@Serializable
data class BoostService(
    val id: String,
    val name: String,
    val domains: List<String>,
    val probeUrl: String,
) {
    fun valid(): Boolean = draft(id, name, domains.joinToString("\n"), probeUrl) == this
    override fun toString() = "BoostService(domains=${domains.size})"

    companion object {
        private val localSuffixes = setOf("local", "localhost", "internal", "lan", "home", "arpa", "onion")

        fun observedDomain(value: String): String? = domain(value)?.takeUnless {
            it.substringAfterLast('.') in localSuffixes
        }

        fun draft(id: String, name: String, domains: String, probeUrl: String): BoostService? =
            review(id, name, domains, probeUrl, defaultName = false).service

        /** Shared by the editor and archive validator. A pasted URL becomes a host only by a separate action. */
        fun review(
            id: String,
            name: String,
            domains: String,
            probeUrl: String,
            others: List<BoostService> = emptyList(),
            defaultName: Boolean = true,
        ): BoostServiceReview {
            val parsed = reviewDomains(domains)
            if (parsed.problem != null) return parsed
            val hosts = parsed.hosts
            val label = name.trim().ifEmpty { if (defaultName) hosts.first() else "" }
            return when {
                others.any { it.id != id && it.domains.any(hosts::contains) } ->
                    BoostServiceReview(problem = BoostInputProblem.DUPLICATE, hosts = hosts)
                !validLabel(label) || !validLabel(id) ->
                    BoostServiceReview(problem = BoostInputProblem.NAME, hosts = hosts)
                else -> reviewAddress(id, label, hosts, probeUrl.trim().ifEmpty { "https://${hosts.first()}/" })
            }
        }

        private fun validLabel(value: String) = value.isNotBlank() && value.length <= 80 && value.none(Char::isISOControl)

        private fun reviewDomains(domains: String): BoostServiceReview {
            if (domains.length > 4096) return BoostServiceReview(problem = BoostInputProblem.TOO_LONG)
            val hosts = linkedSetOf<String>()
            for (part in domains.split(Regex("[\\s,]+"))) {
                if (part.isBlank()) continue
                val host = domain(part) ?: return BoostServiceReview(
                    problem = BoostInputProblem.DOMAIN,
                    pastedHost = pastedDomain(domains.trim())
                )
                hosts += host
                if (hosts.size > 24) return BoostServiceReview(problem = BoostInputProblem.TOO_MANY)
            }
            return BoostServiceReview(
                hosts = hosts.toList(),
                problem = if (hosts.isEmpty()) BoostInputProblem.REQUIRED else null
            )
        }

        private fun reviewAddress(id: String, label: String, hosts: List<String>, url: String): BoostServiceReview {
            fun issue(problem: BoostInputProblem) = BoostServiceReview(problem = problem, hosts = hosts)
            if (url.length > 512) return issue(BoostInputProblem.ADDRESS_SIZE)
            val uri = runCatching { URI(url) }.getOrNull()
            val host = uri?.takeIf(::isProbe)?.let(::authorityHost) ?: return issue(BoostInputProblem.ADDRESS)
            if (hosts.none { host == it || host.endsWith(".$it") }) return issue(BoostInputProblem.FOREIGN)
            val address = probeAddress(uri, host)
            return when {
                address == null -> issue(BoostInputProblem.ADDRESS)
                address.length > 512 -> issue(BoostInputProblem.ADDRESS_SIZE)
                else -> BoostServiceReview(BoostService(id, label, hosts, address), hosts = hosts)
            }
        }

        private fun isProbe(uri: URI) = uri.scheme.equals("https", true) && uri.rawQuery == null && uri.rawFragment == null

        private fun probeAddress(uri: URI, host: String): String? {
            val path = runCatching { URI(uri.toASCIIString()).rawPath.ifEmpty { "/" } }.getOrNull() ?: return null
            val authority = host + if (uri.rawAuthority.endsWith(":443")) ":443" else ""
            return "https://$authority$path"
        }

        // java.net.URI.host is null for a Unicode hostname, including its user/port accessors.
        // Validate the entire raw authority ourselves before normalizing the IDN.
        private fun authorityHost(uri: URI): String? {
            val authority = uri.rawAuthority?.removeSuffix(":443") ?: return null
            if (authority.any { it in "@:%[]\\" }) return null
            return domain(authority)
        }

        private fun pastedDomain(value: String): String? {
            val link = runCatching { URI(value) }.getOrNull() ?: return null
            if (!link.scheme.equals("https", true) && !link.scheme.equals("http", true)) return null
            return authorityHost(link)
        }

        private fun domain(value: String): String? {
            val ascii = runCatching { IDN.toASCII(value.trimEnd('.'), IDN.USE_STD3_ASCII_RULES) }.getOrNull()
                ?.lowercase(Locale.ROOT) ?: return null
            return ascii.takeIf {
                it.length <= 253 &&
                    '.' in it &&
                    it.substringAfterLast('.').any(Char::isLetter) &&
                    it.split('.').all { part -> part.length in 1..63 && part.all { c -> c.isLetterOrDigit() || c == '-' } }
            }
        }
    }
}
