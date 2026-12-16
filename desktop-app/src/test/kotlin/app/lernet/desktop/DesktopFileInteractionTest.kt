package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.ArchiveReview
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.DesktopExpertChrome
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.HostOptions
import app.lernet.ui.controls.NetworkHostField
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopFileInteractionTest : BasicRenderFixture() {
    @Test fun aNumberedEmptyFolderRemainsARealMatchAfterAQuery() {
        val store = DesktopStore(Files.createTempDirectory("lernet-library-empty-search"))
        val groups = listOf(StoredGroup("base", "Папка"), StoredGroup("second", "Папка"))
        store.save(StoredState(groups = groups, mode = "PROXY", autostart = false, crashGuard = false))
        val controller = DesktopController(store, runtime = WindowsRuntime(coreExecutable = { error("Offline library") }))
        val shelf = DesktopShelfView().apply { search = "Папка · №2" }
        val imports = mutableListOf<String?>()
        val scene = ImageComposeScene(460, 750, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    ConfigList(
                        DesktopShelfSource(
                            ui.saved,
                            tunnel = TunnelSnapshot(TunnelStatus.STOPPED),
                            probes = emptyMap(),
                        ),
                        controller,
                        commands = ShelfCommands(
                            onImport = { imports += it },
                            onGroupRoutes = {},
                            onExportGroup = {},
                            onSelect = { error("A search cannot change the active cassette") },
                        ),
                        interaction = ShelfInteraction(compact = true),
                        shelfView = shelf,
                    ) {}
                }
            }
        }
        try {
            awaitNode(scene, "Поиск готов") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "library_found" && "Сверяем выходы…" !in texts(it)
            }
            screenshot(scene, "windows-library-empty-match-150")
            val tags = nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            assertThat(tags).doesNotContain("library_empty_filter")
            assertThat(tags).doesNotContain("library_folder_actions_base")
            assertThat(tags).contains("library_folder_actions_second")
            assertThat(nodes(scene).flatMap(::texts)).contains("Папок · 1")
            assertThat(tags).contains("library_empty_place_second")
            click(scene, "Добавить кассету")
            assertThat(imports).containsExactly("second")
            shelf.search = ""
            awaitNode(scene, "Обе папки") { it.config.getOrNull(SemanticsProperties.TestTag) == "library_folder_base" }
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Папка пуста")
            val key = awaitNode(scene, "Раскрыть") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "library_expand_second"
            }
            checkNotNull(key.config[SemanticsActions.OnClick].action).invoke()
            awaitNode(scene, "Пустая папка") { it.config.getOrNull(SemanticsProperties.TestTag) == "library_empty_place_second" }
            assertThat(nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) })
                .doesNotContain("library_empty_place_base")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun expertShowsAFileFailureAndUndoWithoutLeavingTheWorkspace() {
        val dir = Files.createTempDirectory("lernet-expert-feedback")
        val store = DesktopStore(dir)
        store.save(StoredState(groups = listOf(StoredGroup("base", "База")), autostart = false, crashGuard = false))
        val bad = Files.writeString(dir.resolve("incomplete.json"), """{"schema":""")
        val controller = DesktopController(store, runtime = WindowsRuntime(coreExecutable = { error("Offline library") }))
        val state = ExpertUiState(NetworkPolicy(), reducedMotion = true)
        val scene = ImageComposeScene(698, 485, Density(1f, 1.5f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopExpert(
                            state,
                            {
                                check(it == ExpertIntent.Import)
                                controller.archives.open(bad, expert = true)
                            },
                            chrome = DesktopExpertChrome(notices = { ExpertFeedback(controller, it) }),
                        )
                    }
                }
            }
        }
        try {
            val close = "expert_action_close"
            fun visible(test: (String) -> Boolean) = awaitNode(scene, "Результат действия") {
                val ui = controller.state.value
                !ui.archiveBusy && ui.message in texts(it) && test(ui.message)
            }
            check(command(scene, "expert_tools_open")())
            check(command(scene, "expert_workspace_import")())
            visible { "архив" in it && "Не удалось" in it }
            assertThat(controller.state.value.archive).isNull()
            screenshot(scene, "windows-expert-archive-failure-150")
            fun findTemplate(node: SemanticsNode): SemanticsNode? =
                if ("Общий" in texts(node) && node.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null) {
                    node
                } else {
                    node.children.firstNotNullOfOrNull(::findTemplate)
                }
            val template = scene.semanticsOwners.firstNotNullOf { findTemplate(it.unmergedRootSemanticsNode) }
            val layout = mutableListOf<TextLayoutResult>()
            check(template.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout))
            val title = layout.single()
            assertThat(title.layoutInput.text.text).isEqualTo("Общий")
            assertThat(title.getLineEnd(0, visibleEnd = true)).isEqualTo("Общий".length)
            assertThat(title.isLineEllipsized(0)).isFalse()
            assertThat(title.hasVisualOverflow).isFalse()
            check(command(scene, close)())
            assertThat(controller.state.value.message).isEmpty()
            val path = dir.resolve("journal.txt")
            controller.journal.save(path)
            visible { "Журнал сохранён" in it }
            assertThat(Files.readString(path)).contains("для Windows")
            check(command(scene, close)())
            val repeated = "Версия скопирована"
            controller.showMessage(repeated)
            visible { it == repeated }
            val first = command(scene, close)
            controller.showMessage(repeated)
            check(first())
            assertThat(controller.state.value.message).isEqualTo(repeated)
            visible { it == repeated }
            check(command(scene, close)())
            assertThat(controller.state.value.message).isEmpty()
            controller.library.deleteGroup("base")
            assertThat(controller.state.value.saved.groups).isEmpty()
            val undo = command(scene, "undo_delete")
            screenshot(scene, "windows-expert-undo-library-150")
            check(undo())
            assertThat(controller.state.value.saved.groups.single().id).isEqualTo("base")
            assertThat(controller.library.undoOffer.value).isNull()
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun leadingZerosRequireAnExplicitChoiceAndTheReplacementIsBoundToOneHost() {
        var address by mutableStateOf("010.000.1.8")
        val changes = mutableListOf<String>()
        val scene = ImageComposeScene(460, 750, Density(1f, 1.25f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    NetworkHostField(
                        "IP назначения",
                        address,
                        {
                            changes.add(it)
                            address = it
                        },
                        options = HostOptions(numericOnly = true),
                    )
                }
            }
        }
        try {
            fun prepare() {
                command(scene, "host_dial")()
                awaitNode(scene, "decimal proposal") {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "host_dial_set" &&
                        !it.config.contains(SemanticsProperties.Disabled)
                }
            }
            prepare()
            screenshot(scene, "windows-address-leading-zero-review-125")
            val stale = command(scene, "host_dial_set")
            command(scene, "host_dial_cancel")()
            stale()
            assertThat(changes).isEmpty()
            assertThat(address).isEqualTo("010.000.1.8")
            prepare()
            val old = command(scene, "host_dial_set")
            address = "192.000.2.1"
            awaitNode(scene, "new address") { texts(it).any { value -> "192.0.2.1" in value } }
            old()
            assertThat(changes).isEmpty()
            prepare()
            val save = command(scene, "host_dial_set")
            save()
            save()
            assertThat(changes).containsExactly("192.0.2.1")
        } finally {
            scene.close()
        }
    }

    @Test
    fun theExpertShelfKeepsTheFolderAndLibraryExportsSeparate() = reviewShelf { scene, controller ->
        val before = controller.state.value.saved
        fun scope() = texts(
            awaitNode(scene, "Область архива") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "archive_export_scope"
            }
        )
        check(command(scene, "library_folder_actions_base")())
        click(scene, "Экспортировать папку")
        assertThat(scope()).contains("Только папка «База»")
        screenshot(scene, "windows-expert-export-folder-150")
        check(command(scene, "archive_export_cancel")())
        click(scene, "Добавить конфиг или папку")
        click(scene, "Экспортировать всё")
        assertThat(scope()).contains("Архив · Вся библиотека")
        fun unavailable() = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "archive_export_unavailable" }
        assertThat(unavailable()).isTrue()
        check(command(scene, "archive_export_templates")())
        awaitNode(scene, "Доступно") {
            it.config.getOrNull(SemanticsProperties.TestTag) == "archive_export_choose" && !it.config.contains(SemanticsProperties.Disabled)
        }
        assertThat(unavailable()).isFalse()
        screenshot(scene, "windows-expert-export-library-150")
        check(command(scene, "archive_export_cancel")())
        command(scene, "library_folder_actions_base")
        assertThat(controller.state.value.saved).isEqualTo(before)
    }

    @Test
    fun theExpertShelfShowsWhenTheReviewedCopyIsAlreadyOutOfDate() = reviewShelf { scene, controller ->
        check(command(scene, "library_manage_de")())
        val copy = command(scene, "library_profile_copy")
        controller.library.rename("de", "Обновлённый")
        check(copy())
        val dismiss = command(scene, "library_copy_issue")
        screenshot(scene, "windows-expert-copy-replaced-150")
        check(dismiss())
        command(scene, "library_manage_de")
        assertThat(controller.state.value.saved.profiles.single().name).isEqualTo("Обновлённый")
        assertThat(controller.state.value.saved.selectedProfileId).isEqualTo("de")
    }

    @Test
    fun anAddButtonCannotApproveReplacementEvenIfBothClicksPrecedeTheNextFrame() {
        val raw = TransferCodec.encode(
            TransferBundle(
                scope = "all", groups = listOf(TransferGroup("studio", "Студия", emptyList())),
                profiles = emptyList(), rules = emptyList()
            )
        )
        val review = ArchiveReview.read(raw, emptyList(), emptySet())
        val choices = mutableListOf<Pair<Boolean, Boolean>>()
        var cancelled = 0
        val scene = ImageComposeScene(480, 740, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ArchiveReviewDialog(review, true, { cancelled++ }) { links, replace -> choices.add(links to replace) }
            }
        }
        try {
            val add = command(scene, "archive-accept")
            check(command(scene, "archive-replace")())
            check(add())
            assertThat(choices).isEmpty()
            val replace = command(scene, "archive-replace-confirm")
            val back = command(scene, "archive-back")
            check(back())
            check(replace())
            check(add())
            assertThat(choices).isEmpty()
            assertThat(cancelled).isEqualTo(0)
            check(command(scene, "archive-replace")())
            val confirmed = command(scene, "archive-replace-confirm")
            check(confirmed())
            check(confirmed())
            check(back())
            assertThat(choices).containsExactly(false to true)
            assertThat(cancelled).isEqualTo(0)
        } finally {
            scene.close()
        }
    }

    @Test
    fun aQueuedExportCannotRestoreSubscriptionLinksAfterOptOutOrCancel() {
        val approved = mutableListOf<ArchiveOptions>()
        fun offer() = ArchiveContents(null, folders = 1, profiles = 2, subscriptions = 1, templates = 1, rules = 2)
        var contents by mutableStateOf(offer())
        var cancelled = 0
        val scene = ImageComposeScene(510, 750, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                ArchiveExportDialog(contents, { cancelled++ }) { approved += it }
            }
        }
        try {
            val exportWithLinks = command(scene, "archive_export_choose")
            check(command(scene, "archive_export_subscriptions")())
            check(exportWithLinks())
            assertThat(approved).isEmpty()
            val detached = command(scene, "archive_export_choose")
            check(command(scene, "archive_export_cancel")())
            check(detached())
            assertThat(approved).isEmpty()
            assertThat(cancelled).isEqualTo(1)
            contents = offer()
            val previousOffer = command(scene, "archive_export_choose")
            contents = offer()
            val optOut = command(scene, "archive_export_subscriptions")
            check(previousOffer())
            check(optOut())
            assertThat(approved).isEmpty()
            val confirm = command(scene, "archive_export_choose")
            check(confirm())
            check(confirm())
            assertThat(approved).containsExactly(ArchiveOptions(templates = true, subscriptions = false))
            contents = ArchiveContents(null, folders = 1, profiles = 0, subscriptions = 1, templates = 1, rules = 0)
            check(command(scene, "archive_export_subscriptions")())
            awaitNode(scene, "Пустая папка без подписки") { "Папки сохранятся без ссылок на обновление." in texts(it) }
            assertThat(nodes(scene).flatMap(::texts).none { it.contains("локальные копии") }).isTrue()
        } finally {
            scene.close()
        }
    }
}
