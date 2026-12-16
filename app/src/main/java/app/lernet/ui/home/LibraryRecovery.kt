package app.lernet.ui.home

import android.net.Uri
import app.lernet.LibraryIssue
import app.lernet.LibraryRead
import app.lernet.config.repo.LibrarySnapshot
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class RecoveryProgress { IDLE, CHOOSING, WRITING, DONE, CHANGED, FAILED }

internal val LibraryIssue?.preservable get() =
    this == LibraryIssue.DAMAGED || this == LibraryIssue.NEWER || this == LibraryIssue.LEGACY

/** A system file result only applies to the specific failed read the owner acknowledged. */
internal class LibraryRecovery(
    private val scope: CoroutineScope,
    private val lock: Mutex,
    private val read: () -> LibraryRead<LibrarySnapshot>,
    private val save: (Uri) -> Unit,
) {
    private var request: LibraryRead<LibrarySnapshot>? = null
    private val stage = MutableStateFlow(RecoveryProgress.IDLE)
    val progress = stage.asStateFlow()

    fun approve(issue: LibraryIssue?): Boolean {
        if (request != null || stage.value == RecoveryProgress.WRITING || !issue.preservable) return false
        val current = read()
        if (current.failure != issue) return false
        request = current
        stage.value = RecoveryProgress.CHOOSING
        return true
    }

    fun complete(uri: Uri?, failed: Boolean = false) {
        val expected = request ?: return
        request = null
        if (uri == null) {
            stage.value = if (failed) RecoveryProgress.FAILED else RecoveryProgress.IDLE
            return
        }
        stage.value = RecoveryProgress.WRITING
        scope.launch(Dispatchers.IO) {
            stage.value = try {
                lock.withLock {
                    if (expected !== read()) return@withLock RecoveryProgress.CHANGED
                    save(uri)
                    RecoveryProgress.DONE
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                RecoveryProgress.FAILED
            }
        }
    }
}

/** Fixed private database and recovery logs only. No app journal, preferences, files or temporary copy. */
internal fun writeLibraryRecovery(source: File, output: OutputStream) {
    fun parts() = listOf("", "-wal", "-journal").map { suffix -> File(source.path + suffix) }
        .filter { it.isFile }.associateWith { it.length() to it.lastModified() }
    val before = parts()
    check(source in before)
    ZipOutputStream(output.buffered()).use { archive ->
        for ((file, stamp) in before) {
            archive.putNextEntry(ZipEntry("lernet.db" + file.path.removePrefix(source.path)))
            val count = file.inputStream().use { it.copyTo(archive) }
            check(count == stamp.first)
            archive.closeEntry()
        }
        check(before == parts())
    }
}
