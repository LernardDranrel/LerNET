package app.lernet.engine

import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.policy.BlockingDetector
import app.lernet.engine.policy.BlockingSign

/** Each cause owns the stable journal code, display text and decision to retry. */
sealed class ConnectionCause(
    private val title: String,
    internal val stopTag: String,
    private val retryable: Boolean = false,
    private val description: String? = null,
) {
    data object UserDisconnected : ConnectionCause("Отключено", "user")

    data object NoActiveProfile : ConnectionCause("Конфиг не выбран", "no-profile")

    data class InvalidRouteTree(val details: List<String>) :
        ConnectionCause("Ошибка в правилах", "invalid-route", description = problems(details))

    data class InvalidConfig(val details: List<String>) :
        ConnectionCause("Ошибка в конфиге", "invalid-config", description = problems(details))

    data object EngineUnavailable :
        ConnectionCause("Модуль VPN не загрузился", "engine-unavailable", description = "Для запуска VPN нужен модуль libbox")

    data object VpnPermissionDenied : ConnectionCause("Нет разрешения на VPN", "vpn-permission")

    data class EngineStartFailed(val detail: String) :
        ConnectionCause("VPN не запустился", "engine-start", description = detail)

    data class TlsFailure(val detail: String) :
        ConnectionCause("Защищённое соединение не установилось", "tls", retryable = true, description = detail)

    data class HandshakeFailure(val detail: String) :
        ConnectionCause("Сервер не принял подключение", "handshake", retryable = true, description = detail)

    data class ConnectionReset(val detail: String) :
        ConnectionCause("Соединение прервалось", "reset", retryable = true, description = detail)

    data class DialFailure(val detail: String) :
        ConnectionCause("Сервер не принимает подключение", "dial", retryable = true, description = detail)

    data class DialTimeout(val timeoutSeconds: Int) :
        ConnectionCause("Сервер не ответил вовремя", "dial-timeout", retryable = true, description = "Ждали $timeoutSeconds с")

    data class WatchdogTimeout(val silentForSeconds: Int) :
        ConnectionCause(
            "Данные не идут",
            "watchdog",
            retryable = true,
            description = "$silentForSeconds с без прироста трафика и успешных ответов DNS",
        )

    data class TunnelHealthFailed(val detail: String) :
        ConnectionCause("Интернет через VPN не открывается", "tunnel-health", retryable = true, description = detail)

    /** The passive detector saw a known filter pattern on ordinary traffic. */
    data class BlockingSuspected(val sign: BlockingSign) :
        ConnectionCause(
            "Похоже на блокировку",
            "blocking-" + sign.name.lowercase(),
            retryable = true,
            description = BlockingDetector.message(sign),
        )

    data class DnsStalled(val silentForSeconds: Int) :
        ConnectionCause(
            "Адреса сайтов не находятся",
            "dns",
            retryable = true,
            description = "За $silentForSeconds с нет успешных ответов DNS. Нужен перезапуск модуля VPN",
        )

    data class DnsUnreachable(val silentForSeconds: Int) :
        ConnectionCause(
            "Адреса сайтов не находятся",
            "dns",
            retryable = true,
            description = "За $silentForSeconds с после перезапуска модуля VPN нет успешных ответов DNS",
        )

    data class ConnectTimeout(val timeoutSeconds: Int) :
        ConnectionCause(
            "Подключение заняло слишком много времени",
            "connect-timeout",
            retryable = true,
            description = "Не удалось установить соединение за $timeoutSeconds с",
        )

    data class OutboundUnreachable(val detail: String) :
        ConnectionCause("Сервер недоступен", "outbound", retryable = true, description = detail)

    data class ReconnectExhausted(val attempts: Int, val last: ConnectionCause) :
        ConnectionCause(
            "Переподключиться не удалось",
            "reconnect-exhausted",
            description = "$attempts ${attemptsWord(attempts)}. ${last.labelRu()}",
        )

    data class FailoverExhausted(val groupName: String) :
        ConnectionCause(
            "Не удалось подобрать резерв",
            "failover-exhausted",
            description = groupName.trim().takeIf { it.isNotEmpty() && it != "?" }?.let { "Папка «$it»" },
        )

    data object ServiceRevoked : ConnectionCause("Система отозвала VPN", "revoked")

    fun titleRu(): String = title

    fun technicalDetail(): String? = description?.takeIf { it.isNotBlank() }?.let(SecretRedactor::redact)

    fun labelRu(): String = technicalDetail()?.let { "$title: $it" } ?: title

    fun isRetryable(): Boolean = retryable

    // A snapshot or event may be logged indirectly. Never interpolate a raw exception or profile here.
    final override fun toString(): String = "ConnectionCause($stopTag)"
}

private fun problems(details: List<String>) = details.filter { it.isNotBlank() }.joinToString("\n")

private fun attemptsWord(count: Int) = when {
    count % 100 in 11..14 -> "попыток"
    count % 10 == 1 -> "попытка"
    count % 10 in 2..4 -> "попытки"
    else -> "попыток"
}
