package app.lernet.engine.net.observation

import java.util.IdentityHashMap
import kotlinx.serialization.Serializable

@Serializable
enum class ChangeKind { VALUE, APPEARED, GONE, SOURCE, GROUP }

@Serializable
data class SnapshotChange(
    val sourceId: String,
    val title: String,
    val before: String,
    val after: String,
    val kind: ChangeKind = ChangeKind.VALUE,
    val changedFields: List<String> = emptyList(),
)

data class ChangeEvidence(val before: List<EvidenceRow>, val after: List<EvidenceRow>)

/** Compare only independently readable sources. A row id can be shared by multiple instances. */
class SnapshotComparison(val previous: NetworkSnapshot, val current: NetworkSnapshot) {
    private val beforeBySource = previous.sources.associateBy { it.id }
    private val afterBySource = current.sources.associateBy { it.id }
    private val sources = (beforeBySource.keys + afterBySource.keys) - "platform-limits"
    val comparable = sources.filterTo(mutableSetOf()) {
        beforeBySource[it]?.hasReadableContents() == true && afterBySource[it]?.hasReadableContents() == true
    }
    private val evidence = IdentityHashMap<SnapshotChange, ChangeEvidence>()
    private fun SnapshotChange.remember(left: List<EvidenceRow>, right: List<EvidenceRow>): SnapshotChange {
        evidence[this] = ChangeEvidence(left, right)
        return this
    }

    /** Original rows live in memory only. Do not copy entire rows into the JSON change list. */
    fun rowsFor(change: SnapshotChange): ChangeEvidence? = evidence[change]

    val gaps = (sources - comparable).map { id ->
        SnapshotChange(
            id, title(id),
            beforeBySource[id]?.availabilityDescription() ?: "Не вошёл в первый снимок",
            afterBySource[id]?.availabilityDescription() ?: "Не вошёл в новый снимок",
            ChangeKind.SOURCE
        )
    }
    val changes: List<SnapshotChange> = sources.flatMap { id ->
        val old = beforeBySource[id]
        val new = afterBySource[id]
        if (id !in comparable) {
            if (old?.state == new?.state && old?.complete == new?.complete && old?.detail == new?.detail) {
                emptyList()
            } else {
                listOf(
                    SnapshotChange(
                        id, title(id),
                        old?.availabilityDescription() ?: "Не вошёл в первый снимок",
                        (new?.availabilityDescription() ?: "Не вошёл в новый снимок") +
                            ". Содержимое источника не сравнивалось. В одном из снимков недостаточно данных.",
                        ChangeKind.SOURCE
                    )
                )
            }
        } else {
            compareRows(requireNotNull(old), requireNotNull(new))
        }
    }

    /** Search both sides, including values that no longer appear in today's snapshot. */
    fun filter(query: String, kind: ChangeKind? = null): List<SnapshotChange> {
        val terms = query.trim().take(256).split(Regex("\\s+")).filter(String::isNotBlank)
        if (terms.isEmpty() && kind == null) return changes
        return changes.filter { item ->
            val same = kind == null || item.kind == kind || kind == ChangeKind.VALUE && item.kind == ChangeKind.GROUP
            same &&
                (
                    terms.isEmpty() ||
                        terms.all { term ->
                            item.title.contains(term, true) ||
                                item.sourceId.contains(term, true) ||
                                title(item.sourceId).contains(term, true) ||
                                item.before.contains(term, true) ||
                                item.after.contains(term, true) ||
                                item.changedFields.any { ObservationGuide.field(it).label.contains(term, true) }
                        }
                    )
        }
    }

    fun title(source: String) = afterBySource[source]?.title ?: beforeBySource[source]?.title ?: source

    /** Hints require both source inventories. Losing access is never evidence of a removed adapter. */
    fun signals(): List<String> = buildList {
        if ("adapters" in comparable) {
            val active = current.adapters.filter { it.up }.mapTo(mutableSetOf()) { it.id }
            val missing = previous.adapters.filter { it.up && it.virtual && it.id !in active }
            if (missing.isNotEmpty()) {
                add(
                    "Виртуальные адаптеры больше не активны · " +
                        missing.take(3).joinToString { it.name } + if (missing.size > 3) " и ещё ${missing.size - 3}" else ""
                )
            }
        }
        if ("dns" in comparable && NetworkDependencies.localDnsFindings(current).isNotEmpty()) {
            add("DNS указывает на это устройство. Проверьте, отвечает ли локальный обработчик.")
        }
        if ("routes" in comparable) {
            val paths = current.routes.toHashSet()
            val removed = previous.routes.count { it.store == "ActiveStore" && it !in paths }
            if (removed > 0) add("Изменены или удалены действующие маршруты · $removed. Сверьте путь к нужному адресу.")
        }
    }

    private fun compareRows(old: ObservationSource, new: ObservationSource): List<SnapshotChange> {
        val previous = old.rows.groupBy { it.id }
        val current = new.rows.groupBy { it.id }
        return buildList {
            for (id in (previous.keys + current.keys).sorted()) {
                val left = previous[id].orEmpty()
                val right = current[id].orEmpty()
                if (left == right) continue
                val removed = difference(left, right)
                val added = difference(right, left)
                when {
                    removed.isEmpty() -> added.forEach { row ->
                        add(
                            SnapshotChange(new.id, row.title, "Не было", row.describe(), ChangeKind.APPEARED).remember(
                                emptyList(),
                                listOf(row)
                            )
                        )
                    }
                    added.isEmpty() -> removed.forEach { row ->
                        add(
                            SnapshotChange(new.id, row.title, row.describe(), "Больше нет", ChangeKind.GONE).remember(
                                listOf(row),
                                emptyList()
                            )
                        )
                    }
                    removed.size == 1 && added.size == 1 -> {
                        val a = removed.single()
                        val b = added.single()
                        val fields = (a.fields.keys + b.fields.keys).filter { a.fields[it] != b.fields[it] }.sorted()
                        val renamed = a.title != b.title
                        add(
                            SnapshotChange(
                                new.id, b.title,
                                a.describe(fields, renamed), b.describe(fields, renamed), ChangeKind.VALUE, fields
                            ).remember(removed, added)
                        )
                    }
                    // Pairing several unmatched rows by list order would manufacture edits.
                    else -> add(
                        SnapshotChange(
                            new.id, new.title,
                            removed.joinToString("\n") { it.describe() },
                            added.joinToString("\n") { it.describe() }, ChangeKind.GROUP
                        ).remember(removed, added)
                    )
                }
            }
            if (isEmpty() && old.state != new.state) {
                add(SnapshotChange(new.id, new.title, old.availabilityDescription(), new.availabilityDescription(), ChangeKind.SOURCE))
            }
        }
    }

    private fun difference(base: List<EvidenceRow>, other: List<EvidenceRow>): List<EvidenceRow> {
        if (other.isEmpty() || base.isEmpty()) return base
        if (base.size == 1 && other.size == 1) return if (base == other) emptyList() else base
        val counts = other.groupingBy { it }.eachCount().toMutableMap()
        return base.filter { row ->
            val left = counts[row] ?: 0
            if (left > 0) counts[row] = left - 1
            left == 0
        }
    }

    private fun EvidenceRow.describe(keys: List<String> = fields.keys.sorted(), named: Boolean = true) = buildList {
        if (named && title.isNotBlank()) add(title)
        keys.forEach { key -> add("$key · ${fields[key]?.ifBlank { "пусто" } ?: "не передано"}") }
    }.joinToString("\n").ifBlank { "Нет значения" }
}
