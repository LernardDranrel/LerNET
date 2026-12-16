package app.lernet.desktop

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinError
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** A per-installation signal: an updater cannot accidentally close another portable copy. */
internal object WindowsUpdateShutdown {
    fun eventName(executable: String): String {
        val canonical = Path.of(executable).toAbsolutePath().normalize().toString().lowercase(Locale.ROOT)
        val hash = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "Local\\LerNET.Update.$hash"
    }

    /** Closing the listener while Windows is waking it must cancel a queued shutdown. */
    internal fun awaitSignal(stopped: AtomicBoolean, wait: () -> Int, onShutdown: () -> Unit) {
        var result = WinError.WAIT_TIMEOUT
        while (!stopped.get() && result == WinError.WAIT_TIMEOUT) result = wait()
        if (result == WinBase.WAIT_OBJECT_0 && !stopped.get()) onShutdown()
    }

    fun listen(onShutdown: () -> Unit): AutoCloseable? {
        if (!System.getProperty("os.name").startsWith("Windows")) return null
        val executable = ProcessHandle.current().info().command().orElse("")
        if (!executable.substringAfterLast('\\').equals("LerNET.exe", true)) return null
        return runCatching {
            val kernel = Kernel32.INSTANCE
            val handle = kernel.CreateEvent(null, false, false, eventName(executable)) ?: return null
            val stopped = AtomicBoolean(false)
            val thread = Thread({
                try {
                    awaitSignal(stopped, { kernel.WaitForSingleObject(handle, 500) }, onShutdown)
                } finally {
                    kernel.CloseHandle(handle)
                }
            }, "LerNET-update-shutdown")
            try {
                thread.isDaemon = true
                thread.start()
            } catch (failure: RuntimeException) {
                kernel.CloseHandle(handle)
                throw failure
            }
            AutoCloseable {
                stopped.set(true)
                if (Thread.currentThread() != thread) thread.join(1_500)
            }
        }.getOrNull()
    }
}
