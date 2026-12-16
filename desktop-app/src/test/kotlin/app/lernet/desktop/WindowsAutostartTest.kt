package app.lernet.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsAutostartTest {
    @Test
    fun taskStartsLerNetAtSignInWithTheAutostartArgument() {
        val xml = WindowsAutostart.taskXml(Path.of("C:\\Program Files\\LerNET\\LerNET.exe"), "PC\\Лернард & Co", elevated = true)
        assertTrue(xml.contains("<LogonTrigger>"))
        assertTrue(xml.contains("<Arguments>--autostart</Arguments>"))
        assertTrue(xml.contains("<Command>C:\\Program Files\\LerNET\\LerNET.exe</Command>"))
        assertTrue(xml.contains("<WorkingDirectory>C:\\Program Files\\LerNET</WorkingDirectory>"))
        assertTrue(xml.contains("<RunLevel>HighestAvailable</RunLevel>"))
        assertTrue(xml.contains("<UserId>PC\\Лернард &amp; Co</UserId>"))
        assertTrue(xml.contains("<ExecutionTimeLimit>PT0S</ExecutionTimeLimit>"))
        assertTrue(WindowsAutostart.taskXml(Path.of("C:\\L\\LerNET.exe"), "u", elevated = false).contains("LeastPrivilege"))
    }

    @Test
    fun autostartIsOnByDefaultAlsoForOldSettingsFiles() {
        assertTrue(StoredState().autostart)
        val dir = Files.createTempDirectory("lernet-autostart-old")
        Files.writeString(dir.resolve("state.json"), """{"tunMtu":1500}""")
        assertTrue(DesktopStore(dir).load().autostart)
    }

    @Test
    fun switchingTheSettingSyncsWindowsAndSaysWhenItFails() {
        val dir = Files.createTempDirectory("lernet-autostart")
        val calls = LinkedBlockingQueue<Boolean>()
        DesktopController(DesktopStore(dir), signInSync = {
            calls.put(it)
            WindowsAutostart.Outcome.Failed("отказ")
        }).use { controller ->
            controller.settings.setAutostart(false)
            assertEquals(false, calls.poll(5, TimeUnit.SECONDS))
            assertFalse(controller.state.value.saved.autostart)
            val deadline = System.currentTimeMillis() + 5_000
            while (controller.state.value.message != "отказ" && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertEquals("отказ", controller.state.value.message)
            assertEquals("Не подтверждено", controller.state.value.startup?.label)
            controller.settings.syncAutostart { desired ->
                assertFalse(desired)
                WindowsAutostart.Outcome.Done
            }
            val finish = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (controller.state.value.startup?.outcome == null && System.nanoTime() < finish) Thread.sleep(10)
            assertEquals("Вручную", controller.state.value.startup?.label)
            assertEquals("", controller.state.value.message)
        }
    }

    @Test
    fun overlappingWritesFinishWithTheMostRecentChoiceAndIgnoreAnOlderRefusal() {
        val dir = Files.createTempDirectory("lernet-autostart-order")
        val start = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val order = CopyOnWriteArrayList<Boolean>()
        DesktopController(DesktopStore(dir), signInSync = { desired ->
            if (desired) {
                start.countDown()
                gate.await(5, TimeUnit.SECONDS)
                order.add(desired)
                WindowsAutostart.Outcome.Failed("устарело")
            } else {
                order.add(desired)
                finished.countDown()
                WindowsAutostart.Outcome.Done
            }
        }).use { controller ->
            controller.settings.setAutostart(true)
            assertTrue(start.await(5, TimeUnit.SECONDS))
            controller.settings.setAutostart(false)
            assertFalse(finished.await(100, TimeUnit.MILLISECONDS))
            gate.countDown()
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (controller.state.value.startup?.outcome == null && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(listOf(true, false), order.toList())
            assertFalse(controller.state.value.saved.autostart)
            assertEquals("Вручную", controller.state.value.startup?.label)
            assertFalse(controller.state.value.message.contains("устарело"))
        }
    }

    @Test
    fun sessionMarksTellACrashFromACleanExitAndRememberTheVpn() {
        val dir = Files.createTempDirectory("lernet-marks")
        DesktopSessionMarks(dir).vpnWanted("a".repeat(64))
        val afterCrash = DesktopSessionMarks(dir)
        assertTrue(afterCrash.previousSessionCrashed)
        assertTrue(afterCrash.resumeWanted)
        afterCrash.closedCleanly()
        val afterExit = DesktopSessionMarks(dir)
        assertFalse(afterExit.previousSessionCrashed)
        assertTrue(afterExit.resumeWanted)
        afterExit.vpnStopped()
        assertFalse(DesktopSessionMarks(dir).resumeWanted)
    }

    @Test
    fun crashOfThePreviousSessionIsSaidAtStart() {
        val dir = Files.createTempDirectory("lernet-crash")
        DesktopSessionMarks(dir).vpnWanted("a".repeat(64))
        DesktopController(DesktopStore(dir)).use { controller ->
            assertEquals(DesktopSessionMarks.CRASH_NOTICE, controller.state.value.message)
        }
        // close() was clean: the next start says nothing.
        DesktopController(DesktopStore(dir)).use { controller ->
            assertEquals("", controller.state.value.message)
        }
    }

    @Test
    fun crashGuardHintSaysWhatHappensWhenLerNetItselfCrashes() {
        assertTrue(SecurityTexts.CRASH_GUARD_HINT.contains("Если аварийно закроется сам LerNET, Windows снимет эту защиту"))
    }

    @Test
    fun switchingToExpertMeansTheBasicVpnIsNotBroughtBackAtSignIn() {
        val dir = Files.createTempDirectory("lernet-expert-resume")
        val controller = DesktopController(DesktopStore(dir))
        controller.sessionMarks.vpnWanted("a".repeat(64))
        controller.reserveExpertMode(requireNotNull(controller.expertOrigin()))
        assertFalse(DesktopSessionMarks(dir).resumeWanted)
        controller.releaseExpertMode()
        controller.close()
    }
}
