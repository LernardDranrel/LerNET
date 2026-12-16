package app.lernet.engine.boost

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Only this installation's private route directory is eligible. A restored plan can contain an old
 * absolute path. Its file name and parent must both match before it can be retired.
 */
internal class BoostRuleStorage(path: Path) {
    private val directory = path.toAbsolutePath().normalize()
    private var installed: BoostAutoPlan? = null

    /** Run after the old native session and its observer have stopped. Retries reuse their files. */
    @Synchronized fun replace(plan: BoostAutoPlan?, now: Long) {
        val keep = plan?.exits.orEmpty().mapTo(hashSetOf()) { it.ruleSet + ".json" }
        val former = installed
        installed = plan
        if (!runCatching { Files.isDirectory(directory, NOFOLLOW_LINKS) }.getOrDefault(false)) return
        former?.exits?.forEach { exit ->
            runCatching {
                val name = exit.ruleSet + ".json"
                val expected = directory.resolve(name)
                if (FILE.matches(name) &&
                    name !in keep &&
                    expected == Paths.get(exit.file).toAbsolutePath().normalize() &&
                    Files.isRegularFile(expected, NOFOLLOW_LINKS)
                ) {
                    BoostFiles.discard(expected)
                }
            }
        }
        // A crash can strand a plan before it is attached. Leave new preparations alone.
        runCatching {
            Files.newDirectoryStream(directory).use { files ->
                for (file in files) {
                    runCatching {
                        val name = file.fileName.toString()
                        val owned = FILE.matches(name) || TEMP.matches(name)
                        if (owned && name !in keep &&
                            Files.isRegularFile(file, NOFOLLOW_LINKS) &&
                            Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toMillis() <= now - BoostJournal.DAY_MS
                        ) {
                            Files.deleteIfExists(file)
                        }
                    }
                }
            }
        }
    }

    private companion object {
        val FILE = Regex("""boost-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}-auto-[0-9]+\.json""")
        val TEMP = Regex("""\.boost-[0-9]+\.tmp""")
    }
}
