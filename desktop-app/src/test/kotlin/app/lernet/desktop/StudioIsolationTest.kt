package app.lernet.desktop

import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StudioIsolationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun verificationUsesAnEmptyLibraryAndPublishesTheMarkerOnlyAfterTheWindowClosed() {
        val root = temp.root.toPath()
        val marker = root.resolve("startup-ready.txt")
        val sentinel = root.resolve("session.json")
        Files.writeString(sentinel, "user-data")
        verifyDesktopStartup(marker) { store, signal ->
            val scratch = store.workDirectory()
            assertNotEquals(DesktopStore.defaultDirectory(), scratch)
            assertEquals(root, scratch.parent)
            assertTrue(store.load().profiles.isEmpty())
            store.save(store.load())
            signal()
            assertFalse(Files.exists(marker))
        }
        assertEquals("ready", Files.readString(marker))
        assertEquals("user-data", Files.readString(sentinel))
        assertEquals(setOf("session.json", "startup-ready.txt"), temp.root.list()!!.toSet())
        assertThrows(IllegalArgumentException::class.java) {
            verifyDesktopStartup(sentinel) { _, _ -> fail("refuse an existing file before allocating an app") }
        }
        assertEquals("user-data", Files.readString(sentinel))
    }

    @Test fun failedStartupHasNoStaleSuccessMarkerOrWorkingProfile() {
        val marker = temp.root.toPath().resolve("early-close.txt")
        assertThrows(IllegalStateException::class.java) {
            verifyDesktopStartup(marker) { store, _ -> store.save(store.load()) }
        }
        assertTrue(temp.root.list()!!.isEmpty())
    }

    @Test fun theStudioTitleIdentifiesThePreviewInTheTaskbarAndTray() {
        val old = System.getProperty("lernet.preview")
        val channel = System.getProperty("lernet.preview.channel")
        try {
            System.setProperty("lernet.preview.channel", "studio")
            System.setProperty("lernet.preview", "true")
            assertEquals("LerNET Студия", DesktopStore.windowLabel)
            assertEquals("LerNET Studio Preview", DesktopStore.defaultDirectory().fileName.toString())
            System.setProperty("lernet.preview", "false")
            assertEquals("LerNET", DesktopStore.windowLabel)
            assertEquals("LerNET", DesktopStore.defaultDirectory().fileName.toString())
        } finally {
            if (channel == null) System.clearProperty("lernet.preview.channel") else System.setProperty("lernet.preview.channel", channel)
            if (old == null) System.clearProperty("lernet.preview") else System.setProperty("lernet.preview", old)
        }
    }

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
