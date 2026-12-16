package app.lernet.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DeviceAppTest {
    private val regular = DeviceApp("Editor", "test.editor", system = false)
    private val system = DeviceApp("Calendar", "test.calendar", system = true)
    private val known = listOf(regular, system)

    @Test fun missingAppsRemainRemovableEvenWhenAndroidHidesSystemPackages() {
        val missing = "test.removed"
        val review = setOf(system.packageName, missing)
        val rows = orderedExceptions(known, review, review, "", showSystem = false, onlyExceptions = true)
        assertEquals(listOf(system.packageName, missing), rows.map { it.packageName })
        assertFalse(rows.last().listed)
        val match = orderedExceptions(known, review, review, " REMOVED ", showSystem = false, onlyExceptions = true)
        assertEquals(listOf(rows.last()), match)
    }

    @Test fun aSecondTapAtTheSamePositionCanUndoTheFirstEdit() {
        val original = setOf(system.packageName)
        val additions = original + regular.packageName
        val before = orderedExceptions(known, original, original, "", showSystem = false, onlyExceptions = false)
        val after = orderedExceptions(known, additions, original, "", showSystem = false, onlyExceptions = false)
        assertEquals(listOf(system, regular), before)
        assertEquals(before, after)
    }
}
