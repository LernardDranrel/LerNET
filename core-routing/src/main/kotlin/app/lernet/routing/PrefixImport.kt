package app.lernet.routing

/** A list is one edit. Compare canonical prefixes, including the sign, without rewriting the existing list. */
class PrefixImport private constructor(val additions: List<String>, val duplicates: Int, val error: String?) {
    companion object {
        fun review(existing: List<String>, input: String): PrefixImport {
            val seen = existing.mapNotNullTo(mutableSetOf()) { raw ->
                AddressPrefix.parse(raw)?.let { PatternSign.signed(it.token, PatternSign.negated(raw)) }
            }
            val additions = mutableListOf<String>()
            var duplicates = 0
            val entries = input.splitToSequence(',', '\n', ' ', '\t', '\r').filter(String::isNotBlank)
            for ((index, raw) in entries.withIndex()) {
                val parsed = AddressPrefix.forInput(raw)
                if (parsed == null) {
                    val note = if (AddressPrefix.parse(raw) != null) " · уберите ведущие нули" else ""
                    return PrefixImport(emptyList(), 0, "Проверьте запись №${index + 1}$note")
                }
                val signed = PatternSign.signed(parsed.token, PatternSign.negated(raw))
                if (seen.add(signed)) additions += signed else duplicates++
            }
            return PrefixImport(additions, duplicates, null)
        }
    }
}
