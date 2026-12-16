package app.lernet.engine.log

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object DurableFile {
    fun write(target: File, text: String) {
        val parent = target.parentFile ?: error("durable write needs a parent directory: ${target.path}")
        parent.mkdirs()
        // Crumbs and crash reports can arrive on different threads. Never truncate a committed
        // report while trying to replace it, even when the file system is out of free space.
        val temp = Files.createTempFile(parent.toPath(), ".${target.name}-", ".tmp")
        try {
            writeSynced(temp.toFile(), text)
            replace(temp.toFile(), target)
        } finally {
            temp.toFile().delete()
        }
    }

    // Windows can bar replacement until the last reader closes. Keep the final
    // move and our small marker reads mutually exclusive. Syncing the temp stays outside.
    @Synchronized
    fun read(target: File): String = Files.newBufferedReader(target.toPath()).use { it.readText() }

    @Synchronized
    internal fun replace(temp: File, target: File) {
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun writeSynced(target: File, text: String) {
        FileOutputStream(target).use { stream ->
            stream.write(text.toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()
        }
    }
}
