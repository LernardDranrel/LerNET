package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.desktop.expert.ExpertConfirm
import app.lernet.ui.controls.ClearRequestHistory
import app.lernet.ui.controls.DiscardFolderDraft
import app.lernet.ui.controls.FullProbeDialog
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.NameplateDialog
import app.lernet.ui.controls.RemovePolicyChannel
import app.lernet.ui.controls.RemoveProfileDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two queued actions can run before a window is removed from the accessibility tree. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class DialogDecisionTest {
    private fun show(content: @Composable () -> Unit) = ImageComposeScene(520, 800) {
        CompositionLocalProvider(LocalInspectionMode provides true) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) { content() }
        }
    }

    private fun draw(view: ImageComposeScene) = repeat(5) {
        Snapshot.sendApplyNotifications()
        view.render().close()
    }

    private fun command(view: ImageComposeScene, label: String): () -> Boolean {
        draw(view)
        fun locate(node: SemanticsNode): (() -> Boolean)? {
            val clickable = node.config.getOrNull(SemanticsActions.OnClick)?.action
            if (clickable != null &&
                (
                    node.config.getOrNull(SemanticsProperties.TestTag) == label ||
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
                    )
            ) {
                return clickable
            }
            return node.children.firstNotNullOfOrNull(::locate)
        }
        return checkNotNull(view.semanticsOwners.firstNotNullOfOrNull { locate(it.rootSemanticsNode) }) { label }
    }

    private fun decisions(
        stay: String,
        proceed: String,
        form: @Composable (cancel: () -> Unit, accept: () -> Unit) -> Unit,
    ) {
        var visible by mutableStateOf(true)
        val replies = mutableListOf<Boolean>()
        fun reply(answer: Boolean) {
            replies.add(answer)
            visible = false
        }
        val screen = show { if (visible) form({ reply(false) }, { reply(true) }) }
        try {
            val cancel = command(screen, stay)
            val stale = command(screen, proceed)
            check(cancel())
            check(stale())
            assertEquals(listOf(false), replies)
            draw(screen)
            visible = true
            val leftBehind = command(screen, proceed)
            visible = false
            draw(screen)
            visible = true
            val fresh = command(screen, proceed)
            check(leftBehind())
            check(cancel())
            assertEquals(listOf(false), replies)
            check(fresh())
            check(fresh())
            assertEquals(listOf(false, true), replies)
        } finally {
            screen.close()
        }
    }

    @Test fun cancellingAFullPathProbeDoesNotOpenAnyConnection() = decisions("Отмена", "Проверить полностью") { cancel, accept ->
        FullProbeDialog("Север", cancel, accept)
    }

    @Test fun cancelRetiresLibraryDeletion() = decisions("Отмена", "library_confirm_delete") { cancel, accept ->
        RemoveProfileDialog("Север", 2, true, cancel, accept)
    }

    @Test fun cancelRetiresRenaming() = decisions("Отмена", "Сохранить") { cancel, accept ->
        NameplateDialog("Имя", "Север", "Сохранить", cancel) { accept() }
    }

    @Test fun stayingKeepsTheFolderDraft() = decisions("folder_stay", "folder_discard") { cancel, accept ->
        DiscardFolderDraft("Закрыть настройки?", "Изменения не сохранятся.", cancel, accept)
    }

    @Test fun stayingKeepsTheRouteDraft() = decisions("route-modal-stay", "route-modal-discard") { cancel, accept ->
        DiscardRouteChanges("Закрыть схему?", "Изменения не сохранятся.", cancel, accept)
    }

    @Test fun cancelRetiresChannelDeletion() =
        decisions("expert_channel_delete_cancel", "expert_channel_delete_confirm") { cancel, accept ->
            RemovePolicyChannel("Север", cancel, true, accept)
        }

    @Test fun cancellingExpertActionIsFinal() = decisions("expert_cancel", "expert_confirm") { cancel, accept ->
        ExpertConfirm("Применить шаблон?", "Север", "Применить", accept, cancel)
    }

    @Test fun cancelRetiresAModeChange() = decisions("Отмена", "Включить") { cancel, accept ->
        ModeChangeDialog(false, cancel, accept)
    }

    @Test fun cancelRetiresRequestClearing() = decisions("journal_clear_cancel", "journal_clear_yes") { cancel, accept ->
        ClearRequestHistory(listOf("one"), listOf("one"), { true }, dismiss = cancel) { _, _ -> accept() }
    }

    @Test fun aClearClickCannotAuthorizeANewScopeBeforeItHasBeenShown() {
        val cleared = mutableListOf<Pair<Set<String>, Boolean>>()
        val screen = show {
            ClearRequestHistory(listOf("one", "two", "live"), listOf("one"), { it != "live" }, 5, {}) { rows, recording ->
                cleared.add(rows to recording)
            }
        }
        try {
            val previous = command(screen, "journal_clear_yes")
            check(command(screen, "journal_clear_recording")())
            check(previous())
            assertTrue(cleared.toString(), cleared.isEmpty())
            val beforeHidden = command(screen, "journal_clear_yes")
            check(command(screen, "journal_clear_hidden")())
            check(beforeHidden())
            assertTrue(cleared.toString(), cleared.isEmpty())
            val all = command(screen, "journal_clear_yes")
            check(all())
            check(all())
            assertEquals(listOf(setOf("one", "two") to true), cleared)
        } finally {
            screen.close()
        }
    }
}
