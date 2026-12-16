package app.lernet.config.model

/** Presentation only. Never write these labels back to the library or use them as a selection key. */
object DisplayNames {
    private val spaces = Regex("\\s+")
    private fun key(value: String) = value.trim().replace(spaces, " ").lowercase()

    /** Reserve user-supplied names first, including e.g. an actual cassette named 'City · №1'. */
    fun distinct(values: List<String>): List<String> = distinct(values, emptyList())

    /** Additional descriptions (such as revision headings) must leave real names untouched. */
    fun distinct(values: List<String>, reserved: Collection<String>): List<String> {
        val names = values.map { it.trim().ifBlank { "Без названия" } }
        val count = (names.asSequence() + reserved.asSequence()).groupingBy(::key).eachCount()
        val next = HashMap<String, Int>()
        return names.map { name ->
            val base = key(name)
            if (count[base] == 1) return@map name
            var number = next[base] ?: 1
            while ("$base · №$number" in count) number++
            next[base] = number + 1
            "$name · №$number"
        }
    }

    /** Rows carry a folder caption. Confirmation and status messages need that context only on collisions. */
    internal fun standalone(
        profiles: Map<String, String>,
        folders: Collection<String>,
        owner: (String) -> String?,
    ): Map<String, String> {
        val counts = (profiles.values.asSequence() + folders.asSequence()).groupingBy(::key).eachCount()
        val ambiguous = profiles.filterValues { counts.getValue(key(it)) > 1 }
        if (ambiguous.isEmpty()) return profiles
        val reserved = profiles.filterKeys { it !in ambiguous }.values + folders
        val qualified = ambiguous.map { (id, name) -> "$name · ${owner(id) ?: "Без папки"}" }
        val replacements = ambiguous.keys.zip(distinct(qualified, reserved)).toMap()
        return profiles + replacements
    }

    fun <K> indexed(values: Map<K, String>): Map<K, String> =
        values.keys.zip(distinct(values.values.toList())).toMap()

    fun <T, K, G> siblings(
        rows: List<T>,
        group: (T) -> G,
        id: (T) -> K,
        name: (T) -> String,
    ): Map<K, String> = buildMap {
        rows.groupBy(group).values.forEach { siblings ->
            val labels = distinct(siblings.map(name))
            siblings.forEachIndexed { index, item -> put(id(item), labels[index]) }
        }
    }
}

/** Build labels before filtering, using the folder's cassette order rather than the order of query results. */
class LibraryLabels(folderNames: Map<String, String>, profileNames: Map<String, String>, members: Map<String, List<String>>) {
    constructor(profiles: List<Profile>, groups: List<Group>) : this(
        folderNames = groups.associate { it.id to it.name },
        profileNames = profiles.associate { it.id to it.name },
        members = groups.associate { it.id to it.profileIds },
    )

    val folders = DisplayNames.indexed(folderNames)
    private val owners = buildMap {
        members.forEach { (folder, ids) -> ids.forEach { if (folder in folders && it in profileNames) put(it, folder) } }
    }
    val profiles: Map<String, String> = buildMap {
        members.forEach { (folder, ids) ->
            val entries = ids.filter { owners[it] == folder }.associateWith(profileNames::getValue)
            putAll(DisplayNames.indexed(entries))
        }
        putAll(DisplayNames.indexed(profileNames.filterKeys { it !in owners }))
    }

    val standaloneProfiles: Map<String, String> by lazy {
        DisplayNames.standalone(profiles, folders.values, ::owner)
    }

    fun owner(profile: String?) = folders[owners[profile]]

    /** Only link a report to an enabled folder represented in the user's current selection. */
    fun boostTarget(visible: Set<String>, selected: String?, enabled: Set<String>): String? {
        if (enabled.isEmpty()) return null
        val matching = visible.mapNotNullTo(mutableSetOf()) { owners[it]?.takeIf(enabled::contains) }
        return selected?.takeIf(matching::contains) ?: matching.singleOrNull()
    }
}
