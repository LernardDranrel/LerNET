package app.lernet.desktop

import app.lernet.config.store.replaceSyncedFile
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal sealed interface LibraryAccess {
    class Open(val saved: StoredState) : LibraryAccess
    data object Inaccessible : LibraryAccess
    data object Damaged : LibraryAccess

    /** Do not retain or print broken file contents while the choice is on screen. */
    class Previous(
        val groups: Int,
        val profiles: Int,
        val timestamp: Instant,
        val changed: Boolean,
        private val before: ByteArray?,
        private val copy: ByteArray,
    ) : LibraryAccess {
        fun sameFiles(primary: ByteArray?, backup: ByteArray): Boolean =
            before.contentEquals(primary) && copy.contentEquals(backup)
    }
}

internal class LibraryChangedOnDisk : IOException("Library changed on disk")

/** Two complete revisions, replaced in the same directory. Reading a launch preference never replaces either revision. */
internal class DesktopLibraryFiles(private val directory: Path) {
    private val file = directory.resolve("state.json")
    private val backup = directory.resolve("state.json.bak")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }
    private var observed = false
    private var baseline: ByteArray? = null
    var recovered = false
        private set

    private fun ByteArray.digest() = MessageDigest.getInstance("SHA-256").digest(this)
    private fun read(path: Path) = if (Files.notExists(path)) null else Files.readAllBytes(path)
    private fun ByteArray.decode(): StoredState? = try {
        json.decodeFromString<StoredState>(decodeToString(throwOnInvalidSequence = true))
    } catch (_: SerializationException) {
        null
    } catch (_: CharacterCodingException) {
        null
    }

    private fun accept(data: ByteArray?, state: StoredState): LibraryAccess.Open {
        baseline = data?.digest()
        observed = true
        return LibraryAccess.Open(state)
    }

    /** Access errors (file lock, permission, missing drive) never authorise replacing a newer file. */
    @Synchronized
    fun inspect(approval: LibraryAccess.Previous? = null): LibraryAccess = try {
        Files.createDirectories(directory)
        val primary = read(file)
        val current = primary?.decode()
        if (current != null) accept(primary, current) else inspectBackup(primary, approval)
    } catch (_: IOException) {
        LibraryAccess.Inaccessible
    } catch (_: SecurityException) {
        LibraryAccess.Inaccessible
    }

    private fun inspectBackup(primary: ByteArray?, approval: LibraryAccess.Previous?): LibraryAccess {
        val previous = read(backup)
        if (primary == null && previous == null) {
            // The user approved a specific recovery. Two missing files are no longer that recovery.
            return if (approval != null) LibraryAccess.Inaccessible else accept(null, DesktopStore.initialState())
        }
        val state = previous?.decode() ?: return LibraryAccess.Damaged
        val before = primary?.digest()
        val copy = previous.digest()
        if (approval?.sameFiles(before, copy) != true) {
            return LibraryAccess.Previous(
                state.groups.size, state.profiles.size, Files.getLastModifiedTime(backup).toInstant(),
                changed = approval != null, before, copy,
            )
        }
        return restore(primary, previous, state)
    }

    private fun restore(primary: ByteArray?, previous: ByteArray, state: StoredState): LibraryAccess.Open {
        if (primary != null) {
            val kept = Files.createTempFile(directory, "state.json.corrupt-", "")
            write(kept, primary)
        }
        publish(file, previous) {
            if (!read(file).contentEquals(primary) || !read(backup).contentEquals(previous)) throw LibraryChangedOnDisk()
            // The saved session may point to different exits than the restored file.
            DesktopSessionMarks(directory).invalidateRestores()
        }
        recovered = true
        return accept(previous, state)
    }

    @Synchronized
    fun save(state: StoredState) {
        Files.createDirectories(directory)
        val data = json.encodeToString(state).toByteArray(Charsets.UTF_8)
        val before = read(file)
        val lostPrimary = before == null && !Files.notExists(backup)
        val changed = if (observed) !baseline.contentEquals(before?.digest()) else before != null && before.decode() == null
        if (lostPrimary || changed) throw LibraryChangedOnDisk()
        publish(file, data) {
            if (before != null) publish(backup, before)
            if (!read(file).contentEquals(before)) throw LibraryChangedOnDisk()
        }
        baseline = data.digest()
        observed = true
    }

    private fun write(path: Path, bytes: ByteArray) {
        FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use {
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) it.write(buffer)
            it.force(true)
        }
    }

    private fun publish(target: Path, bytes: ByteArray, beforeCommit: () -> Unit = {}) {
        val temp = Files.createTempFile(directory, ".lernet-", ".tmp")
        try {
            write(temp, bytes)
            beforeCommit()
            replaceSyncedFile(temp, target)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }
}
