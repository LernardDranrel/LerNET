package app.lernet.config.redact

/**
 * One instance belongs to one ordered stream. A log callback and a rotated file can each begin in
 * the middle of a private value. Keep only the delimiters, never the complete record or document.
 */
class JournalRedactor {
    private var pem = false
    private var waiting = false
    private var depth = 0
    private var quote: Char? = null
    private var slashes = 0
    private var delimiterSlashes = 0
    private var boundary = ""
    private val continuing get() = waiting || depth > 0 || quote != null

    /** Do not use a process-global cursor. Different engines can interleave unrelated log lines. */
    @Synchronized
    fun record(text: String): String {
        if ('\n' !in text && '\r' !in text) return consume(text)
        return text.lineSequence().joinToString("\n") { consume(it) }
    }

    /** Omitted bytes still affect what may safely be emitted at the start of the visible tail. */
    internal fun consume(raw: String, emit: Boolean = true, fragment: Boolean = false): String {
        val window = if (boundary.isEmpty()) raw else boundary + raw
        val inKey = scanKey(window)
        val before = continuing
        if (before || maySpanRecords(window)) {
            scanValues(SecretRedactor.normaliseLabels(if (before) raw else window))
        }
        // The archive passes fragments only for oversized, entirely omitted records. Retain at
        // most one marker across their byte boundary, and discard it at the next newline.
        boundary = if (fragment) window.takeLast(BOUNDARY) else ""
        return when {
            !emit -> ""
            inKey || before || continuing -> "***"
            else -> SecretRedactor.redact(raw)
        }
    }

    /**
     * A native line like "[proxy]: example.net:443" cannot open a multiline value.
     * Only skip the second pass for continuation state. Every emitted line still goes
     * through the full secret filter, including simple key=value records.
     */
    private fun maySpanRecords(text: String): Boolean {
        val separator = text.indexOfFirst { it == ':' || it == '=' }
        if (separator < 0) return false
        var waitingForValue = true
        for (i in separator + 1 until text.length) {
            when (val c = text[i]) {
                '"', '\'', '[', '{', '\\' -> return true
                ':', '=' -> waitingForValue = true
                else -> if (!c.isWhitespace()) waitingForValue = false
            }
        }
        return waitingForValue
    }

    private fun scanKey(text: String): Boolean {
        var hidden = pem
        if ("-----" in text) {
            for (marker in keyMarker.findAll(text)) {
                pem = marker.groupValues[1] == "BEGIN"
                hidden = true
            }
        }
        return hidden
    }

    private fun scanValues(text: String) {
        var index = 0
        while (index < text.length) {
            if (!continuing) {
                index = SecretRedactor.nextValue(text, index) ?: break
                waiting = true
            } else {
                val next = text[index++]
                if (next == '\\') {
                    slashes++
                    continue
                }
                val prefix = slashes
                slashes = 0
                when {
                    quote != null -> quoted(next, prefix)
                    waiting && next.isWhitespace() && prefix == 0 -> Unit
                    else -> value(next, prefix)
                }
            }
        }
    }

    private fun quoted(next: Char, prefix: Int) {
        // An ordinary JSON delimiter has zero slashes and closes on an even run. Each additional
        // encoding layer doubles the run plus one. An embedded quote cannot close the outer value.
        val stride = 2L * (delimiterSlashes + 1L)
        if (next == quote && prefix.toLong() % stride == delimiterSlashes.toLong()) quote = null
    }

    private fun value(next: Char, prefix: Int) {
        waiting = false
        when (next) {
            '"', '\'' -> {
                delimiterSlashes = prefix
                quote = next
            }
            '[', '{' -> depth++
            ']', '}' -> if (depth > 0) depth--
        }
    }

    private companion object {
        const val BOUNDARY = 256
        val keyMarker = Regex("""-----(BEGIN|END) (?:[A-Z0-9]{1,32} ){0,6}PRIVATE KEY-----""")
    }
}
