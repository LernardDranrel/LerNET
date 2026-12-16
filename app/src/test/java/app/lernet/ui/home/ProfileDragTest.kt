package app.lernet.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileDragTest {
    private val group = Group("folder", "Folder", listOf("a", "b", "c"))

    @Test
    fun droppingAfterMemberAdjustsForSourceRemoval() {
        val zone = DrawerDropZone("member:c", DrawerZoneKind.MEMBER, Rect(0f, 100f, 300f, 160f), "folder", "c")
        val result = resolveDrawerDrop(
            Offset(100f, 150f), listOf(zone), setOf(zone.key), listOf(group), group.profileIds,
            draggedId = "a",
        )
        assertEquals(DrawerDrop("member:c", "folder", 2, after = true), result)
    }

    @Test
    fun folderHeaderAcceptsProfileAtEnd() {
        val zone = DrawerDropZone("group:folder", DrawerZoneKind.FOLDER, Rect(0f, 0f, 300f, 70f), "folder")
        val result = resolveDrawerDrop(
            Offset(100f, 30f), listOf(zone), setOf(zone.key), listOf(group), listOf("outside") + group.profileIds,
            draggedId = "outside",
        )
        assertEquals(DrawerDrop("group:folder", "folder", 3), result)
    }

    @Test
    fun subscriptionFolderRejectsIncomingAndOutgoingDrags() {
        val owned = group.copy(subscriptionUrl = "https://sub.example/s")
        val folder = DrawerDropZone("group:folder", DrawerZoneKind.FOLDER, Rect(0f, 0f, 300f, 70f), "folder")
        val member = DrawerDropZone("member:b", DrawerZoneKind.MEMBER, Rect(0f, 80f, 300f, 140f), "folder", "b")
        val ungrouped = DrawerDropZone("ungrouped", DrawerZoneKind.UNGROUPED, Rect(0f, 200f, 300f, 240f))
        assertEquals(
            null,
            resolveDrawerDrop(Offset(40f, 35f), listOf(folder), setOf(folder.key), listOf(owned), listOf("outside"), "outside"),
        )
        assertEquals(
            null,
            resolveDrawerDrop(Offset(40f, 100f), listOf(member), setOf(member.key), listOf(owned), owned.profileIds, "a"),
        )
        assertEquals(
            null,
            resolveDrawerDrop(Offset(40f, 210f), listOf(ungrouped), setOf(ungrouped.key), listOf(owned), owned.profileIds, "a"),
        )
    }

    @Test
    fun invisibleRowCannotReceiveDrop() {
        val zone = DrawerDropZone("group:folder", DrawerZoneKind.FOLDER, Rect(0f, 0f, 300f, 70f), "folder")
        val result = resolveDrawerDrop(
            Offset(100f, 30f), listOf(zone), emptySet(), listOf(group), group.profileIds,
            draggedId = "a",
        )
        assertEquals(null, result)
    }

    @Test
    fun rowEdgesSelfAndGapsHaveDistinctDestinations() {
        val own = DrawerDropZone("a", DrawerZoneKind.MEMBER, Rect(30f, 60f, 300f, 109f), "folder", "a")
        val next = DrawerDropZone("b", DrawerZoneKind.MEMBER, Rect(30f, 119f, 300f, 169f), "folder", "b")
        val header = DrawerDropZone("folder", DrawerZoneKind.FOLDER, Rect(0f, 0f, 300f, 50f), "folder")
        val root = DrawerDropZone("root", DrawerZoneKind.UNGROUPED, Rect(0f, 175f, 300f, 219f))
        val zones = listOf(own, next, header, root)
        fun at(y: Int) = resolveDrawerDrop(
            Offset(120f, y.toFloat()), zones, zones.map { it.key }.toSet(),
            listOf(group), group.profileIds, "a"
        )
        for (y in listOf(3, 48, 55, 81, 110, 115, 170, 230)) assertEquals("height $y", null, at(y))
        assertEquals(DrawerDrop("b", "folder", 0), at(121))
        assertEquals(DrawerDrop("b", "folder", 1, after = true), at(167))
        assertEquals("folder", at(25)?.groupId)
        assertEquals("root", at(195)?.targetKey)
    }

    @Test
    fun ungroupedReorderKeepsGroupedPositions() {
        val grouped = Group("folder", "Папка", listOf("g"))
        val shelf = LibraryLayout(listOf(grouped), listOf("g", "a", "b", "c"))
        val plan = requireNotNull(shelf.plan("b", null, 0, subscription = false))
        assertEquals(listOf("g", "b", "a", "c"), plan.order)
        assertEquals(listOf(grouped), plan.groups)
    }

    @Test
    fun movingOutOfFolderInsertsAmongUngrouped() {
        val grouped = Group("folder", "Папка", listOf("g"))
        val shelf = LibraryLayout(listOf(grouped), listOf("g", "a", "b"))
        val plan = requireNotNull(shelf.plan("g", null, 1, subscription = false))
        assertEquals(listOf("a", "g", "b"), plan.order)
        assertEquals(emptyList<String>(), plan.groups.single().profileIds)
    }
}
