package app.lernet.desktop

import java.nio.file.Path
import org.junit.Assert.*
import org.junit.Test

class StudioIsolationTest {
    @Test fun startupNeverForwardsThePreviewToTheProductionInstance() {
        val standard = Path.of("profiles", "LerNET")
        val studio = Path.of("profiles", "LerNET Studio Preview")
        assertEquals(Path.of("local", "LerNET"), WindowsWindowActivation.instanceRoot("local", standard))
        assertEquals(Path.of("local", "LerNET Studio Preview"), WindowsWindowActivation.instanceRoot("local", studio))
        assertNotEquals(WindowsWindowActivation.instanceRoot("local", standard), WindowsWindowActivation.instanceRoot("local", studio))
        assertEquals(studio, WindowsWindowActivation.instanceRoot("", studio))
        assertEquals(studio, WindowsWindowActivation.instanceRoot(null, studio))
        assertEquals("app/lernet/updates", DesktopUpdates.preferencesKey(false))
        assertNotEquals(DesktopUpdates.preferencesKey(true), DesktopUpdates.preferencesKey(false))
    }
}
