package app.lernet.desktop

import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinError
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsUpdateShutdownTest {
    @Test fun timeoutsWaitAndOneSignalClosesExactlyOnce() {
        val sequence = ArrayDeque(listOf(WinError.WAIT_TIMEOUT, WinError.WAIT_TIMEOUT, WinBase.WAIT_OBJECT_0))
        var shutdowns = 0
        WindowsUpdateShutdown.awaitSignal(AtomicBoolean(false), sequence::removeFirst) { shutdowns++ }
        assertTrue(sequence.isEmpty())
        assertEquals(1, shutdowns)
    }

    @Test fun stoppedOrFailedListenersNeverCloseTheApplication() {
        val stopped = AtomicBoolean(false)
        val unexpected = { error("No live shutdown request") }
        WindowsUpdateShutdown.awaitSignal(stopped, { -1 }, unexpected)
        WindowsUpdateShutdown.awaitSignal(stopped, {
            stopped.set(true)
            WinBase.WAIT_OBJECT_0
        }, unexpected)
        WindowsUpdateShutdown.awaitSignal(stopped, unexpected, unexpected)
    }

    @Test fun shutdownSignalIsScopedToInstallationAndCaseInsensitiveOnWindows() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val name = WindowsUpdateShutdown.eventName("C:\\Fixtures\\LerNET\\LerNET.exe")
        assertEquals(name, WindowsUpdateShutdown.eventName("c:\\fixtures\\lernet\\lernet.exe"))
        assertNotEquals(name, WindowsUpdateShutdown.eventName("C:\\Portable\\LerNET.exe"))
        assertTrue(name.matches(Regex("Local\\\\LerNET\\.Update\\.[a-f0-9]{64}")))
    }
}
