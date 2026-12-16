package app.lernet.desktop

import app.lernet.desktop.win32.Kernel32
import app.lernet.desktop.win32.User32
import com.sun.jna.ptr.IntByReference
import java.nio.file.Path

internal object WindowsWindowActivation {
    private val windows get() = System.getProperty("os.name").startsWith("Windows")

    internal fun instanceRoot(local: String?, profile: Path): Path =
        local?.takeIf { it.isNotBlank() }?.let { Path.of(it).resolve(profile.fileName) } ?: profile

    fun directory(): Path {
        val local = instanceRoot(System.getenv("LOCALAPPDATA"), DesktopStore.defaultDirectory())
        val session = IntByReference()
        if (windows) {
            check(Kernel32.INSTANCE.ProcessIdToSessionId(ProcessHandle.current().pid().toInt(), session)) {
                "Не удалось определить сеанс Windows для окна LerNET"
            }
        }
        return local.resolve("instances").resolve(session.value.toString())
    }

    fun allowForeground(owner: Long) {
        if (windows) User32.INSTANCE.AllowSetForegroundWindow(owner.toInt())
    }
}
