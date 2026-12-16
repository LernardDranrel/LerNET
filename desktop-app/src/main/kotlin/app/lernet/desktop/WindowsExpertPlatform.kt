package app.lernet.desktop

import app.lernet.desktop.protection.ProtectionLease
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.json.JsonObject

/** Replaceable OS operations for the Expert process. The live backend alone owns its lifetime and epoch. */
internal class WindowsExpertPlatform(
    val elevated: () -> Boolean = { WindowsElevation.isElevated },
    val prepareBinary: (Path) -> Path = ::prepareExpertCore,
    val verifyRoutes: (ExpertNativeAck) -> String? = { WindowsRouteInspector.checkExpert(it.interfaceId) },
    val physicalNetwork: () -> String = { WindowsPhysicalNetwork.select().name },
    val prepareControlSecret: (Path, String) -> Path = ::createControlSecret,
    val spawn: (List<String>, Path) -> Process = { arguments, directory ->
        ProcessBuilder(arguments).directory(directory.toFile()).redirectErrorStream(true).start()
    },
)

/** A single guardian must handle all four steps of the same ingress lease. */
internal class WindowsIngressGuard(
    val controlReady: (Path, Int) -> Unit = { _, _ -> },
    val prepareIngress: (Path, String, () -> ProtectionLease) -> JsonObject? = { _, _, _ -> null },
    val permitIngress: (ExpertNativeAck, () -> ProtectionLease) -> Unit = { _, _ -> },
    val beforeStop: () -> Unit = {},
)

private fun prepareExpertCore(directory: Path): Path =
    WindowsExpertProtection.prepareProtectedCore(installCore(directory)).getOrThrow()

private fun installCore(directory: Path): Path {
    BundledCore.install(directory)
    val expected = WindowsExpertPlatform::class.java.getResourceAsStream("/runtime/lernet-core.exe.sha256")?.bufferedReader()?.use {
        it.readText().trim().substringBefore(' ').uppercase(Locale.ROOT)
    }
        ?: error("В сборке отсутствует контрольная сумма экспертного ядра")
    check(expected.matches(Regex("[0-9A-F]{64}"))) { "Некорректная контрольная сумма ядра" }
    val target = directory.resolve("lernet-core.exe")
    if (Files.isRegularFile(target) && checksum(target) == expected) return target
    val temporary = Files.createTempFile(directory, "core-", ".part")
    try {
        val source = WindowsExpertPlatform::class.java.getResourceAsStream("/runtime/lernet-core.exe")
            ?: error("В сборке отсутствует экспертное ядро")
        source.use { Files.copy(it, temporary, StandardCopyOption.REPLACE_EXISTING) }
        check(checksum(temporary) == expected) { "Контрольная сумма экспертного ядра не совпала" }
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
    return target
}

private fun checksum(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(path).use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02X".format(it) }
}
