package app.lernet.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

internal data class WindowsAppEntry(
    val label: String,
    val executable: File,
    val running: Boolean = false,
    val installed: Boolean = false,
) {
    val processName: String get() = executable.name
}

/** An explicit local inventory. Never look up an imported process value or reach a mapped drive. */
internal object WindowsAppCatalog {
    private fun local(file: File) = WindowsProcessIdentity.localFile(file.path)
    private fun localProgram(file: File) = file.extension.equals("exe", true) && local(file) && file.isFile

    fun running(): List<WindowsAppEntry> = merge(runningApps())

    fun installed(): List<WindowsAppEntry> = merge(installedApps() + startMenuApps())

    fun merge(collected: List<WindowsAppEntry>): List<WindowsAppEntry> = collected.groupBy {
        it.executable.absolutePath
    }.values.map { matches ->
        val preferred = matches.firstOrNull { it.installed && it.label != it.processName } ?: matches.first()
        preferred.copy(running = matches.any { it.running }, installed = matches.any { it.installed })
    }.sortedWith(compareBy<WindowsAppEntry> { it.label.lowercase() }.thenBy { it.processName.lowercase() })

    private fun runningApps(): List<WindowsAppEntry> = ProcessHandle.allProcesses().use { stream ->
        stream.map { it.info().command().orElse(null) }
            .filter { it != null && it.endsWith(".exe", ignoreCase = true) }
            .map { File(it) }
            .filter(::localProgram)
            .map { WindowsAppEntry(it.nameWithoutExtension, it, running = true) }
            .toList()
    }

    private fun installedApps(): List<WindowsAppEntry> {
        val roots = listOf(WinReg.HKEY_CURRENT_USER, WinReg.HKEY_LOCAL_MACHINE)
        val keys = listOf(
            "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
            "SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
        )
        return roots.flatMap { root ->
            keys.flatMap { key ->
                runCatching { Advapi32Util.registryGetKeys(root, key).toList() }.getOrDefault(emptyList()).mapNotNull { sub ->
                    val path = "$key\\$sub"
                    val label = registryString(root, path, "DisplayName")?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    val iconPath = registryString(root, path, "DisplayIcon")?.let(::executableFromIcon)
                    val location = registryString(root, path, "InstallLocation")?.let(::File)
                    val file = iconPath ?: location?.takeIf { local(it) && it.isDirectory }?.listFiles()
                        ?.filter {
                            localProgram(it) &&
                                !it.name.contains("uninstall", ignoreCase = true) &&
                                !it.name.contains("update", ignoreCase = true)
                        }
                        ?.singleOrNull()
                    file?.takeIf(::localProgram)?.let { WindowsAppEntry(label, it, installed = true) }
                }
            }
        }
    }

    private fun registryString(root: WinReg.HKEY, key: String, name: String): String? = runCatching {
        Advapi32Util.registryGetStringValue(root, key, name)
    }.getOrNull()

    internal fun executableFromIcon(value: String): File? {
        val expanded = Regex("%([^%]+)%").replace(value) { match ->
            System.getenv(match.groupValues[1]) ?: match.value
        }
        val end = expanded.indexOf(".exe", ignoreCase = true)
        if (end < 0) return null
        return File(expanded.substring(0, end + 4).trim().trim('"')).takeIf(::localProgram)
    }

    private fun shortcutsIn(directory: File, depth: Int = 0): Sequence<File> = sequence {
        if (depth >= 16) return@sequence
        for (file in directory.listFiles().orEmpty()) {
            if (!local(file)) continue
            if (file.isDirectory) {
                yieldAll(shortcutsIn(file, depth + 1))
            } else if (file.extension.equals("lnk", true) && file.isFile) {
                yield(file)
            }
        }
    }

    private fun startMenuApps(): List<WindowsAppEntry> = runCatching {
        // Enumerate only plain, local folders. No recursive shell traversal, even for junctions.
        val shortcuts = listOfNotNull(System.getenv("APPDATA"), System.getenv("ProgramData"))
            .asSequence().map { File(it, "Microsoft\\Windows\\Start Menu\\Programs") }
            .filter { local(it) && it.isDirectory }
            .flatMap { root -> shortcutsIn(root) }
            .map { it.path }.take(4096).toList()
        if (shortcuts.isEmpty()) return@runCatching emptyList()
        val script = """
            [Console]::InputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new(${'$'}false)
            ${'$'}shell = New-Object -ComObject WScript.Shell
            while (${'$'}null -ne (${'$'}path = [Console]::ReadLine())) {
                try {
                    ${'$'}link = ${'$'}shell.CreateShortcut(${'$'}path)
                    if (${'$'}link.TargetPath -match '\.exe${'$'}') {
                        [Console]::Out.WriteLine([IO.Path]::GetFileNameWithoutExtension(${'$'}path) + "`t" + ${'$'}link.TargetPath)
                    }
                } catch { }
            }
        """.trimIndent()
        val powershell = File(System.getenv("SystemRoot"), "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
        if (!localProgram(powershell)) return@runCatching emptyList()
        val process = ProcessBuilder(powershell.path, "-NoProfile", "-NonInteractive", "-Command", script)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            // Pipe names as data. No inventory is written to the user's temporary files.
            val sender = CompletableFuture.runAsync {
                process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    shortcuts.forEach { path -> writer.appendLine(path) }
                }
            }
            val result = CompletableFuture.supplyAsync {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.take(4096).mapNotNull { line ->
                        val parts = line.split('\t', limit = 2)
                        if (parts.size != 2) return@mapNotNull null
                        File(parts[1]).takeIf(::localProgram)?.let { WindowsAppEntry(parts[0], it, installed = true) }
                    }.toList()
                }
            }
            if (!process.waitFor(12, TimeUnit.SECONDS)) return@runCatching emptyList()
            sender.get(1, TimeUnit.SECONDS)
            result.get(2, TimeUnit.SECONDS)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }.getOrDefault(emptyList())
}
