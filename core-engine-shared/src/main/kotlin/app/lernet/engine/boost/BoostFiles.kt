package app.lernet.engine.boost

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** A file watch can briefly hold the old Windows handle without FILE_SHARE_DELETE. Never truncate a live rule set. */
internal object BoostFiles {
    fun publish(staged: Path, target: Path) = onAvailable {
        Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun discard(path: Path) = onAvailable { Files.deleteIfExists(path) }

    internal fun <T> onAvailable(
        windows: Boolean = File.separatorChar == '\\',
        wait: (Long) -> Unit = Thread::sleep,
        commit: () -> T,
    ): T {
        var retries = 0
        while (true) {
            try {
                return commit()
            } catch (unsupported: AtomicMoveNotSupportedException) {
                throw unsupported
            } catch (failure: FileSystemException) {
                if (!windows || retries == 4) throw failure
                try {
                    wait(8L shl retries++)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw failure
                }
            }
        }
    }
}
