package app.lernet.desktop

import java.io.IOException
import java.io.InterruptedIOException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** Missing is the first-run default. A damaged or locked file is never consent to a different setting. */
internal class WindowsGuardPreference(
    root: Path,
    private val load: (Path) -> String = { path ->
        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { String(it.readNBytes(9), Charsets.US_ASCII) }
    },
    private val publish: (Path, String) -> Unit = { path, value ->
        writeLocalFile(path, durable = true) { it.write(value.toByteArray(Charsets.US_ASCII)) }
    },
    private val pause: (Long) -> Unit = Thread::sleep,
) {
    private val file = root.resolve("expert-guard-enabled")

    fun read(): Boolean? = try {
        when (retryFile { load(file) }) {
            "enabled" -> true
            "disabled" -> false
            else -> null
        }
    } catch (_: NoSuchFileException) {
        false
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    fun write(enabled: Boolean) {
        val value = if (enabled) "enabled" else "disabled"
        retryFile { publish(file, value) }
        check(retryFile { load(file) } == value) { "Не удалось подтвердить сохранение выбора защиты Windows." }
    }

    // Only the small idempotent file operation can repeat. The service and its filters are never retried here.
    private fun <T> retryFile(operation: () -> T): T {
        for (delay in listOf(10L, 30L, 60L)) {
            try {
                return operation()
            } catch (missing: NoSuchFileException) {
                throw missing
            } catch (_: FileSystemException) {
                try {
                    pause(delay)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException()
                }
            }
        }
        return operation()
    }

    companion object {
        const val UNKNOWN = "Не удалось прочитать сохранённый выбор защиты Windows. " +
            "Открой «Эксперт → Инструменты → Защита и DNS» и нажми «Проверить состояние»."
    }
}
