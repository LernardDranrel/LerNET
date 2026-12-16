package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import app.lernet.config.transfer.ArchiveOptions
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Headless Compose windows with synthetic files and clipboard. All HTTP is an injected response. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopArchiveImportTest : DesktopImportFixture() {
    @Test fun disposalAndShutdownUseOneCloseOrderEvenIfExpertFailsToExit() {
        val actions = mutableListOf<String>()
        val close = DesktopSessionClose(
            { actions += "subscriptions" },
            {
                actions += "expert"
                error("offline")
            },
            { actions += "simple" },
        )
        assertTrue(runCatching { close() }.isFailure)
        close()
        assertEquals(listOf("subscriptions", "expert", "simple"), actions)
    }

    @Test fun archivePreviewCanBeCancelledAndWorkspaceCommitWaitsForAcknowledgement() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            val text = DesktopTransfer.export(library)
            clip = text
            click("import_paste")
            waitFor { "Открыть архив" in texts() && enabled() }
            click("import_submit")
            waitFor { find("archive-back") != null }
            click("archive-back")
            waitFor { find("archive-back") == null && "Открыть архив" in texts() }
            assertEquals(library, store.load())
            click("import_submit")
            waitFor { find("archive-accept") != null }
            click("archive-accept")
            waitFor { !open }
            assertEquals(4, store.load().groups.size)
            val workspace = DesktopArchive(DesktopTransfer.review(library, text), expert = true)
            runBlocking {
                val started = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val operation = async {
                    controller.archives.save(workspace, false, false) { _, _ ->
                        started.complete(Unit)
                        release.await()
                        error("Временная ошибка")
                    }
                }
                withTimeout(5000L) { started.await() }
                assertFalse(operation.isCompleted)
                release.complete(Unit)
                assertTrue(operation.await() is DesktopImportResult.Refused)
            }
            assertEquals(4, store.load().groups.size)
        }
    }

    @Test fun aChangedLibraryCannotBeErasedByAnEarlierWorkspaceReview() = exerciseReplacement(rename = true)

    @Test fun aCurrentWorkspaceReviewCanReplaceExactlyOnce() = exerciseReplacement(rename = false)

    private fun exerciseReplacement(rename: Boolean) = Fixture().use {
        with(it) {
            val file = Files.writeString(dir.resolve("review.lernet.json"), DesktopTransfer.export(library))
            controller.archives.open(file, expert = true, approval = DesktopArchiveOffer(controller.state.value.saved))
            waitFor { controller.state.value.archive != null }
            val reviewed = requireNotNull(controller.state.value.archive)
            if (rename) assertTrue(controller.library.renameGroup("lab", "Изменено в библиотеке"))
            val calls = AtomicInteger()
            controller.archives.accept(reviewed, false, true) { _, replace ->
                assertTrue(replace)
                calls.incrementAndGet()
            }
            controller.archives.accept(reviewed, false, true) { _, _ -> calls.incrementAndGet() }
            waitFor { !controller.state.value.busy }
            assertEquals(if (rename) 0 else 1, calls.get())
            assertNull(controller.state.value.archive)
            if (rename) {
                assertTrue(controller.state.value.message.contains("изменил"))
                assertEquals("Изменено в библиотеке", store.load().groups.single { it.id == "lab" }.name)
            }
        }
    }

    @Test fun cancellingWorkspaceCommitReleasesArchiveUiAndPreviousDialogCannotClaimNextFile() = Fixture().use {
        with(it) {
            val file = Files.writeString(dir.resolve("first.lernet.json"), DesktopTransfer.export(library))
            val second = Files.writeString(dir.resolve("other.lernet.json"), DesktopTransfer.export(library))
            controller.archives.open(file, expert = true)
            waitFor { controller.state.value.archive != null }
            val first = requireNotNull(controller.state.value.archive)
            val claimed = AtomicInteger()
            controller.archives.accept(first, false, false) { _, _ ->
                claimed.incrementAndGet()
                throw CancellationException("SECRET workspace closed")
            }
            waitFor { !controller.state.value.busy }
            assertEquals(1, claimed.get())
            assertNull(controller.state.value.archive)
            assertFalse(controller.state.value.message.contains("SECRET"))
            assertTrue(controller.state.value.message.contains("отмен", ignoreCase = true))
            controller.archives.open(second, expert = true)
            waitFor { controller.state.value.archive != null }
            val next = requireNotNull(controller.state.value.archive)
            assertNotSame(first, next)
            controller.archives.accept(first, false, false) { _, _ -> claimed.incrementAndGet() }
            controller.archives.dismiss(first)
            assertSame(next, controller.state.value.archive)
            controller.archives.accept(next, false, false) { _, _ -> claimed.incrementAndGet() }
            controller.archives.accept(next, false, false) { _, _ -> claimed.incrementAndGet() }
            waitFor { !controller.state.value.busy }
            assertEquals(2, claimed.get())
            assertEquals(library, store.load())
        }
    }

    @Test fun unfinishedImportCannotBeOverlappedByAnExportOfTheOldLibrary() = Fixture().use {
        with(it) {
            val file = Files.writeString(dir.resolve("review.lernet.json"), DesktopTransfer.export(library))
            val dest = Files.writeString(dir.resolve("prior.lernet.json"), "original")
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            controller.archives.open(file, expert = true)
            waitFor { controller.state.value.archive != null }
            val preview = requireNotNull(controller.state.value.archive)
            controller.archives.accept(preview, false, false) { _, _ ->
                started.complete(Unit)
                release.await()
            }
            try {
                waitFor { started.isCompleted }
                val offer = DesktopArchiveOffer(controller.state.value.saved)
                controller.archives.exportTo(dest, offer, ArchiveOptions(false, true))
                assertTrue(controller.state.value.busy)
                assertFalse(controller.state.value.message.startsWith("Создаём архив"))
                assertEquals("original", Files.readString(dest))
            } finally {
                release.complete(Unit)
                waitFor { !controller.state.value.busy }
            }
            assertEquals("original", Files.readString(dest))
        }
    }
}
