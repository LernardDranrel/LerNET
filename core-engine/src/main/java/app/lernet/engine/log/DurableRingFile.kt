package app.lernet.engine.log

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Append-only ring on disk. Callers choose whether each append is synced;
 * concurrent writes and rotation are serialized.
 */
class DurableRingFile(
    private val file: File,
    private var maxBytes: Int = DEFAULT_MAX_BYTES,
) {
    @Synchronized
    fun applyCap(nextMax: Int) {
        maxBytes = nextMax
        if (file.exists() && file.length() > maxBytes) {
            rotate()
        }
    }

    @Synchronized
    fun append(line: String, sync: Boolean = true) {
        val parent = file.parentFile ?: error("ring file needs a parent: ${file.path}")
        parent.mkdirs()
        val payload = if (line.endsWith("\n")) line else "$line\n"
        FileOutputStream(file, true).use { stream ->
            stream.write(payload.toByteArray(Charsets.UTF_8))
            stream.flush()
            if (sync) {
                stream.fd.sync()
            }
        }
        if (file.length() > maxBytes) {
            rotate()
        }
    }

    /** A small recent window for UI; the full journal stays on disk. */
    @Synchronized
    fun readText(maxReadBytes: Int = DEFAULT_READ_MAX_BYTES): String {
        require(maxReadBytes > 0)
        if (!file.exists()) return ""
        RandomAccessFile(file, "r").use { input ->
            seekTail(input, maxReadBytes.toLong())
            val count = (input.length() - input.filePointer).coerceAtMost(maxReadBytes.toLong()).toInt()
            val bytes = ByteArray(count)
            input.readFully(bytes)
            return bytes.toString(Charsets.UTF_8)
        }
    }

    /** Stream the complete journal for sharing without allocating its full size. */
    @Synchronized
    fun copyTo(output: OutputStream) {
        if (file.exists()) file.inputStream().use { it.copyTo(output) }
    }

    private fun rotate() {
        val parent = file.parentFile ?: error("ring file needs a parent: ${file.path}")
        val tmp = File(parent, "${file.name}.tmp")
        try {
            RandomAccessFile(file, "r").use { input ->
                seekTail(input, maxBytes.toLong() * 3 / 4)
                // Leave headroom for appends unless the newest row needs the whole budget.
                if (input.filePointer == input.length()) seekTail(input, maxBytes.toLong())
                writeTail(input, tmp)
            }
            DurableFile.replace(tmp, file)
        } finally {
            tmp.delete()
        }
    }

    private fun writeTail(input: RandomAccessFile, target: File) {
        FileOutputStream(target).use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
            }
            output.fd.sync()
        }
    }

    /** The byte before the window decides whether its first line is already complete. */
    private fun seekTail(input: RandomAccessFile, budget: Long) {
        val start = (input.length() - budget.coerceAtLeast(0L)).coerceAtLeast(0L)
        input.seek((start - 1).coerceAtLeast(0L))
        if (start == 0L) return
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            val end = (0 until read).firstOrNull { buffer[it] == '\n'.code.toByte() }
            if (end != null) {
                input.seek(input.filePointer - read + end + 1)
                return
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 2 * 1024 * 1024
        const val DEFAULT_READ_MAX_BYTES = 1024 * 1024
    }
}
