package app.lernet.config.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class LibraryPlacementTest {
    private val saved = listOf(
        Group("first", "First", listOf("a", "b", "c"), connection = FolderConnection(countries = mapOf("b" to "NL"))),
        Group("last", "Last", listOf("d", "e")),
        Group("sub", "Owned", listOf("z"), subscriptionUrl = "https://sub.example"),
    )
    private val order = listOf("x", "a", "b", "c", "d", "e", "y", "z")

    @Test fun forwardBackwardAndUndoUseTheCurrentAnchors() {
        val moved = LibraryPlacement.plan(saved, order, "b", "last", 1, false)!!
        assertEquals(listOf("a", "c"), moved.groups[0].profileIds)
        assertFalse("b" in moved.groups[0].connection.countries)
        assertEquals(listOf("d", "b", "e"), moved.groups[1].profileIds)
        assertEquals("NL", moved.groups[1].connection.countries["b"])
        val edited = moved.groups.toMutableList()
        edited[0] = edited.first().copy(name = "Changed", profileIds = listOf("new", "a", "c"))
        val restored = LibraryPlacement.plan(edited, listOf("new") + moved.order, "b", "first", -1, false, moved.move)!!
        assertEquals(listOf("new", "a", "b", "c"), restored.groups[0].profileIds)
        assertEquals("Changed", restored.groups[0].name)
        assertEquals("NL", restored.groups[0].connection.countries["b"])
        assertEquals(listOf("new") + order, restored.order)
        assertNull(LibraryPlacement.plan(restored.groups, restored.order, "b", "first", -1, false, moved.move))
    }

    @Test fun placingBeforeAnUngroupedItemFromAFolderRequiresTheAnchorAndKeepsUndo() {
        val moved = LibraryPlacement.plan(saved, order, "b", null, 0, false, beforeId = "y")!!
        assertEquals(listOf("x", "b", "y"), moved.order.filter { it in setOf("x", "b", "y") })
        assertEquals("y", moved.move.to.next)
        assertNull(LibraryPlacement.plan(saved, order, "b", null, 0, false, beforeId = "e"))
        assertNull(LibraryPlacement.plan(saved, order, "b", null, 0, false, beforeId = "gone"))
        val restored = LibraryPlacement.plan(moved.groups, moved.order, "b", "first", -1, false, moved.move)!!
        assertEquals(order, restored.order)
        assertEquals(saved, restored.groups)
    }

    @Test fun staleTargetsProtectedFoldersAndDroppedItemsCannotDetachASource() {
        assertNull(LibraryPlacement.plan(saved, order, "b", "missing", 0, false))
        assertNull(LibraryPlacement.plan(saved, order, "b", "sub", 0, false))
        assertNull(LibraryPlacement.plan(saved, order, "z", "first", 0, false))
        assertNull(LibraryPlacement.plan(saved, order, "x", "first", 0, true))
        assertNull(LibraryPlacement.plan(saved, order, "missing", "first", 0, false))
        assertSame(saved, GroupLayout.moveProfile(saved, "b", "missing", 1))
        assertSame(saved, GroupLayout.moveProfile(saved, "b", "sub", 1))
        val moved = LibraryPlacement.plan(saved, order, "b", null, 1, false)!!
        assertEquals(listOf("x", "b", "y"), moved.order.filter { it in setOf("x", "b", "y") })
        val restored = LibraryPlacement.plan(moved.groups, moved.order, "b", "first", 1, false, moved.move)!!
        assertEquals(saved, restored.groups)
        assertEquals(order, restored.order)
    }

    @Test fun sequentialDropsAtEveryLegalIndexKeepTheFlatAndGroupedViewsInAgreement() {
        val candidates = listOf("a", "b", "c", "d", "e", "x", "y")
        val folders = listOf("first", "last", null)
        var groups = saved
        var flat = order
        repeat(420) { round ->
            val id = candidates[round % candidates.size]
            val target = folders[round % folders.size]
            val placement = LibraryPlacement.plan(groups, flat, id, target, (round / 3) % 8 - 1, false) ?: return@repeat
            groups = placement.groups
            flat = placement.order
            assertEquals(order.sorted(), flat.sorted())
            val grouped = groups.flatMap { it.profileIds }
            assertEquals(grouped.size, grouped.distinct().size)
            groups.forEach { assertEquals(it.profileIds, flat.filter(it.profileIds::contains)) }
        }
    }
}
