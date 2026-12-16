package app.lernet.desktop

import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.SYNC
import java.nio.file.StandardOpenOption.WRITE

/** A failed write must never leave the chosen file truncated or replace an unrelated sibling. */
internal fun writeSelectedFile(path: Path, block: (OutputStream) -> Unit) =
    writeLocalFile(path, durable = false, block)

internal fun writeLocalFile(path: Path, durable: Boolean, block: (OutputStream) -> Unit) {
    val target = path.toAbsolutePath()
    val pending = Files.createTempFile(target.parent, ".lernet-", ".partial")
    try {
        val stream = if (durable) Files.newOutputStream(pending, WRITE, SYNC) else Files.newOutputStream(pending)
        stream.buffered().use(block)
        try {
            Files.move(pending, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(pending, target, REPLACE_EXISTING)
        }
    } finally {
        Files.deleteIfExists(pending)
    }
}
