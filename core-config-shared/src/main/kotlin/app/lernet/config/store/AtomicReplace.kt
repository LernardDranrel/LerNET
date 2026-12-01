package app.lernet.config.store

import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Briefly opened files on Windows may lack FILE_SHARE_DELETE. Keep the last complete destination throughout. */
fun replaceSyncedFile(source: Path, destination: Path) {
    for (attempt in 0..4) {
        try {
            try {
                Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING)
            }
            return
        } catch (error: AccessDeniedException) {
            if (attempt == 4) throw error
            Thread.sleep(25L shl attempt)
        }
    }
}
