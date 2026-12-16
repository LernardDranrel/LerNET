package app.lernet.ui.nav

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceLayoutTest {
    @Test fun shortPagesShareOneRowAsSoonAsBothSetsOfCommandsFit() {
        val narrow = WorkspaceLayout(611.dp, 320.dp, 1f, secondary = true, withSections = true, hasIme = false)
        val wide = WorkspaceLayout(612.dp, 320.dp, 1f, secondary = true, withSections = true, hasIme = false)
        assertFalse(narrow.top)
        assertTrue(narrow.space.footer)
        assertTrue(wide.joined)
        assertTrue(wide.top)
        assertFalse(wide.bottom)
        assertFalse(wide.space.footer)
    }

    @Test fun keyboardAndLargeTextLeaveTheWholeHeightForEditing() {
        val layout = WorkspaceLayout(820.dp, 500.dp, 1.5f, secondary = true, withSections = true, hasIme = true)
        assertEquals(WorkspaceSpace(short = true, typing = true, footer = false), layout.space)
        assertFalse(layout.top)
        assertFalse(layout.joined)
        assertFalse(layout.bottom)
    }

    @Test fun theHomeToolbarAndAnEditorWithoutSectionsHaveDifferentOwners() {
        val home = WorkspaceLayout(360.dp, 700.dp, 1f, secondary = false, withSections = true, hasIme = false)
        val editor = WorkspaceLayout(360.dp, 300.dp, 1f, secondary = true, withSections = false, hasIme = false)
        assertFalse(home.top)
        assertTrue(home.space.footer)
        assertTrue(editor.top)
        assertFalse(editor.space.footer)
    }
}
