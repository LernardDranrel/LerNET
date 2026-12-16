package app.lernet.engine.text

import app.lernet.config.redact.SecretRedactor

/** All inputs are in chronological order. Redact whole sections before filtering the size of the clip. */
object JournalCopy {
    const val LIMIT = 250_000
    private const val SHORTENED = "Отчёт сокращён. В больших разделах оставлены последние записи.\n\n"

    fun matching(entries: List<String>, query: String): List<String> {
        val term = query.trim()
        return if (term.isEmpty()) entries else entries.filter { it.contains(term, ignoreCase = true) }
    }

    /** Null omits a section altogether. A search with no hits cannot fall back to the full journal. */
    fun text(
        requests: List<String>? = null,
        recording: String? = null,
        technical: List<String>? = null,
        header: String = "",
    ): String {
        val sections = buildList<Pair<String, String>> {
            fun section(name: String, text: String?) {
                if (!text.isNullOrBlank()) add("=== $name ===\n" to SecretRedactor.redact(text))
            }
            section("Запросы", requests?.joinToString("\n"))
            section("Живая запись", recording)
            section("Технический журнал", technical?.joinToString("\n"))
        }
        if (sections.isEmpty()) return ""
        val start = if (header.isBlank()) "" else SecretRedactor.redact(header).take(512).trimEnd { it.isHighSurrogate() } + "\n\n"
        val room = LIMIT - start.length - sections.sumOf { it.first.length } - 2 * (sections.size - 1)
        val clipped = sections.sumOf { it.second.length.toLong() } > room
        var left = room - if (clipped) SHORTENED.length else 0
        // Reserve room for every selected source. Allocate small sections in full first.
        val sizes = IntArray(sections.size)
        sections.indices.sortedBy { sections[it].second.length }.forEachIndexed { order, index ->
            sizes[index] = minOf(sections[index].second.length, left / (sections.size - order))
            left -= sizes[index]
        }
        return buildString {
            append(start)
            if (clipped) append(SHORTENED)
            sections.forEachIndexed { index, (name, body) ->
                if (index > 0) append("\n\n")
                append(name)
                val from = body.length - sizes[index]
                if (from == 0) {
                    append(body)
                } else {
                    val boundary = body.indexOf('\n', from)
                    val cut = when {
                        body[from - 1] == '\n' -> from
                        boundary in from until body.lastIndex -> boundary + 1
                        body[from].isLowSurrogate() -> from + 1
                        else -> from
                    }
                    append(body, cut, body.length)
                }
            }
        }
    }
}
