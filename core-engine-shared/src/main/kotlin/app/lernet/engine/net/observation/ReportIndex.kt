package app.lernet.engine.net.observation

/** Search entries retain the actual captured row and its source, including unavailable and partial sources. */
data class ReportEntry(
    val title: String,
    val section: String,
    val source: ObservationSource?,
    val row: EvidenceRow?,
    val finding: NetworkFinding? = null,
)

class ReportIndex(snapshot: NetworkSnapshot, checkActive: () -> Unit = {}) {
    // Shared labels stay shared, even when one table has tens of thousands of records.
    private class Indexed(val hit: ReportEntry, val group: String, val body: String)
    private val entries = buildList {
        snapshot.findings.forEach { finding ->
            checkActive()
            val text = buildString {
                append(finding.title).append(' ').append(finding.explanation)
                append(' ').append(finding.reason).append(' ').append(finding.impact)
                finding.nextSteps.forEach { append(' ').append(it) }
                finding.evidence.forEach { append(' ').append(it) }
                finding.relatedItems.forEach { appendRecord(it) }
            }
            add(Indexed(ReportEntry(finding.title, "Выводы", null, null, finding), "выводы", text.lowercase()))
        }
        snapshot.sources.forEach { source ->
            checkActive()
            val group = (source.title + " " + source.id).lowercase()
            val overview = "источники " + source.explanation + " " + source.availabilityDescription()
            add(Indexed(ReportEntry(source.title, "Источники", source, null), group, overview.lowercase()))
            source.rows.forEachIndexed { index, row ->
                if (index % 128 == 0) checkActive()
                val text = buildString { appendRecord(row) }
                add(Indexed(ReportEntry(row.title, source.title, source, row), group, text.lowercase()))
            }
        }
    }

    private fun StringBuilder.appendRecord(row: EvidenceRow) {
        append(' ').append(row.id).append(' ').append(row.title)
        row.fields.forEach { (key, value) ->
            append(' ').append(key).append(' ').append(value)
            val name = ObservationGuide.field(key).label
            if (name != key) append(' ').append(name)
        }
    }

    fun find(query: String, checkActive: () -> Unit = {}): List<ReportEntry> {
        val terms = query.take(256).lowercase().trim().split(Regex("\\s+")).filter(String::isNotEmpty).distinct()
        if (terms.isEmpty()) return emptyList()
        return entries.mapIndexedNotNull { index, item ->
            if (index % 128 == 0) checkActive()
            item.hit.takeIf { terms.all { term -> term in item.body || term in item.group } }
        }
    }
}
