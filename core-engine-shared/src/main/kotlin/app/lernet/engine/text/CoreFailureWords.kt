package app.lernet.engine.text

/** Match transport failures in priority order on both platforms. A TLS handshake is a TLS failure. */
object CoreFailureWords {
    const val START_FAILED = "VPN не запустился"

    enum class Kind(val title: String, private vararg val markers: String) {
        TLS("Защищённое соединение не установилось", "tls", "certificate", "x509", "ssl"),
        HANDSHAKE("Сервер не принял подключение", "handshake"),
        RESET("Соединение прервалось", "connection reset", "broken pipe", "eof"),
        TIMEOUT("Сервер не ответил вовремя", "timeout", "i/o deadline", "deadline exceeded"),
        DIAL("Сервер не принимает подключение", "dial", "connect:", "network is unreachable", "no route"),
        OTHER(START_FAILED),
        ;

        internal fun matches(lower: String): Boolean = markers.any { it in lower }
    }

    fun classify(raw: String): Kind {
        val lower = raw.lowercase()
        return Kind.entries.firstOrNull { it.matches(lower) } ?: Kind.OTHER
    }

    fun title(raw: String): String = classify(raw).title
}
