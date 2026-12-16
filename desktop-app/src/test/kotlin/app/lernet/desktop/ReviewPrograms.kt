package app.lernet.desktop

import java.io.File

/** No screenshots or interactions in the review should enumerate the host's programme list. */
internal object ReviewPrograms : ProgramSource {
    override fun current() = listOf(
        WindowsAppEntry("Почта", File("C:\\Tools\\Mail.exe"), running = true),
        WindowsAppEntry("Плеер", File("D:\\Media\\Player.exe"), running = true),
        WindowsAppEntry("Монтаж", File("D:\\Video\\Studio.exe"), running = true),
    )
    override fun entries() = listOf(
        WindowsAppEntry("Архив", File("C:\\Backup\\!Archive.exe"), installed = true),
        WindowsAppEntry("Другая копия", File("D:\\Lab\\Mail.exe"), installed = true),
    )
    override fun icon(entry: WindowsAppEntry) = null
    override fun choose() = File("C:\\Tools\\My Window.exe")
}
