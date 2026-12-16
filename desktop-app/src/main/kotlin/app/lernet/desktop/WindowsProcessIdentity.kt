package app.lernet.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.lernet.desktop.observation.ObservationIconPolicy
import app.lernet.engine.text.JournalWords
import com.sun.jna.platform.win32.Kernel32
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import javax.imageio.ImageIO
import javax.swing.filechooser.FileSystemView
import org.jetbrains.skia.Image

internal data class ProcessIdentity(
    val label: String,
    val icon: ImageBitmap?,
    val parent: String? = null,
)

/** Resolves names and executable icons only when the core supplies a process path. */
internal object WindowsProcessIdentity {
    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, ProcessIdentity>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProcessIdentity>?) = size > 768
    })
    private val helperNames = setOf("msedgewebview2.exe", "webview2.exe", "java.exe", "javaw.exe")
    private val deviceRoots by lazy {
        if (!System.getProperty("os.name").startsWith("Windows")) return@lazy emptyList()
        File.listRoots().mapNotNull { drive ->
            if (Kernel32.INSTANCE.GetDriveType(drive.path) != 3) return@mapNotNull null
            val dosName = drive.path.trimEnd('\\')
            val buffer = CharArray(1024)
            val count = Kernel32.INSTANCE.QueryDosDevice(dosName, buffer, buffer.size)
            if (count <= 0) null else String(buffer, 0, count).substringBefore('\u0000') to dosName
        }
    }

    /** The observation poll never waits for the shell. Keep the full process path in the details. */
    fun observationLabel(source: String): String {
        val name = source.substringAfterLast('\\').substringAfterLast('/')
        return if (name.endsWith(".exe", ignoreCase = true) && name.length > 4) name.dropLast(4) else source
    }

    fun cachedObservationIcon(path: String?): ImageBitmap? = path?.let { cache["observation:$it"]?.icon }

    fun localFile(path: String): Boolean {
        if (!System.getProperty("os.name").startsWith("Windows")) return false
        return ObservationIconPolicy.allows(
            path,
            isFixedDrive = { root -> Kernel32.INSTANCE.GetDriveType(root) == 3 },
            isPlainLocalEntry = { entry ->
                val attributes = Kernel32.INSTANCE.GetFileAttributes(entry)
                attributes != -1 && attributes and 0x400 == 0
            }
        )
    }

    fun resolveObservation(path: String): ProcessIdentity? {
        cache["observation:$path"]?.let { return it }
        if (!path.endsWith(".exe", ignoreCase = true) || !localFile(path)) return null
        // Never hold the cache lock while waiting for the Windows shell.
        return ProcessIdentity(File(path).nameWithoutExtension, readIcon(File(path)))
            .also { cache["observation:$path"] = it }
    }

    /** Pure fallback for the UI thread, including imported or historical names. */
    fun cached(source: String): ProcessIdentity = cache[source] ?: plain(source)

    private fun plain(source: String) = ProcessIdentity(
        source.substringAfterLast('\\').substringAfterLast('/').ifBlank { JournalWords.UNKNOWN_APP }, null,
    )

    fun resolve(source: String): ProcessIdentity {
        if (source.isBlank()) return plain(source)
        cache[source]?.let { return it }
        return runCatching { resolveUncached(source) }.getOrElse { plain(source) }.also { cache[source] = it }
    }

    private fun resolveUncached(source: String): ProcessIdentity {
        val normalized = deviceRoots.firstOrNull { (device, _) -> source.startsWith(device + "\\", ignoreCase = true) }
            ?.let { (device, drive) -> drive + source.substring(device.length) } ?: source
        val suppliedFile = File(normalized)
        val simpleName = normalized.none { it in "\\/:" }
        if (!simpleName && !localFile(normalized)) return plain(source)
        val matchingProcess = matchingProcess(normalized, simpleName, suppliedFile.name)
        val directPath = suppliedFile.takeIf { !simpleName && it.isFile }?.absolutePath
            ?: matchingProcess?.info()?.command()?.orElse(null)?.takeIf(::localFile)
        val parentPath = matchingProcess?.parent()?.orElse(null)?.info()?.command()?.orElse(null)
        val directName = directPath?.let { File(it).name } ?: suppliedFile.name
        val parentFile = parentPath?.takeIf(::localFile)?.let(::File)?.takeIf(File::isFile)
        val useParent = directName.lowercase() in helperNames &&
            parentFile != null &&
            parentFile.name.lowercase() !in setOf("explorer.exe", "services.exe", "svchost.exe")
        val displayFile = if (useParent) parentFile else directPath?.let(::File)
        val label = displayFile?.nameWithoutExtension?.takeIf(String::isNotBlank) ?: directName
        return ProcessIdentity(
            label, displayFile?.let(::readIcon),
            parentFile?.nameWithoutExtension?.takeIf { it != label }
        )
    }

    private fun matchingProcess(normalized: String, simpleName: Boolean, fileName: String): ProcessHandle? = runCatching {
        ProcessHandle.allProcesses().use { handles ->
            val matches = handles.filter { handle ->
                handle.info().command().orElse("").let { command ->
                    command.equals(normalized, ignoreCase = true) ||
                        (simpleName && File(command).name.equals(fileName, ignoreCase = true))
                }
            }.limit(2).toList()
            matches.singleOrNull()
        }
    }.getOrNull()

    private fun readIcon(file: File): ImageBitmap? = runCatching {
        if (!file.name.endsWith(".exe", ignoreCase = true)) return null
        val icon = FileSystemView.getFileSystemView().getSystemIcon(file)
        val bitmap = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
        val graphics = bitmap.createGraphics()
        try {
            icon.paintIcon(null, graphics, 0, 0)
        } finally {
            graphics.dispose()
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(bitmap, "png", it) }.toByteArray()
        Image.makeFromEncoded(bytes).toComposeImageBitmap()
    }.getOrNull()
}
