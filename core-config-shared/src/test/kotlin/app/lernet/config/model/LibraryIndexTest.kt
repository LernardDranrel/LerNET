package app.lernet.config.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryIndexTest {
    private fun item(
        id: String,
        host: String,
        name: String = "Дом",
        owner: String? = "Семья",
        country: String? = null,
        subscription: Boolean = false,
        credential: String = "private-value"
    ) =
        LibraryItem(
            id, name, owner, country, subscription,
            NormalizedOutbound(
                "out-$id", "hidden-tag", "vless",
                """{"type":"vless","tag":"$id","server":"$host","server_port":444,""" +
                    """"transport":{"type":"ws","path":"uri-secret"},"uuid":"$credential",""" +
                    """"tls":{"enabled":true,"reality":{"enabled":true,"public_key":"not-searchable"}}}"""
            )
        )

    @Test fun lookupSupportsCombinedLabelsButNeverIndexesCredentialFields() {
        val rows = listOf(
            item("a", "edge.example", country = "NL"),
            item(
                "b", "second.example", "🇩🇪 Berlin",
                subscription = true
            ),
            item("c", "one.example", "Office", owner = null)
        )
        val index = LibraryIndex.create(rows, detailed = true)
        fun find(query: String) = index.find(query, LibraryFilter.ALL, emptySet())
        assertEquals(setOf("a"), find("  семья  Нидерланды  VLESS 444  edge  WS  TLS  REALITY  "))
        assertEquals(setOf("a"), find("netherlands"))
        assertEquals(setOf("b"), find("Germany"))
        assertEquals(setOf("b"), find("bErLiN"))
        assertEquals(setOf("a", "b"), find("СЕМЬЯ"))
        for (sensitive in listOf("private-value", "uri-secret", "hidden-tag", "not-searchable")) assertTrue(find(sensitive).isEmpty())
    }

    @Test fun twoMatchingServersWithDifferentKeysAreDistinctSources() {
        val rows = listOf(
            item("a", "same.example"), item("b", "same.example", owner = null),
            item("c", "same.example", credential = "other", subscription = true)
        )
        val index = LibraryIndex.create(rows, true)
        fun filter(mode: LibraryFilter) = index.find("", mode, setOf("b", "missing"))
        assertEquals(setOf("a", "b"), filter(LibraryFilter.REPEATED))
        assertEquals(setOf("b"), filter(LibraryFilter.UNGROUPED))
        assertEquals(setOf("a", "b"), filter(LibraryFilter.LOCAL))
        assertEquals(setOf("c"), filter(LibraryFilter.SUBSCRIPTIONS))
        assertEquals(setOf("b"), filter(LibraryFilter.FAILED))
        assertEquals(listOf("a", "b", "c"), filter(LibraryFilter.ALL).toList())
    }
}
