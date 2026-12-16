package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.config.parse.ImportPlan
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Headless Compose windows with synthetic files and clipboard. All HTTP is an injected response. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopImportTest : DesktopImportFixture() {
    @Test fun cancellingTheFirstReadCannotEraseTheNextJobOrDiscloseItsContents() {
        val started = Array(2) { CountDownLatch(1) }
        val release = Array(2) { CountDownLatch(1) }
        val finished = CountDownLatch(1)
        val reads = AtomicInteger()
        Fixture(firstReader = {
            val i = reads.getAndIncrement()
            started[i].countDown()
            check(release[i].await(12, TimeUnit.SECONDS))
            if (i == 0) {
                finished.countDown()
                throw IOException("PRIVATE")
            }
            second
        }).use { it.checkSupersededRead(started, release, finished, reads) }
    }

    private fun Fixture.checkSupersededRead(
        started: Array<CountDownLatch>,
        release: Array<CountDownLatch>,
        finished: CountDownLatch,
        reads: AtomicInteger,
    ) {
        try {
            waitFor { find("first_file_slot") != null }
            picker = dir.resolve("first")
            val bounds = tag("first_file_slot").boundsInRoot
            click("first_file_slot", twice = true)
            waitFor { started[0].count == 0L && find("first_file_cancel") != null }
            assertEquals(bounds, tag("first_file_cancel").boundsInRoot)
            shot("windows-first-file-reading-150")
            click("first_file_cancel")
            picker = dir.resolve("second")
            click("first_file_slot")
            waitFor { started[1].count == 0L && find("first_file_cancel") != null }
            release[0].countDown()
            waitFor { finished.count == 0L }
            repeat(10) { draw() }
            assertNotNull(find("first_file_cancel"))
            assertFalse("PRIVATE" in texts() || "Не удалось" in texts())
            release[1].countDown()
            waitFor { find("import_concealed") != null && find("first_file_slot") != null }
            assertFalse("PRIVATE" in texts() || "Не удалось" in texts())
            assertEquals(2, reads.get())
            click("first_review")
            assertEquals(listOf(second), checked)
            assertTrue(store.load().profiles.isEmpty())
        } finally {
            release.forEach { gate -> gate.countDown() }
        }
    }

    @Test fun aClipboardFailureAfterCancellationCannotCoverANewFile() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        Fixture(readClipboard = {
            started.countDown()
            release.await(12, TimeUnit.SECONDS)
            throw IOException("PRIVATE")
        }).use {
            with(it) {
                try {
                    waitFor { find("import_paste") != null }
                    click("import_paste")
                    waitFor { started.count == 0L && "Прервать" in texts() }
                    click("import_cancel")
                    picker = Files.writeString(dir.resolve("other.json"), sample)
                    click("import_from_file")
                    waitFor { enabled() }
                } finally {
                    release.countDown()
                }
                repeat(12) { draw() }
                assertFalse("Не удалось" in texts() || "PRIVATE" in texts())
                assertNotNull(find("import_concealed"))
                click("import_submit")
                waitFor { !open }
                assertEquals(1, store.load().profiles.size)
            }
        }
    }

    @Test fun stayingOnImportDisarmsTheDiscardButtonAndAllowsANewDecision() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            input("import_input", sample)
            waitFor { enabled() }
            click("import_cancel")
            val stay = tag("import_stay").config[SemanticsActions.OnClick].action!!
            val discard = tag("import_discard").config[SemanticsActions.OnClick].action!!
            stay()
            discard()
            assertTrue(open)
            waitFor { find("import_discard") == null && enabled() }
            click("import_cancel")
            discard()
            assertTrue(open)
            click("import_discard", twice = true)
            waitFor { !open }
            assertEquals(0, commits.get())
        }
    }

    @Test fun anOldSaveCannotRetryTheFailedWriteWithoutAnotherDecision() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            input("import_input", sample)
            waitFor { enabled() }
            fail = true
            val old = tag("import_submit").config[SemanticsActions.OnClick].action!!
            click("import_submit")
            waitFor { find("import_error") != null && enabled() }
            assertEquals(1, commits.get())
            fail = false
            old()
            repeat(5) { draw() }
            assertTrue(open)
            assertNotNull(find("import_error"))
            assertEquals(1, commits.get())
            click("import_submit")
            waitFor { !open }
            assertEquals(2, commits.get())
            assertEquals(1, store.load().profiles.size)
        }
    }

    @Test fun theDownloadActionCannotAcceptAnAnswerItHasNotDisplayed() = Fixture().use {
        with(it) {
            feed = first
            clip = source
            waitFor { find("import_input") != null }
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            val download = tag("import_submit").config[SemanticsActions.OnClick].action!!
            click("import_submit")
            waitFor { find("import_discard_response") != null && enabled() }
            download()
            repeat(5) { draw() }
            assertTrue(open)
            assertTrue(enabled())
            assertNotNull(find("import_discard_response"))
            assertEquals(0, commits.get())
            click("import_submit")
            waitFor { !open }
            assertEquals(1, commits.get())
            assertEquals(1, calls.get())
        }
    }

    @Test fun physicalDoubleClickOnDownloadLeavesTheResponseOpenForReview() {
        checkRapidTaps(nearEdge = false)
        checkRapidTaps(nearEdge = true)
    }

    private fun checkRapidTaps(nearEdge: Boolean) = Fixture().use {
        with(it) {
            feed = first
            clip = source
            waitFor { find("import_input") != null }
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            val key = tag("import_submit").boundsInWindow
            val download = if (nearEdge) Offset(key.center.x, key.bottom - 3) else key.center
            tap(download, 1000)
            waitFor { find("import_discard_response") != null && enabled() }
            val save = tag("import_submit").boundsInWindow
            tap(download, 1150)
            tap(download, 1300)
            repeat(6) { draw() }
            assertTrue("Unexpected change at $download, save bounds $save", open && enabled())
            assertNotNull(find("import_discard_response"))
            assertEquals(0, commits.get())
            tap(save.center, 2100)
            waitFor { !open }
            assertEquals(1, commits.get())
            assertEquals(1, calls.get())
        }
    }

    @Test fun failedCommitLeavesTheOriginalPrivateDraftAndItsDestinationEditable() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            shot("windows-import-ready-150")
            input("import_input", "{bad json}")
            waitFor { find("import_error") != null }
            assertFalse(enabled())
            click("import_cancel")
            shot("windows-import-leave-150")
            click("import_stay")
            assertTrue("{bad json}" in texts())
            picker = dir.resolve("selected.json").also { path -> Files.writeString(path, "\uFEFF$sample") }
            click("import_from_file")
            waitFor { find("import_concealed") != null && enabled() }
            input("import_name", "Первая")
            fail = true
            click("import_submit", twice = true)
            waitFor { find("import_error") != null && enabled() }
            assertTrue(open)
            assertEquals(1, commits.get())
            assertEquals(library, store.load())
            assertFalse("PRIVATE" in texts())
            assertTrue("Первая" in texts())
            shot("windows-import-failure-150")
            val error = tag("import_error")
            assertTrue("Error must be visible above the action", error.boundsInRoot.height >= error.size.height - 1f)
            assertTrue(error.boundsInRoot.bottom <= tag("import_submit").boundsInRoot.top + 1f)
            click("import_reveal")
            assertTrue(sample in texts())
            click("import_reveal")
            click("import_destination")
            click("destination_folder_other")
            val confirm = nodes().first { node ->
                node.config.contains(SemanticsActions.OnClick) &&
                    node.config.getOrNull(SemanticsProperties.Text)
                        .orEmpty().any { row -> row.text == "Выбрать" }
            }
            confirm.config[SemanticsActions.OnClick].action!!.invoke()
            repeat(4) { draw() }
            fail = false
            click("import_submit", twice = true)
            waitFor { !open }
            assertEquals(2, commits.get())
            val stored = store.load()
            assertEquals("Первая", stored.profiles.single().name)
            assertEquals("other", stored.profiles.single().groupId)
            assertEquals("other", stored.selectedFolderId)
            assertEquals(0, calls.get())
        }
    }

    @Test fun aMissingDestinationDoesNotOrphanProfilesAndAListKeepsIndividualNames() = Fixture().use {
        with(it) {
            val prepared = requireNotNull(ImportPlan.review("$first\n$second"))
            assertTrue(controller.imports.save(prepared, "missing", "") is DesktopImportResult.Refused)
            assertTrue(store.load().profiles.isEmpty())
            assertSame(DesktopImportResult.Saved, controller.imports.save(prepared, "lab", "Имя"))
            val saved = store.load()
            assertEquals(listOf("Первый", "Второй"), saved.profiles.map { p -> p.name })
            assertTrue(saved.profiles.all { p -> p.groupId == "lab" })
            assertEquals("lab", saved.selectedFolderId)
            val one = requireNotNull(ImportPlan.review(sample))
            assertSame(DesktopImportResult.Saved, controller.imports.save(one, "other", "Другой"))
            assertEquals(saved.selectedProfileId, store.load().selectedProfileId)
            assertEquals(saved.selectedFolderId, store.load().selectedFolderId)
        }
    }
}
