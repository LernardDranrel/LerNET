package app.lernet.desktop

import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.nio.file.Path

internal object WindowsWindowActivation {
    private interface SessionApi : StdCallLibrary {
        fun ProcessIdToSessionId(process: Int, session: IntByReference): Boolean
    }
    private interface ForegroundApi : StdCallLibrary {
        fun AllowSetForegroundWindow(process: Int): Boolean
    }
    private val windows get() = System.getProperty("os.name").startsWith("Windows")

    internal fun instanceRoot(local: String?, profile: Path): Path =
        local?.takeIf { it.isNotBlank() }?.let { Path.of(it).resolve(profile.fileName) } ?: profile

    fun directory(): Path {
        val local = instanceRoot(System.getenv("LOCALAPPDATA"), DesktopStore.defaultDirectory())
        val session = IntByReference()
        if (windows) {
            check(Native.load("kernel32", SessionApi::class.java).ProcessIdToSessionId(ProcessHandle.current().pid().toInt(), session)) {
                "Не удалось определить сеанс Windows для окна LerNET"
            }
        }
        return local.resolve("instances").resolve(session.value.toString())
    }

    fun allowForeground(owner: Long) {
        if (windows) Native.load("user32", ForegroundApi::class.java).AllowSetForegroundWindow(owner.toInt())
    }
}
