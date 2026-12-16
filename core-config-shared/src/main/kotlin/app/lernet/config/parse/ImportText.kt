package app.lernet.config.parse

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Bound the stream itself. Metadata from a file picker does not guarantee its size or encoding. */
object ImportText {
    const val CONFIG_LIMIT = 2 * 1024 * 1024
    const val QR_LIMIT = 16 * 1024 * 1024
    const val QR_SIDE = 2048
    const val ARCHIVE_LIMIT = 20_000_000

    class TooLarge(val limit: Int) : IllegalArgumentException(
        when (limit) {
            ARCHIVE_LIMIT -> "Файл больше 20 МБ"
            QR_LIMIT -> "Изображение больше 16 МБ"
            else -> "Конфиг больше 2 МБ"
        }
    )
    class Unreadable : IllegalArgumentException("Нужен непустой текст в кодировке UTF-8")

    fun read(input: InputStream, limit: Int = CONFIG_LIMIT, checkActive: () -> Unit = {}): String =
        decode(readBytes(input, limit, checkActive)).trim().takeIf(String::isNotEmpty) ?: throw Unreadable()

    fun readBytes(input: InputStream, limit: Int, checkActive: () -> Unit = {}): ByteArray {
        require(limit in 1..ARCHIVE_LIMIT)
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            checkActive()
            val n = input.read(buffer, 0, minOf(buffer.size, limit - output.size() + 1))
            if (n < 0) break
            if (n == 0) throw Unreadable()
            if (output.size() + n > limit) throw TooLarge(limit)
            output.write(buffer, 0, n)
        }
        checkActive()
        return output.toByteArray()
    }

    /** Power-of-two sampling, including one pixel over a multiple of the requested edge. */
    fun qrSample(width: Int, height: Int): Int {
        require(width > 0 && height > 0)
        var sample = 1
        val edge = maxOf(width, height)
        while ((edge - 1) / sample >= QR_SIDE) sample *= 2
        return sample
    }

    /** Replacement characters can silently change a key, a destination or the name of a rule. */
    fun decode(bytes: ByteArray): String {
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: CharacterCodingException) {
            throw Unreadable()
        }
        if ('\u0000' in text) throw Unreadable()
        return text
    }
}
