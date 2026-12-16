package app.lernet.config.model

import app.lernet.config.subscription.SubscriptionRefresh
import app.lernet.ui.routes.MapRegions
import java.util.Locale

enum class LibraryFilter { ALL, LOCAL, SUBSCRIPTIONS, UNGROUPED, REPEATED, FAILED }

class LibraryItem(
    val id: String,
    val name: String,
    val folder: String?,
    val country: String?,
    val subscription: Boolean,
    internal val outbound: NormalizedOutbound?,
    internal val displayName: String? = null,
)

class LibraryIndex private constructor(private val rows: List<Row>, private val repeated: Set<String>) {
    private data class Row(val id: String, val text: String, val subscription: Boolean, val grouped: Boolean)

    fun find(query: String, filter: LibraryFilter, failed: Set<String>): Set<String> {
        val words = query.trim().lowercase(Locale.ROOT).split(spaces).filter(String::isNotBlank).distinct()
        val found = linkedSetOf<String>()
        for (row in rows) {
            val include = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.LOCAL -> !row.subscription
                LibraryFilter.SUBSCRIPTIONS -> row.subscription
                LibraryFilter.UNGROUPED -> !row.grouped
                LibraryFilter.REPEATED -> row.id in repeated
                LibraryFilter.FAILED -> row.id in failed
            }
            if (include && words.all(row.text::contains)) found += row.id
        }
        return found
    }

    companion object {
        private val spaces = Regex("\\s+")
        private val russian = Locale.forLanguageTag("ru")
        private val countries by lazy {
            Locale.getISOCountries().associateWith { code ->
                val region = Locale.Builder().setRegion(code).build()
                "$code ${region.getDisplayCountry(russian)} ${region.getDisplayCountry(Locale.ENGLISH)}"
            }
        }

        /** Only immutable metadata, public display facts and the set of duplicated row IDs survive indexing. */
        fun create(items: List<LibraryItem>, detailed: Boolean): LibraryIndex {
            val matches = mutableMapOf<Pair<String, String>, String>()
            val duplicates = mutableSetOf<String>()
            val rows = items.map { item ->
                val text = buildList {
                    add(item.name)
                    item.displayName?.takeUnless { it == item.name }?.let(::add)
                    item.folder?.let(::add)
                    if (detailed) {
                        val code = item.country ?: MapRegions.labelCountry(item.name)
                        countries[code]?.let(::add)
                        val outbound = item.outbound
                        if (outbound != null) {
                            val facts = ProfileFacts.of(outbound, 1, null, "", false, false, item.subscription)
                            addAll(facts.terms())
                            if (facts.readable) {
                                val key = outbound.type to SubscriptionRefresh.hashOf(listOf(outbound))
                                val earlier = matches.putIfAbsent(key, item.id)
                                if (earlier != null) {
                                    duplicates.add(earlier)
                                    duplicates.add(item.id)
                                }
                            }
                        }
                    }
                }.joinToString(" ").lowercase(Locale.ROOT)
                Row(item.id, text, item.subscription, item.folder != null)
            }
            return LibraryIndex(rows, duplicates)
        }
    }
}
