package app.lernet.routing

import java.net.URI

/** One lexical contract for the manual editor, a pasted list and the compiler. */
object RoutePatterns {
    private val packageName = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$""")
    private val invalidProcessCharacters = setOf('<', '>', ':', '"', '/', '\\', '|', '?', '*')
    private val schemePrefix = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    /** Pure Windows path syntax. Never probe a path from imported settings on either OS. */
    fun processPath(value: String): Boolean {
        val unc = value.startsWith("\\\\")
        val drive = value.length > 3 &&
            (value[0] in 'A'..'Z' || value[0] in 'a'..'z') &&
            value[1] == ':' &&
            value[2] == '\\'
        if (!unc && !drive) return false
        val parts = value.drop(if (unc) 2 else 3).split('\\')
        if (unc && parts.size < 3) return false
        return parts.all { segment ->
            segment.isNotBlank() &&
                !segment.endsWith(' ') &&
                !segment.endsWith('.') &&
                segment.none { it in invalidProcessCharacters || it.isISOControl() }
        }
    }

    /** A literal process_name is matched byte for byte by the Windows core, including a leading '!'. */
    fun processFileName(value: String): Boolean =
        value.length in 1..255 &&
            value.isNotBlank() &&
            !value.endsWith(' ') &&
            !value.endsWith('.') &&
            value.none { it in invalidProcessCharacters || it.isISOControl() }

    fun token(kind: ConditionKind, value: String, allowPaths: Boolean = false): String? {
        val body = PatternSign.body(value)
        val valid = when (kind) {
            ConditionKind.DOMAIN -> return DomainPatterns.canonical(value)
            ConditionKind.APP -> body == "android" || packageName.matches(body)
            ConditionKind.PROCESS ->
                allowPaths &&
                    processPath(body) ||
                    !body.startsWith('!') &&
                    processFileName(body)
            else -> false
        }
        return if (valid) PatternSign.signed(body, PatternSign.negated(value)) else null
    }

    /** A URL is never itself a rule. The caller must ask before inserting just the hostname. */
    fun suggestedHost(raw: String): String? {
        val authority = webAuthority(PatternSign.body(raw)) ?: return null
        if (authority.count { it == '@' } > 1 || ',' in authority || '[' in authority) return null
        val endpoint = authority.substringAfterLast('@')
        if (':' in endpoint && !validPort(endpoint.substringAfter(':'))) return null
        val host = endpoint.substringBefore(':')
        // IDN normalization may turn full-width digits and Unicode separators into an IPv4 address.
        return DomainPatterns.canonical(host)?.takeUnless { canonical ->
            canonical.startsWith('*') || canonical.startsWith('!') || canonical.all { it.isDigit() || it == '.' }
        }
    }

    private fun webAuthority(text: String): String? {
        if (text.none { it in "/:?#" } || text.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        val explicit = schemePrefix.containsMatchIn(text)
        val uri = runCatching { URI(if (explicit) text else "https://$text") }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("https", "http")) return null
        return uri.rawAuthority?.takeIf { explicit || '@' !in it }
    }

    private fun validPort(port: String): Boolean = port.all { it in '0'..'9' } && (port.toIntOrNull() ?: 0) in 1..65535

    enum class Problem { MALFORMED, CONFLICT, TOO_MANY, EMPTY }

    class Review(
        val additions: List<String> = emptyList(),
        val duplicates: Int = 0,
        val problem: Problem? = null,
        val line: Int = 0,
    ) {
        val ready get() = problem == null && additions.isNotEmpty()
    }

    private fun candidate(
        kind: ConditionKind,
        value: String,
        exclude: Boolean,
        subdomains: Boolean,
        exactFile: Boolean
    ): String? {
        val body = PatternSign.body(value)
        if (body.startsWith('!')) return null
        if (kind == ConditionKind.PROCESS && processPath(body) != exactFile) return null
        val suffix = kind == ConditionKind.DOMAIN && subdomains && !body.startsWith('*')
        val signed = PatternSign.signed(if (suffix) "*.$body" else body, exclude || PatternSign.negated(value))
        return token(kind, signed, exactFile)
    }

    // Commas can be part of a Windows executable's name. Parse pasted rows lazily so an
    // invalid first entry never allocates a list for the entire remainder of a long line.
    private fun entries(kind: ConditionKind, line: String): Sequence<String> {
        val parts = if (kind == ConditionKind.PROCESS) sequenceOf(line) else line.splitToSequence(',')
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Keep existing order and spelling. A malformed row or opposite sign never yields a partial update. */
    fun review(
        block: ConditionBlock,
        raw: String,
        edit: Int = -1,
        exclude: Boolean = false,
        subdomains: Boolean = false,
        exactFile: Boolean = false,
    ): Review {
        val kind = block.kind
        val signs = mutableMapOf<String, Boolean>()
        block.values.forEachIndexed { index, value ->
            if (index != edit) token(kind, value, block.processFiles)?.let { signs[PatternSign.body(it)] = PatternSign.negated(it) }
        }
        val batch = mutableListOf<String>()
        var duplicates = 0
        var tokens = 0
        for ((row, line) in raw.lineSequence().withIndex()) {
            for (value in entries(kind, line)) {
                tokens++
                if (edit >= 0 && tokens > 1) return Review(problem = Problem.TOO_MANY, line = row + 1)
                val candidate = candidate(kind, value, exclude, subdomains, exactFile)
                    ?: return Review(problem = Problem.MALFORMED, line = row + 1)
                val negative = PatternSign.negated(candidate)
                val previous = signs.put(PatternSign.body(candidate), negative)
                when {
                    previous == null -> batch += candidate
                    previous == negative -> duplicates++
                    else -> return Review(problem = Problem.CONFLICT, line = row + 1)
                }
            }
        }
        return if (tokens == 0) Review(problem = Problem.EMPTY) else Review(batch, duplicates)
    }

    fun select(values: List<String>, positive: String, ignoreCase: Boolean = false): List<String> {
        val matches = { value: String -> PatternSign.body(value).equals(positive, ignoreCase) }
        val selected = values.any(matches)
        val others = values.filterNot(matches)
        return if (selected) others else others + positive
    }
}

/**
 * Values inside a block use OR. To exclude every negative, keep all positives together and
 * make each exception its own AND input. Only offer this where unrelated joins stay intact.
 */
fun RuleConditions.withAllExclusions(index: Int): RuleConditions? {
    val block = blocks.getOrNull(index) ?: return null
    if (block.kind == ConditionKind.CONNECTION_NETWORK ||
        block.values.size < 2 ||
        blocks.size > 1 &&
        join != MatchJoin.AND
    ) {
        return null
    }
    val (except, include) = block.values.partition(PatternSign::negated)
    if (except.isEmpty()) return null
    val replacement = buildList {
        if (include.isNotEmpty()) add(block.copy(values = include))
        except.forEach { add(block.copy(values = listOf(it))) }
    }
    return copy(join = MatchJoin.AND, blocks = blocks.take(index) + replacement + blocks.drop(index + 1))
}
