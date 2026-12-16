package app.lernet.engine.compile

import java.math.BigDecimal
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class DnsGroupMode(val wire: String) {
    STABLE("stable"),
    FASTEST("fastest"),
    PARALLEL("parallel");

    companion object {
        fun read(mode: String): DnsGroupMode? = if (mode.isEmpty()) STABLE else entries.firstOrNull { it.wire == mode }
    }
}

/** Keep original TTL spelling and list shape when unrelated properties are edited. */
data class DnsGroupOptions(
    val members: List<String>,
    val mode: String = "",
    val errorTtl: String = "",
    val winTtl: String = "",
) {
    override fun toString() = "DnsGroupOptions(${members.size})"
    val valid get() = DnsGroupMode.read(mode) != null &&
        members.size in 1..LIMIT &&
        members.none(String::isBlank) &&
        members.distinct().size == members.size

    internal fun write(old: JsonObject?, target: MutableMap<String, JsonElement>) {
        if (old == null || DnsDependency.groupRefs(old) != members) {
            target["servers"] = JsonArray(members.map(::JsonPrimitive))
        }
        fun field(key: String, raw: String) {
            if ((old?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty() != raw) {
                if (raw.isEmpty()) target.remove(key) else target[key] = JsonPrimitive(raw)
            }
        }
        field("mode", mode)
        field("error_ttl", errorTtl)
        field("win_ttl", winTtl)
    }

    companion object {
        const val LIMIT = 64 // The same workspace must open in the Expert policy editor.

        /** Accept only an exact, positive whole number. Opening the form must not round a provider TTL. */
        fun wholeSeconds(value: String): Int? {
            if (value.isEmpty() || value.length > 80) return null
            val duration = durationSeconds(value) ?: return null
            return try {
                duration.intValueExact().takeIf { it > 0 }
            } catch (_: ArithmeticException) {
                null
            }
        }

        private fun durationSeconds(value: String): BigDecimal? {
            var duration = BigDecimal.ZERO
            var position = 0
            for (part in segment.findAll(value)) {
                if (part.range.first != position) return null
                val amount = part.groupValues[1].toBigDecimalOrNull() ?: return null
                duration += when (part.groupValues[2]) {
                    "h" -> amount * BigDecimal(3_600)
                    "m" -> amount * BigDecimal(60)
                    "s" -> amount
                    "ms" -> amount.movePointLeft(3)
                    "ns" -> amount.movePointLeft(9)
                    else -> amount.movePointLeft(6)
                }
                position = part.range.last + 1
            }
            return duration.takeIf { position == value.length }
        }

        private val segment = Regex("""([0-9]+(?:\.[0-9]+)?)(ms|us|µs|μs|ns|h|m|s)""")

        internal fun read(source: JsonObject): DnsGroupOptions? {
            if (source["type"] != JsonPrimitive("group")) return null
            fun field(key: String) = (source[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            return DnsGroupOptions(DnsDependency.groupRefs(source), field("mode"), field("error_ttl"), field("win_ttl"))
        }
    }
}

/**
 * Each group edit owns one snapshot. Select by row id, never by display name or list position.
 * A new resolver name for an unnamed row is assigned only when committing to the profile draft.
 */
class DnsGroupPlan(private val rows: List<DnsServerDraft>, index: Int?) {
    val target = index?.let { id -> rows.single { it.index == id && it.group != null } }
    val original = target?.group
    val pool = rows.filter { it.index != index }
    private val byIndex = pool.associateBy { it.index }
    private val counts = rows.groupingBy { it.tag }.eachCount()
    private val byTag = pool.filter { it.tag.isNotBlank() && counts[it.tag] == 1 }.associateBy { it.tag }
    private val blocked = mutableSetOf<Int>()

    init {
        // Find all nodes depending on the target. Selecting one would add a return edge.
        val root = target?.tag?.takeIf(String::isNotBlank)
        if (root != null) {
            val reverse = mutableMapOf<String, MutableList<DnsServerDraft>>()
            for (row in pool) for (ref in row.uses) reverse.getOrPut(ref) { mutableListOf() }.add(row)
            val queue = ArrayDeque<String>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                for (row in reverse[queue.removeFirst()].orEmpty()) {
                    if (blocked.add(row.index) && row.tag.isNotBlank()) queue.add(row.tag)
                }
            }
        }
    }

    fun allowed(row: DnsServerDraft) = row.index in byIndex &&
        row.index !in blocked &&
        (row.tag.isBlank() || counts[row.tag] == 1)
    enum class Problem { EMPTY, NOT_FOUND, DUPLICATE, AMBIGUOUS, CYCLE }
    class RejectedMember(val tag: String, val problem: Problem)
    val selected: List<Int>
    val rejected: List<RejectedMember>
    val missing: Int get() = rejected.size

    init {
        val accepted = linkedSetOf<Int>()
        val errors = mutableListOf<RejectedMember>()
        for (tag in original?.members.orEmpty()) {
            val row = byTag[tag]
            val issue = when {
                tag.isBlank() -> Problem.EMPTY
                counts.getOrDefault(tag, 0) > 1 -> Problem.AMBIGUOUS
                tag == target?.tag -> Problem.CYCLE
                row == null -> Problem.NOT_FOUND
                !allowed(row) -> Problem.CYCLE
                !accepted.add(row.index) -> Problem.DUPLICATE
                else -> null
            }
            if (issue != null) errors += RejectedMember(tag, issue)
        }
        selected = accepted.toList()
        rejected = errors
    }

    fun commit(indices: List<Int>, mode: DnsGroupMode, primary: Boolean, errorTtl: String, winTtl: String): List<DnsServerDraft> {
        require(indices.size in 1..DnsGroupOptions.LIMIT && indices.toSet().size == indices.size)
        val members = indices.map { byIndex.getValue(it).also { row -> require(allowed(row)) } }
        require(validTtl(errorTtl, original?.errorTtl) && validTtl(winTtl, original?.winTtl))
        val reserved = rows.mapTo(mutableSetOf()) { it.tag }
        rows.forEach { reserved.addAll(it.uses) }
        fun allocate(prefix: String) = generateSequence(1) { it + 1 }.map { "$prefix-$it" }.first { reserved.add(it) }
        val names = members.associate { it.index to it.tag.ifBlank { allocate("dns") } }
        val group = DnsGroupOptions(
            indices.map { names.getValue(it) },
            original?.mode?.takeIf { DnsGroupMode.read(it) == mode } ?: mode.wire, errorTtl,
            if (mode == DnsGroupMode.FASTEST) winTtl else original?.winTtl.orEmpty()
        )
        val tag = target?.tag.orEmpty().ifBlank { allocate("group") }
        val id = target?.index ?: (rows.minOfOrNull { it.index } ?: 0).coerceAtMost(0) - 1
        val updated = (target ?: DnsServerDraft(id, "group", tag, "", "")).copy(
            tag = tag, primary = primary || target?.primary == true, group = group, uses = group.members.toSet(),
        )
        val combined = rows.map { row ->
            if (row.index == id) {
                updated
            } else {
                row.copy(
                    tag = names[row.index] ?: row.tag,
                    primary = row.primary && !updated.primary,
                )
            }
        } + listOfNotNull(updated.takeIf { target == null })
        return DnsDraft.markDependencies(combined)
    }

    private fun validTtl(value: String, previous: String?) = value == previous ||
        value.isEmpty() ||
        value.endsWith("s") &&
        value.dropLast(1).all { it in '0'..'9' } &&
        value.dropLast(1).toIntOrNull() in 1..Int.MAX_VALUE
}
