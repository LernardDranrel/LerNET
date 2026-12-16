package app.lernet.config.redact

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException

/**
 * Open under the journal's short write lock, then stream outside it. Each already-open file is read
 * only up to the byte count captured at that instant. An append or rotation cannot extend an export.
 * Old journal formats get the current redactor too. Never retain a whole segment in memory.
 */
class JournalArchive private constructor(private val parts: List<Part>) : Closeable {
    private class Part(val input: SeekableByteChannel, val length: Long)
    private var consumed = false

    /** Returns the number of written lines. The caller owns [output]. */
    fun writeTo(output: OutputStream, maxBytes: Long = Long.MAX_VALUE): Long {
        require(maxBytes > 0)
        check(!consumed)
        consumed = true
        var omitted = (parts.sumOf { it.length } - maxBytes).coerceAtLeast(0L)
        val writer = ArchiveWriter(output)
        for (part in parts) {
            val skip = minOf(omitted, part.length)
            omitted -= skip
            writer.writePart(part, skip)
        }
        return writer.lines
    }

    /** All parts share a redaction state, including the omitted prefix of a preview. */
    private class ArchiveWriter(private val output: OutputStream) {
        private val buffer = ByteBuffer.allocate(32 * 1024)

        // Use the API 26 return type for clear/limit also when compiled under a newer desktop JDK.
        private val bounds: Buffer = buffer
        private val line = ByteArray(64 * 1024)
        var lines = 0L
            private set
        private val redactor = JournalRedactor()

        fun writePart(part: Part, skip: Long) {
            val stream = part.input
            // A preview can begin inside a PEM block, even in a later segment. Scan omitted
            // records for boundaries without emitting them or retaining the whole prefix.
            var pos = 0L
            var lineStart = 0L
            var length = 0
            var overflow = false
            fun flushLine() {
                val text = String(line, 0, length, Charsets.UTF_8).trimEnd('\r')
                val safe = redactor.consume(text, emit = !overflow && lineStart >= skip)
                if (lineStart >= skip) {
                    val value = if (overflow) "[Пропущена слишком длинная строка]" else safe
                    output.write(value.toByteArray(Charsets.UTF_8))
                    output.write(10)
                    lines++
                }
                overflow = false
                length = 0
            }
            fun append(byte: Byte) {
                if (length == line.size) {
                    redactor.consume(String(line, Charsets.UTF_8), emit = false, fragment = true)
                    length = 0
                    overflow = true
                }
                line[length++] = byte
            }
            while (pos < part.length) {
                bounds.clear().limit(minOf(buffer.capacity().toLong(), part.length - pos).toInt())
                val count = stream.read(buffer)
                if (count <= 0) throw IOException("Во время сохранения изменился файл журнала")
                pos += count
                for (i in 0 until count) {
                    val byte = buffer.array()[i]
                    if (byte == 10.toByte()) {
                        flushLine()
                        lineStart = pos - count + i + 1
                    } else {
                        append(byte)
                    }
                }
            }
            if (length > 0 || overflow) flushLine()
        }
    }

    override fun close() {
        parts.forEach { runCatching { it.input.close() } }
    }

    companion object {
        const val GAPS = "В журнале возможны пропуски. Часть данных не удалось записать."

        /** [files] are app-owned paths in chronological order. Missing parts are normal after a fresh install. */
        fun open(files: List<File>): JournalArchive {
            val parts = mutableListOf<Part>()
            try {
                for (file in files) {
                    val input = try {
                        Files.newByteChannel(file.toPath())
                    } catch (_: NoSuchFileException) {
                        continue
                    }
                    try {
                        parts += Part(input, input.size())
                    } catch (e: Throwable) {
                        input.close()
                        throw e
                    }
                }
                return JournalArchive(parts)
            } catch (e: Throwable) {
                parts.forEach { runCatching { it.input.close() } }
                throw e
            }
        }
    }
}
