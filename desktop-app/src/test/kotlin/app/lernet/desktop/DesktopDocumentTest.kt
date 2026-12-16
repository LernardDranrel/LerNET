package app.lernet.desktop

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceCodec
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.routing.policy.NetworkPolicy
import java.awt.FileDialog
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class DesktopDocumentTest {
    @Test fun cancelNeverTurnsASuggestionOrAMaskIntoAFile() {
        val requests = listOf(
            DesktopDocument.input(false),
            DesktopDocument.input(true),
            DesktopDocument.report(null),
            DesktopDocument.scheme(false),
            DesktopDocument.archive(null),
            DesktopDocument.program(),
            DesktopDocument.report("LerNET-network-7.json"),
            DesktopDocument.scheme(true),
            DesktopDocument.archive("LerNET-workspace.json"),
            DesktopDocument.journal(LocalDate.of(2026, 9, 21)),
        )
        assertEquals(6, requests.count { it.mode == FileDialog.LOAD })
        assertEquals(4, requests.count { it.mode == FileDialog.SAVE })
        assertNotEquals(requests[0].title, requests[1].title)
        assertEquals("*.json", requests[2].initial)
        assertEquals("*.exe", requests[5].initial)
        assertEquals(
            listOf("LerNET-network-7.json", "LerNET-route.json", "LerNET-workspace.json", "LerNET-журнал-2026-09-21.txt"),
            requests.filter { it.mode == FileDialog.SAVE }.map { it.initial },
        )
        val target = Path.of("Мои файлы", "📼 выбранное имя.json").toAbsolutePath()
        requests.forEach { request ->
            assertNull(request.choose { _, _ -> emptyArray() })
            assertNull(request.choose { _, _ -> arrayOf(target.toFile(), target.resolveSibling("other").toFile()) })
            assertEquals(
                target,
                request.choose { _, actual ->
                    assertSame(request, actual)
                    arrayOf(target.toFile())
                }
            )
        }
    }

    @Test fun workspaceCanDropRefreshLinksAndStillKeepDraftsAndTheOriginalFolder() = runBlocking {
        val link = "https://sub.example/test-private"
        val folder = StoredGroup("base", "База", subscriptionUrl = link)
        val library = StoredState(groups = listOf(folder))
        val workspace = PolicyWorkspace(
            legacy = DesktopTransfer.bundle(library), saved = NetworkPolicy(), draft = NetworkPolicy(revision = 8)
        )
        val visible = ExpertUiState(
            workspace.saved, draft = workspace.draft, selectedTemplateId = workspace.selectedTemplateId,
            templateChoices = workspace.templateChoices
        )
        val offer = DesktopArchiveOffer(library, visible = visible) { workspace }
        val updated = library.copy(groups = listOf(folder.copy(name = "Обновлённая")))
        assertEquals(true, offer.matchesWorkspace(library, visible))
        assertEquals(false, offer.matchesWorkspace(updated, visible))
        assertEquals(false, offer.matchesWorkspace(library, visible.copy(draft = workspace.saved)))
        assertEquals(true, offer.acceptsReplacement(library, visible, workspace))
        assertEquals(false, offer.acceptsReplacement(updated, visible, workspace))
        assertEquals(false, offer.acceptsReplacement(library, visible.copy(workspaceReady = false), workspace))
        assertEquals(false, offer.acceptsReplacement(library, visible, workspace.copy(draft = workspace.saved)))
        assertEquals(false, offer.acceptsReplacement(library, visible, workspace.copy(selectedTemplateName = "Работа")))
        val file = Files.createTempDirectory("lernet-workspace").resolve("stored.json")
        offer.write(file, ArchiveOptions(true, false)) { library }
        val local = Files.readString(file)
        assertEquals(false, local.contains("test-private"))
        val detached = PolicyWorkspaceCodec.decode(local)
        assertNull(detached.legacy.groups.single().subscriptionUrl)
        assertEquals(workspace.draft, detached.draft)
        assertEquals(workspace.templateChoices, detached.templateChoices)
        assertEquals(link, library.groups.single().subscriptionUrl)
        val changed = runCatching { offer.write(file, ArchiveOptions(true, true)) { updated } }
        assertEquals(ArchiveOptions.CHANGED, changed.exceptionOrNull()?.message)
        assertEquals(local, Files.readString(file))
        offer.write(file, ArchiveOptions(true, true)) { library }
        assertEquals(link, PolicyWorkspaceCodec.decode(Files.readString(file)).legacy.groups.single().subscriptionUrl)
    }

    @Test fun theFilenameComesFromTheReviewedFolderNotAnEarlierMenu() {
        val label = "я".repeat(29) + "📼 / дом"
        val state = StoredState(groups = listOf(StoredGroup("id", label)))
        val offer = DesktopArchiveOffer(state, "id")
        val contents = requireNotNull(offer.contents)
        val picker = DesktopDocument.archive(contents.fileName(ArchiveOptions(false, false)))
        assertEquals(FileDialog.SAVE, picker.mode)
        assertEquals("LerNET-${label.replace('/', '_')}.lernet.json", picker.initial)
        assertEquals(false, picker.toString().contains("дом"))
    }
}
