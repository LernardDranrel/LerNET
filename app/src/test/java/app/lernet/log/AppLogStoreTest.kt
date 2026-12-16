package app.lernet.log

import android.app.Application
import android.app.ApplicationExitInfo
import app.lernet.config.redact.DiagnosticLevels
import app.lernet.engine.log.PreviousExit
import app.lernet.engine.log.SessionHealth
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class AppLogStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun twoOverlappingServicesArmOnlyOneSessionAndAStaleStopCannotDisarmIt() {
        val dir = folder.newFolder()
        val store = AppLogStore(dir)
        val state = dir.resolve(AppLogStore.STATE_NAME)
        val first = Any()
        val next = Any()
        store.watchService(first)
        store.watchService(next)
        store.serviceStopped(first)
        store.serviceStopped(first)
        store.markClean()
        assertThat(state.readText()).isEqualTo(SessionHealth.MARKER_RUNNING)
        store.serviceStopped(next)
        assertThat(state.readText()).isEqualTo(SessionHealth.MARKER_CLEAN)
    }

    @Test fun crashAndCaughtFailureMaskTheirSideChannelsAndSanitiseTheOldRingAgain() {
        val scope = folder.newFolder()
        val dir = scope.resolve("logs").apply { mkdirs() }
        val store = AppLogStore(dir, scope)
        val ring = dir.resolve(AppLogStore.RING_NAME)
        ring.writeText("old log https://PRIVATE@site.test/PRIVATE proxyPassword=PRIVATE-OLD\n")
        val problem = IllegalStateException("token=PRIVATE https://site.test/path/PRIVATE\nproxy_username=PRIVATE-USER")
        store.writeCaughtFailure("password=PRIVATE", problem)
        store.writeCrash(Thread.currentThread(), problem)
        val export = ByteArrayOutputStream()
        store.writeShareBundle(export)
        val text = export.toString("UTF-8")
        assertThat(text).contains("=== CRASH-LAST ===")
        assertThat(text).contains("=== SESSION-RING ===")
        assertThat(text).contains("old log")
        assertThat(text).doesNotContain("PRIVATE")
        assertThat(store.crashLastFile.readText()).doesNotContain("PRIVATE")
        assertThat(ring.readText().substringAfter('\n')).doesNotContain("PRIVATE")
        assertThat(dir.resolve("lernet-share.txt").exists()).isFalse()
        assertThat(dir.resolve(AppLogStore.PENDING_NAME).exists()).isTrue()
        store.clearPending()
        assertThat(dir.resolve(AppLogStore.PENDING_NAME).exists()).isFalse()
    }

    @Test fun warningExportsKeepTheErrorAndFramesButNotAddressesInMessagesOrThreadNames() {
        val scope = folder.newFolder()
        val dir = scope.resolve("logs").apply { mkdirs() }
        val store = AppLogStore(dir, scope)
        val before = DiagnosticLevels.current
        try {
            DiagnosticLevels.apply("warn")
            dir.resolve(AppLogStore.CRUMB_NAME).writeText("before")
            val problem = IOException("site.invalid\n\tat private.example:443\npassword=PRIVATE")
            store.writeCrash(Thread("worker secret.example\nsecond"), problem)
            val export = ByteArrayOutputStream()
            store.writeShareBundle(export)
            val text = export.toString("UTF-8")
            assertThat(text.lines().count { it == "=== CRASH-LAST ===" }).isEqualTo(1)
            assertThat(text.lines().count { it == "=== LAST CRUMB ===" }).isEqualTo(1)
            assertThat(text).contains("IOException")
            assertThat(text).contains("AppLogStoreTest.kt")
            for (secret in listOf("private.example", "site.invalid", "secret.example", "\nsecond", "PRIVATE")) {
                assertThat(text).doesNotContain(secret)
                assertThat(store.crashLastFile.readText()).doesNotContain(secret)
            }
            dir.resolve(AppLogStore.CRUMB_NAME).writeText("after")
            val changed = ByteArrayOutputStream()
            store.writeShareBundle(changed)
            assertThat(changed.toString("UTF-8")).contains("=== LAST CRUMB ===\nbefore")
            assertThat(changed.toString("UTF-8")).contains("=== CURRENT CRUMB ===\nafter")
        } finally {
            DiagnosticLevels.current = before
        }
    }

    @Test fun unavailableJournalDirectoryCannotCrashTheServiceOrLoseTheIndependentCrashFile() {
        val scope = folder.newFolder()
        val dir = scope.resolve("logs").apply { writeText("busy") }
        val store = AppLogStore(dir, scope)
        val owner = Any()
        store.watchService(owner)
        store.writeCaughtFailure("test", IOException("token=PRIVATE"))
        store.writeCrash(Thread.currentThread(), IOException("password=PRIVATE"))
        store.serviceStopped(owner)
        store.clearPending()
        assertThat(store.incomplete.value).isTrue()
        assertThat(dir.readText()).isEqualTo("busy")
        assertThat(store.crashLastFile.readText()).doesNotContain("PRIVATE")
        val partial = ByteArrayOutputStream()
        assertThat(store.writeShareBundle(partial)).isEqualTo(JournalExport.PARTIAL)
        assertThat(partial.toString("UTF-8")).contains("IOException")
        assertThat(partial.toString("UTF-8")).doesNotContain("PRIVATE")
        assertThat(dir.delete()).isTrue()
        store.watchService(owner)
        store.serviceStopped(owner)
        assertThat(dir.resolve(AppLogStore.STATE_NAME).readText()).isEqualTo(SessionHealth.MARKER_CLEAN)
        val persisted = ByteArrayOutputStream()
        assertThat(store.writeShareBundle(persisted)).isEqualTo(JournalExport.GAPS)
        assertThat(persisted.toString("UTF-8")).contains("В журнале возможны пропуски")
    }

    @Test fun anUnreadableCrashReportKeepsThePromptEvenIfItsBackupAndJournalAreReadable() {
        val scope = folder.newFolder()
        val dir = scope.resolve("logs").apply { mkdirs() }
        val store = AppLogStore(dir, scope)
        val clean = ByteArrayOutputStream()
        assertThat(store.writeShareBundle(clean)).isEqualTo(JournalExport.SAVED)
        assertThat(clean.toString("UTF-8")).doesNotContain("пропуски")
        assertThat(store.crashLastFile.mkdir()).isTrue()
        dir.resolve(AppLogStore.CRASH_LAST_NAME).writeText("backup password=PRIVATE")
        dir.resolve(AppLogStore.RING_NAME).writeText("recent token=PRIVATE\n")
        val partial = ByteArrayOutputStream()
        val result = store.writeShareBundle(partial)
        assertThat(result).isEqualTo(JournalExport.PARTIAL)
        assertThat(result.canAcknowledge).isFalse()
        val saved = partial.toString("UTF-8")
        assertThat(saved).contains("Часть файлов журнала недоступна")
        assertThat(saved).contains("Резервная копия")
        assertThat(saved).contains("backup")
        assertThat(saved).contains("recent")
        assertThat(saved).doesNotContain("PRIVATE")
        assertThat(store.crashLastFile.delete()).isTrue()
        store.crashLastFile.writeText("recovered")
        val retry = ByteArrayOutputStream()
        assertThat(store.writeShareBundle(retry).canAcknowledge).isTrue()
        assertThat(retry.toString("UTF-8")).contains("recovered")
        assertThat(retry.toString("UTF-8")).doesNotContain("backup")
    }

    @Test fun onlySuccessfulBackgroundDocumentCloseCanAcknowledgeAReport() = runBlocking {
        val caller = Thread.currentThread()
        var writer: Thread? = null
        val out = ByteArrayOutputStream()
        val success = LogShare.writeDocument({ out }) {
            writer = Thread.currentThread()
            it.write(65)
        }
        assertThat(success).isTrue()
        assertThat(out.toByteArray()).isEqualTo(byteArrayOf(65))
        assertThat(writer).isNotSameInstanceAs(caller)
        assertThat(LogShare.writeDocument({ null }) { it.write(65) }).isFalse()
        assertThat(LogShare.writeDocument({ out }) { throw IOException() }).isFalse()
        assertThat(
            LogShare.writeDocument({
                object : ByteArrayOutputStream() {
                    override fun close(): Unit = throw IOException("provider")
                }
            }) { it.write(65) }
        ).isFalse()
    }

    @Test fun forceStopsAreNotCrashesAndOnlyKnownLegacyNamesAreEligible() {
        assertThat(classifyExit(ApplicationExitInfo.REASON_USER_REQUESTED, 0)).isEqualTo(PreviousExit.ROUTINE)
        assertThat(classifyExit(ApplicationExitInfo.REASON_LOW_MEMORY, 0)).isEqualTo(PreviousExit.ROUTINE)
        assertThat(classifyExit(ApplicationExitInfo.REASON_CRASH_NATIVE, 0)).isEqualTo(PreviousExit.FAILURE)
        assertThat(classifyExit(ApplicationExitInfo.REASON_ANR, 0)).isEqualTo(PreviousExit.FAILURE)
        assertThat(classifyExit(ApplicationExitInfo.REASON_UNKNOWN, 0)).isEqualTo(PreviousExit.UNKNOWN)
        listOf("session-ring.log", "session-ring.log (18).txt", "last-crumb.txt", "crash-last (2).txt").forEach {
            assertThat(LegacyJournalCopies.recognized(it)).isTrue()
        }
        listOf("session-ring.log.doc", "Личные документы.txt", "LerNET-journal.txt", "last-crumb.txt.bak", "../last-crumb.txt").forEach {
            assertThat(LegacyJournalCopies.recognized(it)).isFalse()
        }
    }
}
