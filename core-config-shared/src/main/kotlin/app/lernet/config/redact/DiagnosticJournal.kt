package app.lernet.config.redact

/**
 * Admission of one automatic journal line.
 * In: a known level, a known event, and only fields the caller already has.
 * Out: the line to write, or null when an identical repeat is held.
 * A stored level outside info/debug/error is warn, the same rule as the existing setting help.
 * An unknown event or an unknown wire key is refused: nothing from that line is written.
 * An empty network reason is a pause clear, not a broken line.
 * Identical automatic text and identical fallback/hold states are counted.
 * The first line, a change, a result and an error stay. [drain] prints the held counts.
 */
enum class DiagLevel { WARN, INFO, DEBUG }

enum class DiagKind { EDGE, STATE }

enum class DiagEvent {
    NET_REASON,
    NET_WATCH,
    NET_EPOCH,
    UNDERLAY_CALLBACK,
    UNDERLAY_WAIT,
    UNDERLAY_BOUND,
    START_RETRY,
    HEALTH_GATE,
    CORE_RECONNECT,
    LINK_DECISION,
    FOLDER_SELECT,
    FALLBACK,
    START_RESULT,
    START_CANCEL,
    PROCESS_EXIT,
    STDOUT_BROKEN,
    DNS_DECISION,
    PROBE_RESULT,
    FLOW_KEEP,
    HOP_CHECK,
    GUARD,
    IMPORT_RESULT,
    SUB_REFRESH,
    UPDATE_RESULT,
    PROXY_CRED,
    WRITER_FAIL,
    ;

    val wire: String get() = name.lowercase()

    companion object {
        fun fromWire(value: String): DiagEvent? = entries.firstOrNull { it.wire == value }
    }
}

data class DiagFact(
    val event: DiagEvent,
    val kind: DiagKind,
    val stage: String? = null,
    val outcome: String? = null,
    val code: String? = null,
    val run: String? = null,
    val session: String? = null,
    val attempt: Long? = null,
    val state: String? = null,
    val srcMs: Long? = null,
    val rcvMs: Long? = null,
    val monoMs: Long? = null,
    val domain: String? = null,
    val ip: String? = null,
    val keepAddress: Boolean = false,
)

object DiagnosticLevels {
    @Volatile var current: DiagLevel = DiagLevel.WARN

    /** Sanitise side-channel diagnostics without consuming the journal's drop counters. */
    fun safeText(text: String): String = privacy(current, text, keepAddress = false)

    fun apply(stored: String): DiagLevel {
        val level = when (stored) {
            "debug" -> DiagLevel.DEBUG
            "info" -> DiagLevel.INFO
            "warn", "error" -> DiagLevel.WARN
            else -> DiagLevel.WARN
        }
        current = level
        return level
    }
}

class DiagnosticJournal {
    private val gate = Any()
    private val lastAt = LinkedHashMap<Key, Long>()
    private val held = LinkedHashMap<Group, Int>()
    private val lastFact = LinkedHashMap<Group, Pair<DiagLevel, DiagFact>>()
    private var textBody: String? = null
    private var textAt = 0L
    private var textSkip = 0
    private var drops = 0

    fun noteDrop() {
        synchronized(gate) { drops++ }
    }

    /** Held repeats, oldest group first. Cleared so a later line does not print them again. */
    fun drain(nowMs: Long): List<String> = synchronized(gate) {
        val lines = mutableListOf<String>()
        if (textSkip > 0 && textBody != null) {
            lines += renderText(textBody!!, textSkip, 0, nowMs)
            textSkip = 0
        }
        for (group in held.keys.toList()) {
            val skip = held.remove(group) ?: continue
            val saved = lastFact[group] ?: continue
            lines += render(saved.first, saved.second, skip, 0)
        }
        lines
    }

    /** Null means the line is a repeated state and was counted on its group. */
    fun admit(level: DiagLevel, fact: DiagFact, nowMs: Long): String? = synchronized(gate) {
        val key = fact.key()
        val group = fact.group()
        val previous = lastAt[key]
        if (fact.kind == DiagKind.STATE && previous != null && nowMs - previous < WINDOW_MS) {
            held[group] = (held[group] ?: 0) + 1
            trim(held)
            return null
        }
        val skip = held.remove(group) ?: 0
        val dropped = drops.also { drops = 0 }
        lastAt[key] = nowMs
        lastFact[group] = level to fact
        trim(lastAt)
        trim(lastFact)
        render(level, fact, skip, dropped)
    }

    fun incoming(line: String, nowMs: Long): String? {
        val trimmed = line.trim()
        parseNetwork(trimmed)?.let { return admit(DiagnosticLevels.current, it.copy(rcvMs = nowMs), nowMs) }
        if (trimmed.startsWith("LERNET_DIAG ")) {
            val fact = parseDiag(trimmed) ?: return renderRejected(nowMs)
            return admit(DiagnosticLevels.current, fact.copy(rcvMs = fact.rcvMs ?: nowMs), nowMs)
        }
        return automaticText(DiagnosticLevels.current, trimmed, nowMs)
    }

    /** Identical automatic lines inside the window are counted. Explicit [text] is not. */
    private fun automaticText(level: DiagLevel, raw: String, nowMs: Long): String? = synchronized(gate) {
        val body = privacy(level, raw, keepAddress = false)
        if (body == textBody && nowMs - textAt < WINDOW_MS) {
            textSkip++
            return null
        }
        val skip = textSkip.also { textSkip = 0 }
        val dropped = drops.also { drops = 0 }
        textBody = body
        textAt = nowMs
        renderText(body, skip, dropped, nowMs)
    }

    fun text(level: DiagLevel, raw: String, keepAddress: Boolean, nowMs: Long): String = synchronized(gate) {
        val dropped = drops.also { drops = 0 }
        val body = privacy(level, raw, keepAddress)
        val drop = if (dropped > 0) " dropped=$dropped" else ""
        "rcv=$nowMs$drop $body"
    }

    companion object {
        const val WINDOW_MS = 10_000L
        val process = DiagnosticJournal()

        fun writerFailureKillsProcess(error: Throwable): Boolean {
            // A file, redactor, or formatting failure must not be treated as process death.
            error.javaClass
            return false
        }

        fun wire(event: DiagEvent, kind: DiagKind, vararg fields: Pair<String, String?>): String {
            val kindWire = if (kind == DiagKind.EDGE) "edge" else "state"
            val body = fields.mapNotNull { (key, value) ->
                if (value == null) null else "$key=${token(value)}"
            }.joinToString(" ")
            val tail = if (body.isEmpty()) "" else " $body"
            return "LERNET_DIAG ev=${event.wire} kind=$kindWire$tail"
        }
    }
}

private data class Group(val family: String, val run: String?, val session: String?)

private data class Key(
    val group: Group,
    val stage: String?,
    val outcome: String?,
    val code: String?,
    val state: String?,
    val domain: String?,
    val ip: String?,
)

private fun DiagEvent.family(): String = when (this) {
    DiagEvent.START_RESULT, DiagEvent.START_CANCEL -> "start"
    else -> wire
}

private fun DiagFact.group() = Group(event.family(), run, session)

private fun DiagFact.key() = Key(group(), stage, outcome, code, state, domain, ip)

private fun <K, V> trim(map: LinkedHashMap<K, V>) {
    while (map.size > MAP_BOUND) {
        val eldest = map.entries.firstOrNull() ?: return
        map.remove(eldest.key)
    }
}

private const val MAP_BOUND = 256

private val wireKeys = setOf(
    "ev", "kind", "stage", "outcome", "code", "run", "session", "attempt",
    "state", "src", "mono", "domain", "ip", "keep",
)

private fun parseNetwork(line: String): DiagFact? {
    if (!line.startsWith("LERNET_NETWORK ")) return null
    val reason = line.substringAfter("reason=", missingDelimiterValue = "").substringBefore(' ')
    if (!line.contains("reason=") || !tokenOk(reason, allowEmpty = true)) return null
    val cleared = reason.isEmpty() || reason == "pause_cleared"
    return DiagFact(
        DiagEvent.NET_REASON,
        DiagKind.EDGE,
        outcome = if (cleared) "clear" else null,
        code = if (cleared) "pause_cleared" else null,
        state = if (cleared) null else reason,
    )
}

private fun parseDiag(line: String): DiagFact? {
    val parts = line.removePrefix("LERNET_DIAG ").split(' ').filter { it.isNotEmpty() }
    val values = HashMap<String, String>()
    for (part in parts) {
        val cut = part.indexOf('=')
        if (cut <= 0) return null
        val key = part.substring(0, cut)
        val value = part.substring(cut + 1)
        if (key !in wireKeys || key in values || !tokenOk(value, allowEmpty = false)) return null
        values[key] = value
    }
    val event = values["ev"]?.let(DiagEvent::fromWire) ?: return null
    val kind = when (values["kind"]) {
        "edge" -> DiagKind.EDGE
        "state" -> DiagKind.STATE
        else -> return null
    }
    val attempt = values["attempt"]?.toLongOrNull() ?: if ("attempt" in values) return null else null
    val src = values["src"]?.toLongOrNull() ?: if ("src" in values) return null else null
    val mono = values["mono"]?.toLongOrNull() ?: if ("mono" in values) return null else null
    return DiagFact(
        event = event,
        kind = kind,
        stage = absent(values["stage"]),
        outcome = absent(values["outcome"]),
        code = absent(values["code"]),
        run = absent(values["run"]),
        session = absent(values["session"]),
        attempt = attempt,
        state = absent(values["state"]),
        srcMs = src,
        monoMs = mono,
        domain = absent(values["domain"]),
        ip = absent(values["ip"]),
        keepAddress = values["keep"] == "1",
    )
}

private fun absent(value: String?): String? = value?.takeUnless { it == "-" }

private fun token(value: String): String = if (tokenOk(value, allowEmpty = false)) value else "unlisted"

private fun tokenOk(value: String, allowEmpty: Boolean): Boolean {
    if (value.isEmpty()) return allowEmpty
    return value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' || it == '.' || it == ':' }
}

private fun render(level: DiagLevel, fact: DiagFact, skip: Int, dropped: Int): String = buildString {
    append("event=${fact.event.wire} kind=${if (fact.kind == DiagKind.EDGE) "edge" else "state"}")
    field("stage", fact.stage)
    field("outcome", fact.outcome)
    field("code", fact.code)
    field("state", fact.state)
    field("run", fact.run)
    field("session", fact.session)
    if (fact.attempt != null) append(" attempt=${fact.attempt}")
    if (fact.srcMs != null) append(" src=${fact.srcMs}")
    if (fact.rcvMs != null) append(" rcv=${fact.rcvMs}")
    if (fact.monoMs != null) append(" mono=${fact.monoMs}")
    if (fact.keepAddress || level != DiagLevel.WARN) {
        field("domain", fact.domain)
        field("ip", fact.ip)
    }
    if (skip > 0) append(" skip=$skip")
    if (dropped > 0) append(" dropped=$dropped")
}

private fun StringBuilder.field(name: String, value: String?) {
    if (value.isNullOrEmpty()) return
    append(" $name=${privacy(DiagLevel.DEBUG, value, keepAddress = true)}")
}

private fun renderText(body: String, skip: Int, dropped: Int, nowMs: Long): String {
    val held = if (skip > 0) " skip=$skip" else ""
    val drop = if (dropped > 0) " dropped=$dropped" else ""
    return "rcv=$nowMs$held$drop $body"
}

private fun renderRejected(nowMs: Long): String = "rcv=$nowMs event=diag_rejected code=bad_fact"

private val ipv4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
private val ipv6 = Regex("""\b(?:[0-9a-fA-F]{0,4}:){2,7}[0-9a-fA-F]{0,4}\b""")
private val mac = Regex("""\b[0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5}\b""")
private val labeledAddress = Regex("""(?i)\b(domain|ip|dest|server|host)=([^\s]+)""")
private val labeledRadio = Regex("""(?i)\b(ssid|bssid)=([^\s]+)""")
private val hostname = Regex("""\b(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}\b""")

internal fun privacy(level: DiagLevel, raw: String, keepAddress: Boolean): String {
    var out = SecretRedactor.redact(raw)
    out = mac.replace(out, "*")
    out = labeledRadio.replace(out) { "${it.groupValues[1]}=*" }
    if (keepAddress || level != DiagLevel.WARN) return out
    out = labeledAddress.replace(out) { "${it.groupValues[1]}=*" }
    out = hostname.replace(ipv6.replace(ipv4.replace(out, "*"), "*"), "*")
    return out
}
