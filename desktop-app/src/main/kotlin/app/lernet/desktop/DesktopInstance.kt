package app.lernet.desktop

import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** The OS releases the lock even after a crash. A second launcher only posts a request to show the window. */
internal class DesktopInstance private constructor(
    private val directory: Path,
    private val channel: FileChannel,
    private val lock: FileLock,
) : AutoCloseable {
    private val requests = Channel<Unit>(Channel.CONFLATED)
    val activations = requests.receiveAsFlow()
    private val watch = directory.fileSystem.newWatchService()

    init {
        try {
            directory.register(watch, ENTRY_CREATE)
            Files.writeString(directory.resolve("pid"), ProcessHandle.current().pid().toString())
        } catch (failure: Exception) {
            watch.close()
            throw failure
        }
    }

    private val listener = thread(isDaemon = true, name = "LerNET-window-activation") {
        try {
            do {
                Files.newDirectoryStream(directory, "*.open").use { pending ->
                    for (request in pending) {
                        requests.trySend(Unit)
                        Files.deleteIfExists(request)
                    }
                }
                val key = watch.take()
                key.pollEvents()
            } while (key.reset())
        } catch (_: ClosedWatchServiceException) {
            // Normal shutdown.
        }
    }

    override fun close() {
        try {
            watch.close()
            listener.join()
            requests.close()
        } finally {
            channel.use { lock.release() }
        }
    }

    companion object {
        /** Null means the existing owner accepted activation, or an autostart found a running owner. */
        fun open(
            root: Path,
            version: String,
            background: Boolean = false,
            previousPid: Long? = null,
            allowForeground: (Long) -> Unit = {}
        ): DesktopInstance? {
            val key = MessageDigest.getInstance("SHA-256").digest(version.toByteArray(Charsets.UTF_8))
                .take(16).joinToString("") { "%02x".format(it) }
            val directory = Files.createDirectories(root.resolve(key))
            val channel = FileChannel.open(directory.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            var request: Path? = null
            var transferred = false
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            try {
                while (true) {
                    val lock = try {
                        channel.tryLock()
                    } catch (_: OverlappingFileLockException) {
                        null
                    }
                    if (lock != null) {
                        val instance = DesktopInstance(directory, channel, lock)
                        transferred = true
                        return instance
                    }
                    val owner = runCatching { Files.readString(directory.resolve("pid")).toLongOrNull() }.getOrNull()
                    if (previousPid == null || previousPid != owner) {
                        if (background) return null
                        if (request == null && owner != null) {
                            allowForeground(owner)
                            request = Files.createFile(directory.resolve("${UUID.randomUUID()}.open"))
                        } else if (request != null && !Files.exists(request)) {
                            return null
                        }
                    }
                    check(System.nanoTime() < deadline) { "Окно LerNET этой версии не ответило за 30 секунд." }
                    Thread.sleep(35)
                }
            } finally {
                if (!transferred) channel.close()
                request?.let { Files.deleteIfExists(it) }
            }
        }
    }
}
