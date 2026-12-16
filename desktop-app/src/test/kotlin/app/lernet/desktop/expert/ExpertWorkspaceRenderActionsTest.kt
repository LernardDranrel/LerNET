package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.desktop.DesktopArchiveOffer
import app.lernet.desktop.DesktopWorkspaceExport
import app.lernet.desktop.StoredGroup
import app.lernet.desktop.StoredOutbound
import app.lernet.desktop.StoredProfile
import app.lernet.desktop.StoredState
import app.lernet.desktop.WindowsGuardPreference
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.ArchiveExportDialog
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertWorkspaceRenderActionsTest : ExpertRenderFixture() {
    private inner class DraftCommands {
        val commands = mutableListOf<ExpertIntent>()
        val saved = NetworkPolicy(revision = 8)
        val applied = saved.copy(revision = 7)
        val row = ExpertConnection("f", "Телефон", "local.example", "tcp", "По правилу", "", active = false)
        val url = "https://sub.example/private-value"
        val account = StoredGroup("base", "База", subscriptionUrl = url)
        val exit = StoredOutbound("a", "office", "socks", """{"type":"socks","tag":"office","server":"127.0.0.1","server_port":1}""")
        val item = StoredProfile("de", "Берлин", "JSON_PASTE", listOf(exit), exit.id, groupId = "base", subscriptionUrl = url)
        val library = StoredState(profiles = listOf(item), groups = listOf(account))
        var state by mutableStateOf(
            ExpertUiState(
                saved, applied = applied, appliedRevision = applied.revision,
                profiles = listOf(ExpertProfile(item.id, item.name, account.id, subscriptionUrl = url)),
                folders = listOf(ExpertFolder(account.id, account.name, url, listOf(item.id))),
                phase = ExpertPhase.RUNNING, connections = listOf(row), capabilities = PolicyControlCapabilities(true, true, true)
            )
        )
        val request = DesktopWorkspaceExport()
        val options = mutableListOf<ArchiveOptions>()
        val scene = expertScene(990, 770) {
            DesktopExpert(state, { event ->
                if (event == ExpertIntent.Export) {
                    request.review(DesktopArchiveOffer(library, visible = state) { error("No disk access") })
                } else {
                    commands.add(event)
                }
            })
            request.Dialog { offer, choice ->
                check(offer.matchesWorkspace(library, state))
                options.add(choice)
                commands.add(ExpertIntent.Export)
            }
        }

        private fun reviewEachCommand() {
            render(scene)
            fun tool(tag: String) {
                pressTag(scene, "expert_tools_open")
                pressTag(scene, tag)
            }
            tool("expert_workspace_export")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("секреты конфигов") }).isTrue()
            assertThat(nodes(scene).flatMap(::texts).none { it.contains("private-value") }).isTrue()
            screenshot(scene, "windows-expert-workspace-secrets")
            pressTag(scene, "expert_export_cancel")
            assertThat(options).isEmpty()
            tool("expert_workspace_export")
            pressTag(scene, "archive_export_subscriptions")
            byTag(scene, "archive_export_detached")
            screenshot(scene, "windows-expert-workspace-detached")
            pressTag(scene, "expert_export_accept")
            assertThat(options).containsExactly(ArchiveOptions(true, false))
            tool("expert_workspace_import")
            tool("expert_clear_history")
            pressTag(scene, "expert_confirm")
            tool("expert_restore_draft")
            pressTag(scene, "expert_confirm")
            pressTag(scene, "expert_apply_saved")
            pressTag(scene, "expert_confirm")
            state = state.copy(
                draft = saved.copy(revision = 9),
                draftErrors = listOf("Открой ветку и выбери выход.", "Выбери рабочую папку.")
            )
            render(scene)
            pressTag(scene, "expert_draft_errors")
            screenshot(scene, "windows-expert-draft-problems")
            assertThat(nodes(scene).flatMap(::texts)).contains("Выбери рабочую папку.")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "expert_draft_cancel")
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(
                ExpertIntent.Export, ExpertIntent.Import, ExpertIntent.ClearConnectionHistory,
                ExpertIntent.RestoreAppliedToDraft, ExpertIntent.ApplySaved, ExpertIntent.DiscardDraft
            ).inOrder()
        }

        fun verify() {
            try {
                reviewEachCommand()
            } finally {
                scene.close()
            }
        }
    }

    @Test fun aShortExpertWorkspaceDismissesOnlyTheCurrentStopAndShowsTheActualBoundary() {
        val commands = mutableListOf<ExpertIntent>()
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), phase = ExpertPhase.RUNNING, desiredEnabled = true,
                administrator = true, tunnelIdentity = "old", tunnelHealth = ExpertTunnelHealth.HEALTHY,
                protection = ExpertProtection(systemGuardEnforced = true), reducedMotion = true
            )
        )
        val scene = expertScene(652, 410, 1.4f) { DesktopExpert(state, commands::add) }
        fun lever() {
            val control = nodes(scene).single { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Постоянный туннель") }
            }
            check(control.config[SemanticsActions.OnClick].action!!.invoke())
            render(scene)
        }
        try {
            render(scene)
            lever()
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("останется включённой") }).isTrue()
            screenshot(scene, "windows-expert-confirm-stop-held")
            state = state.copy(tunnelIdentity = "new", protection = ExpertProtection(systemGuardEnforced = false))
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Остановить управление сетью?")
            lever()
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("может идти напрямую") }).isTrue()
            pressTag(scene, "expert_cancel")
            assertThat(commands).isEmpty()
            lever()
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(ExpertIntent.Stop)
        } finally {
            scene.close()
        }
    }

    @Test fun anEmptyRailAddsOnceAndAnEmptySearchCanAlwaysReturnToTheLibrary() {
        val blank = ExpertUiState(NetworkPolicy())
        val populated = blank.copy(profiles = listOf(ExpertProfile("work", "Офис")))
        var state by mutableStateOf(blank)
        var added = 0
        val scene = expertScene(302, 470, 1.25f) {
            Column(Modifier.fillMaxSize()) {
                ExpertLibraryRail(state, { error("Unexpected navigation") }) { added++ }
            }
        }
        try {
            render(scene)
            pressTag(scene, "expert_library_add")
            assertThat(added).isEqualTo(1)
            state = populated
            render(scene)
            enterText(scene, "expert_library_query", "Дома")
            assertThat(nodes(scene).flatMap(::texts)).contains("Ничего не найдено")
            click(scene, "Сбросить поиск")
            assertThat(nodes(scene).flatMap(::texts)).contains("Офис")
            enterText(scene, "expert_library_query", "Дома")
            state = blank
            render(scene)
            state = populated
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).contains("Офис")
        } finally {
            scene.close()
        }
    }

    @Test fun openingAReferenceShowsTheOwnerAndTheListDoesNotComposeHundredsAtOnce() {
        val folder = PolicyScope.Folder("eu")
        val tree = PolicyTree(
            folder,
            (1..150).map { index ->
                PolicyNode("n$index", title = "Ветка $index", target = PolicyTarget.Profile("de"))
            }
        )
        val profile = ExpertProfile("de", "Берлин")
        val state = ExpertUiState(
            NetworkPolicy(trees = listOf(tree)), profiles = listOf(profile),
            folders = listOf(ExpertFolder("eu", "База")),
            exits = listOf(
                ExpertExit("primary", "Берлин", "Отдельный конфиг", ExitPhase.READY, profileId = "de")
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        var opened = 0
        val scene = expertScene(812, 970) {
            ExpertExits(
                state,
                commands::add,
                Modifier.fillMaxSize(),
                navigation = ExitNavigation(openRoutes = { opened++ }),
            )
        }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            val initial = nodes(scene).flatMap(::texts)
            assertThat(initial).contains("Ветка 6")
            assertThat(initial).doesNotContain("Ветка 7")
            pressTag(scene, "exit_references_more")
            assertThat(nodes(scene).flatMap(::texts)).contains("Ветка 7")
            pressTag(scene, "exit_reference_6")
            assertThat(commands).containsExactly(ExpertIntent.SelectScope(folder))
            assertThat(opened).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    @Test fun aNarrowSideLibraryOpensTheExactProfileAndDoesNotMutateASubscription() {
        val commands = mutableListOf<ExpertIntent>()
        val copies = mutableListOf<String>()
        val url = "https://list.invalid/private"
        val state = ExpertUiState(
            NetworkPolicy(), administrator = true, reducedMotion = true,
            profiles = listOf(ExpertProfile("p1", "Персональный"), ExpertProfile("p2", "Читаю", "feeds", subscriptionUrl = url)),
            folders = listOf(ExpertFolder("feeds", "Подборка", url, listOf("p2")))
        )
        val scene = expertScene(614, 650, 1.2f) {
            DesktopExpert(
                state,
                commands::add,
                library = ExpertLibraryActions(
                    onCopyProfile = {
                        copies.add(it)
                        "p3"
                    },
                ),
            )
        }
        try {
            render(scene)
            pressTag(scene, "library_open")
            screenshot(scene, "windows-expert-compact-library")
            click(scene, "Персональный")
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).contains("Холодный старт конфига")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "workspace_library" }).isTrue()
            pressTag(scene, "exit_cold")
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "route-modal-stay")
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "route-modal-discard")
            pressTag(scene, "library_open")
            click(scene, "Читаю")
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).contains("Конфиг подписки")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains(url) }).isFalse()
            screenshot(scene, "windows-expert-compact-subscription")
            val copy = nodes(scene).last { "Скопировать себе" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            check(copy.config[SemanticsActions.OnClick].action!!.invoke())
            render(scene)
            assertThat(copies).containsExactly("p2")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Конфиг подписки")
            assertThat(commands).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun guardDamagedChoiceKeepsTheObservedFiltersAndAllowsInspectionWithoutConsent() {
        val commands = mutableListOf<ExpertIntent>()
        val broken = ExpertProtection(
            observed = ProtectionState.OFF,
            explanation = WindowsGuardPreference.UNKNOWN,
            preferenceKnown = false,
        )
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), administrator = true, protection = broken))
        val scene = expertScene(790, 710, 1.25f) { DesktopExpert(state, { commands.add(it) }) }
        try {
            render(scene)
            pressTag(scene, "expert_tools_open")
            pressTag(scene, "expert_protection_open")
            val labels = nodes(scene).flatMap(::texts)
            assertThat(labels.any { it.contains("Не удалось прочитать настройку") }).isTrue()
            assertThat(labels).contains(broken.explanation)
            screenshot(scene, "windows-expert-guard-damaged")
            pressTag(scene, "guard_inspect")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard)
            pressTag(scene, "guard_restore")
            state = state.copy(protection = broken.copy(preferenceKnown = true, explanation = "Состояние прочитано"))
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_confirm" }).isFalse()
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "guard_restore" }).isFalse()
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard)
        } finally {
            scene.close()
        }
    }

    @Test fun guardInspectionNeedsNoConsentAndCannotStopExpertOrOfferAnAccidentalRecovery() {
        val commands = mutableListOf<ExpertIntent>()
        val active = ExpertProtection(systemGuardEnforced = true, explanation = "Windows удерживает трафик", checkedAt = "09:22:05")
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), phase = ExpertPhase.RUNNING, desiredEnabled = true,
                administrator = true, tunnelIdentity = "t1", protection = active
            )
        )
        val scene = expertScene(820, 620, 1.25f) { DesktopExpert(state, { commands.add(it) }) }
        try {
            render(scene)
            pressTag(scene, "expert_tools_open")
            pressTag(scene, "expert_protection_open")
            pressTag(scene, "guard_inspect")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Снять защиту")
            screenshot(scene, "windows-expert-guard-active")
            pressTag(scene, "guard_restore")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("соединения через его туннель прервутся") }).isTrue()
            screenshot(scene, "windows-expert-guard-stop")
            pressTag(scene, "expert_cancel")
            pressTag(scene, "guard_restore")
            state = state.copy(tunnelIdentity = "t2")
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_confirm" }).isFalse()
            pressTag(scene, "guard_restore")
            state = state.copy(protection = active.copy(checkedAt = "09:22:11"))
            render(scene)
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard, ExpertIntent.DisableSystemGuard).inOrder()
            state = state.copy(
                phase = ExpertPhase.STOPPED, desiredEnabled = false, tunnelIdentity = null,
                protection = ExpertProtection(observed = ProtectionState.OFF)
            )
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "guard_restore" }).isFalse()
            pressTag(scene, "guard_enable")
            screenshot(scene, "windows-expert-guard-enable")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("сразу заблокирует") }).isTrue()
            pressTag(scene, "expert_confirm")
            assertThat(commands.last()).isEqualTo(ExpertIntent.EnableSystemGuard)
            state = state.copy(protection = state.protection.copy(changing = true))
            render(scene)
            assertThat(byTag(scene, "guard_enable").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(byTag(scene, "guard_inspect").config.contains(SemanticsProperties.Disabled)).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun protectionCanBeCheckedAndRecoveredEvenIfTheWorkspaceIsUnreadable() {
        val commands = mutableListOf<ExpertIntent>()
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), workspaceReady = false, workspaceError = "Повреждён файл",
                protection = ExpertProtection(requested = true, checkedAt = "11:24:49")
            )
        )
        val scene = expertScene(780, 575, 1.5f) { DesktopExpert(state, { commands.add(it) }) }
        try {
            render(scene)
            pressTag(scene, "guard_without_workspace")
            pressTag(scene, "guard_inspect")
            assertThat(byTag(scene, "guard_restore").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "guard_enable" }).isFalse()
            state = state.copy(administrator = true, protection = state.protection.copy(failure = "Не удалось удалить фильтры"))
            screenshot(scene, "windows-expert-guard-recovery")
            pressTag(scene, "guard_details")
            assertThat(nodes(scene).flatMap(::texts)).contains("Другой VPN и корпоративная сеть")
            screenshot(scene, "windows-expert-guard-limits")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "guard_restore")
            assertThat(nodes(scene).flatMap(::texts)).contains("Вернуть обычный доступ?")
            pressTag(scene, "expert_confirm")
            assertThat(commands).containsExactly(ExpertIntent.InspectSystemGuard, ExpertIntent.RecoverSystemGuard).inOrder()
        } finally {
            scene.close()
        }
    }

    @Test fun exportHistoryAndDraftActionsHaveSeparateScopedConfirmations() {
        DraftCommands().verify()
    }

    @Test fun shortWindowConfirmsTheExactScopeAndCanExcludeTemplatesOrSubscriptionLinks() {
        var contents by mutableStateOf(ArchiveContents(null, 3, 7, 2, 4, rules = 8))
        var options: ArchiveOptions? = null
        var dismissed = false
        val scene = expertScene(720, 320, 1.5f) {
            ArchiveExportDialog(contents, { dismissed = true }) { options = it }
        }
        try {
            render(scene)
            screenshot(scene, "windows-archive-all-short")
            pressTag(scene, "archive_export_choose")
            assertThat(options).isEqualTo(ArchiveOptions(true, true))
            // The chooser consumed this review. A second export starts from a fresh snapshot.
            contents = ArchiveContents(null, 3, 7, 2, 4, rules = 8)
            render(scene)
            pressTag(scene, "archive_export_subscriptions")
            pressTag(scene, "archive_export_templates")
            byTag(scene, "archive_export_detached")
            pressTag(scene, "archive_export_choose")
            assertThat(options).isEqualTo(ArchiveOptions(false, false))
            contents = ArchiveContents(null, 1, 2, 0, null, rules = 8)
            render(scene)
            assertThat(byTag(scene, "archive_export_choose").config.contains(SemanticsProperties.Disabled)).isTrue()
            pressTag(scene, "archive_export_templates")
            assertThat(byTag(scene, "archive_export_choose").config.contains(SemanticsProperties.Disabled)).isFalse()
            contents = ArchiveContents("Редакция", 1, 9, 0, null, rules = 8)
            render(scene)
            screenshot(scene, "windows-archive-folder-short")
            assertThat(texts(byTag(scene, "archive_export_scope")).joinToString()).contains("Редакция")
            pressTag(scene, "archive_export_cancel")
            assertThat(dismissed).isTrue()
        } finally {
            scene.close()
        }
    }
}
