package app.lernet.engine

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/**
 * Even a missing exit echoes the profile's tag. A GET failure may contain the entire URL,
 * including its query. Only fixed diagnostic descriptions may reach the crash trail or UI.
 */
internal object ProbeFailure {
    private val httpStatus = Regex("""HTTP [1-5][0-9]{2}""")
    private val known = setOf(
        "command server not ready", "invalid probe timeout", "context canceled", "context deadline exceeded",
        "i/o timeout", "certificate verification failed", "TLS certificate verification failed",
        "HTTPS certificate verification failed", "dns lookup failed", "tls handshake failed",
        "connection interrupted", "connection refused", "network is unreachable", "dial failed", "request failed",
    )

    fun clean(error: Throwable): Throwable {
        val message = error.message.orEmpty()
        val safe = when {
            message in known || httpStatus.matches(message) -> message
            message.startsWith(CommandSession.MISSING_EXIT) -> CommandSession.MISSING_EXIT
            error is LinkageError -> "native control unavailable"
            error is SocketTimeoutException -> "i/o timeout"
            error is UnknownHostException -> "dns lookup failed"
            error is SSLHandshakeException -> "tls handshake failed"
            else -> detail(message)
        }
        if (safe == message && error.cause == null && error.suppressed.isEmpty()) return error
        return IOException(safe).apply { stackTrace = error.stackTrace }
    }

    private fun detail(message: String): String = when {
        message.endsWith("context deadline exceeded") -> "context deadline exceeded"
        message.endsWith("timeout", ignoreCase = true) -> "i/o timeout"
        message.endsWith("connection refused", ignoreCase = true) -> "connection refused"
        message.endsWith("network is unreachable", ignoreCase = true) -> "network is unreachable"
        message.endsWith("no such host", ignoreCase = true) -> "dns lookup failed"
        "x509:" in message || message.contains("certificate verification failed", ignoreCase = true) ->
            "certificate verification failed"
        "tls:" in message -> "tls handshake failed"
        else -> "request failed"
    }
}
