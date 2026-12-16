package app.lernet.config.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayNamesTest {
    @Test
    fun feedbackWithoutAParentRowCanIdentifyEveryCassetteAndFolder() {
        val folders = linkedMapOf("west" to "Работа", "home" to "Дом", "travel" to "В дороге")
        val names = linkedMapOf(
            "west" to "Резерв", "w" to "Резерв", "h" to "резерв", "none" to "Резерв",
            "literal" to "Резерв · Дом", "clash" to "В дороге", "plain" to "Амстердам",
        )
        val members = mapOf("west" to listOf("west", "w"), "home" to listOf("h", "plain"))
        val labels = LibraryLabels(folders, names, members)
        assertEquals("Резерв · №1", labels.standaloneProfiles["west"])
        assertEquals("Резерв · №2", labels.standaloneProfiles["w"])
        assertEquals("резерв · Дом · №1", labels.standaloneProfiles["h"])
        assertEquals("Резерв · Без папки", labels.standaloneProfiles["none"])
        assertEquals("В дороге · Без папки", labels.standaloneProfiles["clash"])
        assertEquals("Резерв · Дом", labels.standaloneProfiles["literal"])
        assertEquals("Амстердам", labels.standaloneProfiles["plain"])
        assertEquals("резерв", labels.profiles["h"])
        val all = labels.standaloneProfiles.values + labels.folders.values
        assertEquals(all, DisplayNames.distinct(all))
    }

    @Test fun anActualNumberedNameTakesPriorityAndCannotStealAnotherRowsLabel() {
        val inputs = listOf("Офис", " офис ", "ОФИС  · №1", "Офис · №2", "Город", "Город")
        val expected = listOf("Офис · №3", "офис · №4", "ОФИС  · №1", "Офис · №2", "Город · №1", "Город · №2")
        assertEquals(expected, DisplayNames.distinct(inputs))
        assertEquals(expected, DisplayNames.distinct(expected))
        assertEquals(" офис ", inputs[1])
    }

    @Test fun theFolderOrderIsIndependentOfTheDatabaseOrderAndOnlySiblingsNeedNumbers() {
        val folders = linkedMapOf("west" to "База", "north" to "База", "other" to "База · №2")
        val names = linkedMapOf("de" to "Выход", "nl" to "Выход", "ch" to "Выход", "no" to "Выход")
        val labels = LibraryLabels(folders, names, mapOf("west" to listOf("nl", "missing", "de"), "north" to listOf("ch")))
        assertEquals("Выход · №1", labels.profiles["nl"])
        assertEquals("Выход · №2", labels.profiles["de"])
        assertEquals("База · №1", labels.owner("de"))
        assertEquals("Выход", labels.profiles["ch"])
        assertEquals("База · №3", labels.owner("ch"))
        assertEquals("Выход", labels.profiles["no"])
        assertNull(labels.owner("no"))
        assertNull(labels.owner(null))
        assertNull(labels.profiles["missing"])
        assertEquals(names.keys, labels.profiles.keys)
    }

    @Test fun anOverviewNeverOffersAnUnrelatedFolderOrGuessesBetweenFolders() {
        val labels = LibraryLabels(
            mapOf("x" to "База", "y" to "База"), mapOf("a" to "A", "b" to "B", "c" to "C"),
            mapOf("x" to listOf("a"), "y" to listOf("b"))
        )
        val both = setOf("x", "y")
        val all = labels.profiles.keys
        assertNull(labels.boostTarget(all, null, both))
        assertEquals("y", labels.boostTarget(all, "y", both))
        assertEquals("x", labels.boostTarget(all, "y", setOf("x")))
        assertEquals("y", labels.boostTarget(setOf("b", "c"), "x", both))
        assertNull(labels.boostTarget(setOf("c"), "x", both))
        assertNull(labels.boostTarget(all, "x", emptySet()))
    }

    @Test fun blankAndNestedSuffixesAndLongRunsOfReservedNamesStayUnambiguous() {
        val names = listOf("", "Без названия", "Выход", "Выход", "Выход · №1", "Выход · №1") +
            (1..2000).map { "Выход · №$it" }
        val results = DisplayNames.distinct(names)
        assertTrue(results.none { it.isBlank() })
        assertEquals(names.size, results.distinct().size)
        assertEquals("Выход · №2001", results[2])
    }
}
