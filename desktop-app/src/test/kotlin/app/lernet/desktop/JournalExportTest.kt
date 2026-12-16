package app.lernet.desktop

import app.lernet.engine.policy.HealthEndpoint
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalExportTest {
    @Test
    fun savedJournalHasBothSegmentsOldestFirstAndNoSecrets() {
        val dir = Files.createTempDirectory("lernet-journal")
        Files.writeString(dir.resolve("session.log.1"), "старый сегмент vless://uuid@host:443\n")
        Files.writeString(dir.resolve("session.log"), "новый сегмент\n")
        val text = WindowsBoxProcess(dir).journalText("LerNET test")
        assertTrue(text.startsWith("LerNET test\n\n"))
        assertTrue(text.indexOf("старый сегмент") < text.indexOf("новый сегмент"))
        assertFalse(text.contains("uuid@host"))
    }

    @Test fun failedExportPreservesBothTheChosenFileAndItsExistingTmpNeighbor() {
        val dir = Files.createTempDirectory("lernet-protected-export")
        val target = Files.writeString(dir.resolve("example.txt"), "оригинал")
        val neighbor = Files.writeString(dir.resolve("example.txt.tmp"), "отдельный документ")
        val failed = runCatching {
            writeSelectedFile(target) {
                it.write(65)
                error("interrupted")
            }
        }
        assertTrue(failed.isFailure)
        assertTrue(Files.readString(target) == "оригинал")
        writeSelectedFile(target) { it.write("готово".toByteArray()) }
        assertTrue(Files.readString(neighbor) == "отдельный документ")
        assertTrue(Files.readString(target) == "готово")
        assertTrue(Files.list(dir).use { it.count() } == 2L)
    }

    @Test fun tailPreviewNeverStartsMidLineAndFullExportDoesNotShareItsCap() {
        val dir = Files.createTempDirectory("lernet-older-journal")
        Files.writeString(dir.resolve("session.log.1"), "старые записи\n")
        Files.writeString(dir.resolve("session.log"), "proxyUsername=PRIVATE\nproxy_password=PRIVATE\npassword=PRIVATE\nпоследняя\n")
        val box = WindowsBoxProcess(dir)
        val preview = box.journalText("h", "ATE\nпоследняя\n".toByteArray().size.toLong())
        assertTrue(preview == "h\n\nпоследняя\n")
        val full = ByteArrayOutputStream().also { box.writeJournal("h", it) }.toString(Charsets.UTF_8)
        assertTrue("старые записи" in full && "PRIVATE" !in full && "последняя" in full)
    }

    @Test fun shrinkingAClosedJournalAppliesWithoutReconnectAndSurvivesFreshPreferences() {
        val dir = Files.createTempDirectory("lernet-cap")
        val store = DesktopStore(dir)
        val journal = Files.writeString(dir.resolve("session.log"), "αβγ\n".repeat(160_000) + "конец\n")
        val old = Files.writeString(dir.resolve("session.log.1"), "старое\n".repeat(100_000))
        DesktopController(store).use { controller ->
            assertTrue(controller.settings.setJournalMaxMb(1))
            val deadline = System.currentTimeMillis() + 5_000
            while ((Files.size(journal) > 524_288L || Files.size(old) > 524_288L) && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue(Files.size(journal) + Files.size(old) <= 1_048_576L)
            assertTrue(Files.readString(journal).endsWith("конец\n"))
            assertTrue(Files.readString(old).startsWith("старое\n"))
            assertFalse(controller.tunnel.journalIncomplete.value)
            assertFalse(controller.settings.setHealthUrl("http://insecure.test/"))
            assertFalse(controller.settings.setHealthUrl("https://name:secret@site.test/"))
            assertTrue(controller.settings.setHealthUrl("https://check.test/ready"))
            assertTrue(controller.settings.setQuickAttempts(7))
            assertTrue(controller.settings.setBackoffCap(9))
        }
        val state = DesktopStore(dir).load()
        assertTrue(state.quickAttempts == 7 && state.backoffCapSeconds == 9)
        assertTrue(state.journalMaxMb == 1 && state.healthUrl == "https://check.test/ready")
        store.save(state.copy(healthUrl = "http://insecure.test", quickAttempts = 0, backoffCapSeconds = 2))
        val recovered = store.load()
        assertTrue(store.recoveredHealthUrl)
        assertTrue(recovered.healthUrl == HealthEndpoint.DEFAULT)
        assertTrue(recovered.quickAttempts == 1 && recovered.backoffCapSeconds == 5)
    }

    @Test fun lostJournalWritesAreVisibleEvenWhenTheMemoryPreviewWorks() {
        val dir = Files.createTempDirectory("lernet-busy")
        Files.createDirectory(dir.resolve("session.log"))
        val box = WindowsBoxProcess(dir)
        box.logDiagnostic("проверка")
        assertTrue(box.journalIncomplete.value)
        assertTrue(box.state.value.logs.any { "проверка" in it })
        Files.delete(dir.resolve("session.log"))
        val lost = box.journalText("h")
        assertTrue("В журнале возможны пропуски" in lost && "Журнал пуст" !in lost)
        box.logDiagnostic("запись после сбоя password=HIDDEN")
        val restored = box.journalText("h")
        assertTrue("В журнале возможны пропуски" in restored && "запись после сбоя" in restored && "HIDDEN" !in restored)
    }

    @Test
    fun emptyJournalSaysSo() {
        val dir = Files.createTempDirectory("lernet-journal-empty")
        val saved = WindowsBoxProcess(dir).journalText("h")
        assertTrue("Журнал пуст" in saved && "пропуски" !in saved)
    }

    @Test fun aRequestClipNeverIncludesProcessFoldersOrImplicitTechnicalData() {
        DesktopController(DesktopStore(Files.createTempDirectory("lernet-clips"))).use { controller ->
            val request = LiveConnection(
                "id", "work.example", "192.0.2.47:443", "C:\\Private\\Mail.exe", "final",
                listOf("proxy"), 230, 4720, "", "tcp", active = false, startedAt = 1234L
            )
            val chosen = controller.journal.forClipboard(technical = null, requests = listOf(request))
            assertTrue(chosen.contains("Mail.exe"))
            assertTrue(chosen.contains("192.0.2.47:443"))
            assertFalse(chosen.contains("Private"))
            assertFalse(chosen.contains("Технический журнал"))
            val combined = controller.journal.forClipboard(listOf("test token=sensitive"), listOf(request))
            assertTrue(combined.contains("work.example"))
            assertTrue(combined.contains("Технический журнал"))
            assertFalse(combined.contains("sensitive"))
        }
    }

    @Test
    fun saveJournalWritesTheChosenFileAndCopyHasAHeader() {
        val dir = Files.createTempDirectory("lernet-journal-save")
        DesktopController(DesktopStore(dir)).use { controller ->
            controller.tunnel.logDiagnostic("проверка trojan://secret@host:443")
            controller.tunnel.logDiagnostic("""логин {"proxyUsername":"PRIVATE-USER","proxyPassword":"PRIVATE-PASSWORD"}""")
            val target = dir.resolve("export.txt")
            controller.journal.save(target)
            val deadline = System.currentTimeMillis() + 5_000
            while (!Files.exists(target) && System.currentTimeMillis() < deadline) Thread.sleep(20)
            val saved = Files.readString(target)
            assertTrue(saved.startsWith("LerNET "))
            assertTrue(saved.contains("проверка"))
            assertFalse(saved.contains("secret@host"))
            assertTrue("логин" in saved && "PRIVATE" !in saved)
            val copied = controller.journal.forClipboard()
            assertTrue(copied.contains("проверка"))
            assertFalse(copied.contains("secret@host"))
            assertTrue("логин" in copied && "PRIVATE" !in copied)
        }
    }
}
