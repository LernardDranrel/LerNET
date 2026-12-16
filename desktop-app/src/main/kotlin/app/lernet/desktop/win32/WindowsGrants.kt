package app.lernet.desktop.win32

/** Only plain allow entries with the exact requested inheritance flags. Anything else fails the whole check. */
internal object WindowsGrants {
    private val entry = Regex("""\(([^()]*)\)""")

    fun read(entries: String, inheritance: String): Map<String, String> {
        val rights = mutableMapOf<String, String>()
        var cursor = 0
        while (cursor < entries.length) {
            val match = entry.matchAt(entries, cursor) ?: return emptyMap()
            val fields = match.groupValues[1].split(';')
            val principal = principal(fields, inheritance) ?: return emptyMap()
            if (rights.put(principal, fields[2]) != null) return emptyMap()
            cursor = match.range.last + 1
        }
        return rights
    }

    private fun principal(fields: List<String>, inheritance: String): String? {
        if (fields.size != 6 || fields[0] != "A" || fields[1] != inheritance) return null
        if (fields[3].isNotEmpty() || fields[4].isNotEmpty()) return null
        return when (fields[5]) {
            "SY", "S-1-5-18" -> "SY"
            "BA", "S-1-5-32-544" -> "BA"
            "BU", "S-1-5-32-545" -> "BU"
            else -> null
        }
    }
}
