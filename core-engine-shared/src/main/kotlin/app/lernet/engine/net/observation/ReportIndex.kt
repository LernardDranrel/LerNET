package app.lernet.engine.net.observation

/** Search entries retain the actual captured row and its source, including unavailable and partial sources. */
data class ReportEntry(
    val title: String, val section: String, val source: ObservationSource?, val row: EvidenceRow?,
    val finding: NetworkFinding? = null,
)

class ReportIndex(snapshot: NetworkSnapshot) {
    private val entries = buildList {
        snapshot.findings.forEach { add(ReportEntry(it.title, "Выводы", null, null, it)) }
        snapshot.sources.forEach { source ->
            add(ReportEntry(source.title, "Источники", source, null))
            source.rows.forEach { row -> add(ReportEntry(row.title, source.title, source, row)) }
        }
    }.map { entry ->
        val searchable = buildString {
            append(entry.title).append(' ').append(entry.section)
            entry.source?.let { append(' ').append(it.id) }
            if (entry.row != null) {
                append(' ').append(entry.row.id)
                entry.row.fields.forEach { (key, value) -> append(' ').append(key).append(' ').append(value) }
            } else entry.source?.let { append(' ').append(it.explanation).append(' ').append(it.detail) }
            entry.finding?.let { append(' ').append(it.explanation).append(' ').append(it.evidence.joinToString(" ")) }
        }.lowercase()
        entry to searchable
    }

    fun find(query: String): List<ReportEntry> {
        val terms = query.lowercase().trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        if (terms.isEmpty()) return emptyList()
        return entries.mapNotNull { (entry, searchable) -> entry.takeIf { terms.all(searchable::contains) } }
    }
}
