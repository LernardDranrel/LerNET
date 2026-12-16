package app.lernet.desktop

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import javax.swing.SwingUtilities

/** Consult the Windows catalogue only when the owner opens this picker. */
internal interface ProgramSource {
    fun current(): List<WindowsAppEntry> = emptyList()
    fun entries(): List<WindowsAppEntry>
    fun choose(): File?
    fun icon(entry: WindowsAppEntry): ImageBitmap?
}

private object InstalledPrograms : ProgramSource {
    override fun current() = WindowsAppCatalog.running()
    override fun entries() = WindowsAppCatalog.installed()
    override fun choose() = chooseWindowsExecutable()
    override fun icon(entry: WindowsAppEntry) = WindowsProcessIdentity.resolveObservation(entry.executable.absolutePath)?.icon
}

internal val LocalProgramSource = staticCompositionLocalOf<ProgramSource> { InstalledPrograms }

private fun chooseWindowsExecutable(): File? {
    var chosen: File? = null
    SwingUtilities.invokeAndWait {
        chosen = DesktopDocument.program().choose()?.toFile()
    }
    return chosen?.also { file ->
        require(file.extension.equals("exe", ignoreCase = true) && file.isFile) { "Expected a Windows executable" }
    }
}
