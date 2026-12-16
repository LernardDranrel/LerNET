package app.lernet.desktop

import app.lernet.config.store.replaceSyncedFile
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Install the exact, checked release bytes beside the working configuration. */
object BundledCore {
    private val files = mapOf(
        "sing-box.exe" to "1EF5C2C08042E2120942C34E3D3F930ADC824EECAAA7D421D6955E7336428C65",
        "libcronet.dll" to "3217C6260FBCA5F16072E0B79735742F40109A63BB0FF88FD6B96DD6B54A2928",
        "wintun.dll" to "E5DA8447DC2C320EDC0FC52FA01885C103DE8C118481F683643CACC3220DAFCE",
    )

    /** Opening a network condition must not replace an executable used by a different running version. */
    fun installForInspection(directory: Path): Path =
        install(directory.resolve("network-info").resolve(files.getValue("sing-box.exe")))

    fun install(directory: Path): Path {
        Files.createDirectories(directory)
        files.forEach { (name, expected) ->
            val target = directory.resolve(name)
            if (Files.isRegularFile(target) && sha256(target) == expected) return@forEach
            val temp = Files.createTempFile(directory, "$name.", ".part")
            try {
                val stream = javaClass.getResourceAsStream("/runtime/$name") ?: error("В установщике отсутствует $name")
                stream.use { Files.copy(it, temp, StandardCopyOption.REPLACE_EXISTING) }
                check(sha256(temp) == expected) { "Контрольная сумма $name не совпала" }
                replaceSyncedFile(temp, target)
            } catch (failure: FileSystemException) {
                // Another process may already be using the same verified file on Windows.
                if (!Files.isRegularFile(target) || sha256(target) != expected) throw failure
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        return directory.resolve("sing-box.exe")
    }

    private fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val bytes = ByteArray(8192)
            while (true) {
                val read = input.read(bytes)
                if (read < 0) break
                digest.update(bytes, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02X".format(it) }
    }
}
