package app.lernet.desktop

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A package smoke test is a first launch. It must not open the user's library, adopt subscriptions,
 * acknowledge a previous crash or change the resume flags of a running installation.
 */
internal fun verifyDesktopStartup(marker: Path, launch: (DesktopStore, () -> Unit) -> Unit) {
    val result = marker.toAbsolutePath().normalize()
    require(Files.notExists(result, LinkOption.NOFOLLOW_LINKS)) { "Startup marker already exists" }
    val scratch = Files.createTempDirectory(result.parent, ".lernet-startup-")
    val ready = AtomicBoolean()
    try {
        launch(DesktopStore(scratch)) { ready.set(true) }
    } finally {
        // Only this invocation's new directory. Files.walk does not follow symbolic links.
        Files.walk(scratch).use { files ->
            files.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }
    check(ready.get()) { "LerNET closed before the first window was ready" }
    Files.writeString(result, "ready", StandardOpenOption.CREATE_NEW)
}
