package app.lernet

import android.app.Application
import android.net.Uri
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.ui.home.LibraryRecovery
import app.lernet.ui.home.RecoveryProgress
import app.lernet.ui.home.writeLibraryRecovery
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class LibraryRecoveryTest {
    @Test fun delayedDocumentResultCannotExportANewOrRecoveredRevision(): Unit = runBlocking {
        var current = LibraryRead<LibrarySnapshot>(pending = false, failure = LibraryIssue.DAMAGED)
        var writes = 0
        val lock = Mutex(locked = true)
        val rescue = LibraryRecovery(this, lock, { current }) { writes++ }
        val uri = Uri.parse("content://fixture/recovery")
        suspend fun completed() = withTimeout(3_000) {
            rescue.progress.first { it != RecoveryProgress.WRITING }
        }
        check(!rescue.approve(LibraryIssue.PREFERENCES))
        rescue.complete(uri)
        check(rescue.approve(LibraryIssue.DAMAGED))
        rescue.complete(null)
        check(completed() == RecoveryProgress.IDLE)
        check(rescue.approve(LibraryIssue.DAMAGED))
        rescue.complete(uri)
        check(!rescue.approve(LibraryIssue.DAMAGED))
        current = current.copy()
        lock.unlock()
        check(completed() == RecoveryProgress.CHANGED)
        assertThat(writes).isEqualTo(0)
        check(rescue.approve(LibraryIssue.DAMAGED))
        rescue.complete(uri)
        rescue.complete(uri)
        check(completed() == RecoveryProgress.DONE)
        assertThat(writes).isEqualTo(1)
    }

    @Test fun privateReportSettingsAndVolatileSharedMemoryStayOutOfTheExplicitCopy() {
        val dir = Files.createTempDirectory("lernet-library-recovery").toFile()
        val file = File(dir, "test-fixture.db")
        file.writeText("one")
        File(dir, "test-fixture.db-wal").writeText("two")
        File(dir, "test-fixture.db-journal").writeText("three")
        listOf("test-fixture.db-shm", "diagnostics", "preferences", "subscriptions.json").forEach {
            File(dir, it).writeText("other")
        }
        val data = ByteArrayOutputStream()
        writeLibraryRecovery(file, data)
        val entries = mutableMapOf<String, String>()
        ZipInputStream(data.toByteArray().inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().decodeToString()
            }
        }
        assertThat(entries).containsExactly("lernet.db", "one", "lernet.db-wal", "two", "lernet.db-journal", "three")
    }
}
