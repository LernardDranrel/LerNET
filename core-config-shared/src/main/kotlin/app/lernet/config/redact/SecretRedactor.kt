package app.lernet.config.redact

/** Shared by the preview, the on-disk journal, caught failures and the last export boundary. */
object SecretRedactor {
    private val uuid = Regex("""(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}""")
    private const val keys = "uuid|username|password|passwd|passphrase|private[-_]?key|public[-_]?key|pbk|sid|" +
        "short[-_]?id|(?:access[-_]?|refresh[-_]?|x-auth-)?token|auth(?:[-_]?str)?|(?:proxy-)?authorization|" +
        "(?:set-)?cookie|(?:x-)?api[-_]?key|client[-_]?secret|secret|pre[-_]?shared[-_]?key|psk|" +
        "subscription[-_]?url|ssid|bssid|login|user|credentials|health[-_]?url|bypass[-_]?apps|" +
        "proxy[-_]?(?:user(?:name)?|pass(?:word|wd)?|credentials|url)|(?:obfs|private[-_]?key)[-_]?password"
    private val field = Regex("""(?i)(["']|(?<![\w-]))($keys)\1\s*[:=]\s*""")
    private val escapedField = Regex("""(?i)\\"(?:$keys)\\+"\s*[:=]""")
    private val labelInStream = Regex(field.pattern + "|" + escapedField.pattern + """\s*""")
    private val encodedName = Regex("""(?i)"((?:[\w-]|\\u00[0-9a-f]{2}){1,40})\\*"\s*[:=]""")
    private val escapedAscii = Regex("""(?i)\\u00([0-9a-f]{2})""")
    private val lineHeaders = setOf("authorization", "proxy-authorization", "cookie", "set-cookie")
    private val freeText = setOf(
        "ssid", "user", "username", "login", "password", "passwd", "passphrase", "auth", "authstr", "secret", "credentials",
        "proxyuser", "proxyusername", "proxypass", "proxypasswd", "proxypassword", "proxycredentials", "obfspassword", "privatekeypassword",
    )
    private val shareUri =
        Regex(
            """(?i)\b(vless|vmess|trojan|ss|ssr|hysteria2?|hy2|tuic|""" +
                """socks[45]h?|socks|ssh|wireguard|wg|anytls|shadowtls|naive\+https?)://[^\s"']+"""
        )
    private val webUri = Regex("""(?i)\b(https?|wss?|ftp)://[^\s"']+""")
    private val authority = Regex("""(?:[\p{L}0-9._-]+|\[[0-9a-fA-F:.]+])(?::\d{1,5})?""")
    private val bearer = Regex("""(?i)\b(Bearer|Basic)[ \t]+[A-Za-z0-9._~+/\-=]+""")
    private val privateKey = Regex("""-----BEGIN (?:[A-Z0-9]{1,32} ){0,6}PRIVATE KEY-----""")

    internal fun nextValue(text: String, from: Int): Int? =
        labelInStream.find(text, from)?.let { it.range.last + 1 }

    /** Decode only a recognised field name, never the displayed value or the user's source file. */
    internal fun normaliseLabels(raw: String): String {
        if ("\\u00" !in raw) return raw
        return encodedName.replace(raw) { match ->
            val label = match.groupValues[1]
            val decoded = escapedAscii.replace(label) { it.groupValues[1].toInt(16).toChar().toString() }
            if (field.matches("\"$decoded\":")) match.value.replaceRange(1, label.length + 1, decoded) else match.value
        }
    }

    fun redact(text: String): String = redactLabels(normaliseLabels(text))

    private fun redactLabels(text: String): String {
        if (text.isEmpty()) return ""
        // Nested JSON printed as a string may have several levels of quoting. Do not retain ambiguous fragments.
        if (("\\\"" in text && escapedField.containsMatchIn(text)) || ("-----BEGIN" in text && privateKey.containsMatchIn(text))) {
            return "***"
        }
        var out = if ("://" in text) {
            val shared = shareUri.replace(text) { match -> match.groupValues[1].lowercase() + "://***" }
            webUri.replace(shared) { match ->
                val rest = match.value.substringAfter("://")
                val head = rest.takeWhile { it !in "/?#\\" }
                val host = head.substringAfterLast('@').takeIf { authority.matches(it) } ?: "***"
                val tail = rest.drop(head.length)
                match.groupValues[1] + "://" + host + when (tail) {
                    "", "/", "/dns-query", "/generate_204" -> tail
                    else -> "/***"
                }
            }
        } else {
            text
        }
        if ('=' in out || ':' in out) out = maskFields(out)
        if (' ' in out || '\t' in out) out = bearer.replace(out) { it.groupValues[1] + " ***" }
        return if ('-' in out) uuid.replace(out, "***") else out
    }

    private fun maskFields(text: String): String {
        var match = field.find(text) ?: return text
        val out = StringBuilder(text.length)
        var at = 0
        val lines = FreeTextBoundary(text)
        while (true) {
            val start = match.range.last + 1
            val key = match.groupValues[2]
            val quote = match.groupValues[1]
            out.append(text, at, match.range.first)
            // A bare SSID, passphrase or display name may itself contain spaces, commas and '='.
            // Stop only for another labelled secret. A network name or HTTP header consumes the line.
            val bare = when (text.getOrNull(start)) {
                '"', '\'', '{', '[' -> false
                else -> true
            }
            val name = key.lowercase()
            val free = name.replace("-", "").replace("_", "") in freeText
            when {
                quote.isNotEmpty() -> out.append(match.value).append(quote).append("***").append(quote)
                free && !bare -> out.append(key).append(":\"***\"")
                else -> out.append(key).append(":***")
            }
            at = if (quote.isEmpty() && (name in lineHeaders || (bare && free))) {
                lines.endOfField(name, start)
            } else {
                endOfValue(text, start)
            }
            match = field.find(text, at) ?: break
        }
        return out.append(text, at, text.length).toString()
    }

    // Cache the physical line end for adjacent bare fields. Each search begins at a later offset.
    private class FreeTextBoundary(private val text: String) {
        private var lineEnd = -1

        fun endOfField(name: String, start: Int): Int {
            if (lineEnd < start) {
                lineEnd = text.indexOfAny(charArrayOf('\r', '\n'), start).takeIf { it >= 0 } ?: text.length
            }
            if (name in lineHeaders || name == "ssid") return lineEnd
            val next = field.find(text, start)?.range?.first ?: return lineEnd
            return if (next < lineEnd && next > start && text[next - 1].isWhitespace()) next - 1 else lineEnd
        }
    }

    /** Scan once, without recursion or a backtracking expression for long escaped JSON strings. */
    private fun endOfValue(text: String, start: Int): Int {
        var i = start
        var depth = 0
        while (i < text.length) {
            val c = text[i]
            when {
                startsString(c, depth, i == start) -> {
                    i = endOfString(text, i)
                    if (depth == 0) return i
                }
                c == '[' || c == '{' -> {
                    depth++
                    i++
                }
                c == ']' || c == '}' -> {
                    if (depth == 0) break
                    i++
                    if (--depth == 0) return i
                }
                depth == 0 && endsToken(c) -> return i
                else -> i++
            }
        }
        return i
    }

    private fun startsString(c: Char, depth: Int, atStart: Boolean): Boolean =
        (c == '"' || c == '\'') && (depth > 0 || atStart)

    private fun endsToken(c: Char): Boolean = c.isWhitespace() || c in ",\"'"

    private fun endOfString(text: String, start: Int): Int {
        val quote = text[start]
        var i = start + 1
        while (i < text.length) {
            when (text[i++]) {
                '\\' -> if (i < text.length) i++
                quote -> return i
            }
        }
        return i
    }
}
