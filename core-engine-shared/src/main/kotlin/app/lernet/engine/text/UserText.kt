package app.lernet.engine.text

import app.lernet.config.redact.SecretRedactor

/**
 * The only way an exception reaches the screen (Android and Windows alike).
 *
 * Raw exception text («Required value was null.», «connect timed out», class names) never goes to the
 * UI: the technical details are written to the journal through [logger], and the person gets a plain
 * A system or parser message can also contain Cyrillic and echo the input. Mask sensitive values first.
 */
object UserText {
    /** Platform journal hook; set once at startup (LerNetLog on Android, the core journal on Windows). */
    @Volatile var logger: (context: String, error: Throwable) -> Unit = { _, _ -> }

    /** Candidate for display after redaction, not a way to establish where a sentence came from. */
    fun isOurs(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        if (text.none { it in 'А'..'я' || it == 'ё' || it == 'Ё' }) return false
        val technical = listOf("Exception", "java.", "kotlin.", "Throwable", "null.", "at app.", "Caused by")
        return technical.none { it in text }
    }

    private fun sentence(raw: String?): String? = raw?.let(SecretRedactor::redact)?.takeIf(::isOurs)

    /** Plain reason for well-known system failures, or null. Walks the cause chain. */
    fun reason(error: Throwable?): String? {
        var current = error
        var depth = 0
        while (current != null && depth < 8) {
            when (current.javaClass.name) {
                "java.net.SocketTimeoutException", "java.util.concurrent.TimeoutException",
                "kotlinx.coroutines.TimeoutCancellationException", "java.net.http.HttpTimeoutException",
                "java.net.http.HttpConnectTimeoutException" -> return "время ожидания истекло"
                "java.net.UnknownHostException" -> return "адрес сервера не найден"
                "java.net.ConnectException" -> return "сервер не принимает подключение"
                "java.net.NoRouteToHostException" -> return "нет пути до сервера"
                "java.net.PortUnreachableException" -> return "сервер не принимает подключение"
                "javax.net.ssl.SSLHandshakeException", "javax.net.ssl.SSLException",
                "javax.net.ssl.SSLPeerUnverifiedException" -> return "защищённое соединение не установилось"
                "java.nio.file.AccessDeniedException", "java.lang.SecurityException" -> return "нет доступа"
                "java.io.FileNotFoundException", "java.nio.file.NoSuchFileException" -> return "файл не найден"
                "java.net.SocketException" -> return "соединение прервалось"
                "java.io.EOFException" -> return "соединение прервалось"
            }
            current = current.cause.takeIf { it !== current }
            depth++
        }
        return null
    }

    /**
     * Sentence for the screen. [fallback] is used when the error is not ours and has no known reason.
     * Example: `UserText.of(error, "Не удалось проверить канал")`.
     */
    fun of(error: Throwable?, fallback: String): String {
        if (error != null) logger(fallback, error)
        return sentence(error?.message) ?: reason(error)?.replaceFirstChar { it.uppercase() } ?: SecretRedactor.redact(fallback)
    }

    /** «Импорт не выполнен: время ожидания истекло» or just «Импорт не выполнен». */
    fun withReason(prefix: String, error: Throwable?): String {
        if (error != null) logger(prefix, error)
        val lead = SecretRedactor.redact(prefix)
        val detail = sentence(error?.message) ?: reason(error)
        return if (detail == null) "$lead." else "$lead: ${detail.trimEnd('.')}"
    }

    /** For strings already taken out of an exception elsewhere (probe results, core replies). */
    fun clean(raw: String?, fallback: String): String = sentence(raw) ?: SecretRedactor.redact(fallback)
}
