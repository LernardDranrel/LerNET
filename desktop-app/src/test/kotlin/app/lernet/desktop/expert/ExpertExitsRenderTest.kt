package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.config.model.FolderRemoval
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.FlowInspection
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertExitsRenderTest : ExpertRenderFixture() {
    private inner class LargeLibrary {
        val profiles = (1..600).map { ExpertProfile("p$it", "Кассета $it", "work", "SOCKS") }
        val sleeping = ExpertExit(
            "doze", "Резерв", "Запасной выход", ExitPhase.SLEEPING,
            profileId = "p600", canWake = true, folderId = "work"
        )
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), profiles = profiles, exits = listOf(sleeping),
                folders = listOf(ExpertFolder("work", "Редакция", members = profiles.map { it.id }))
            )
        )
        val sent = mutableListOf<ExpertIntent>()
        val scene = expertScene(760, 920, 1.25f) { ExpertExits(state, sent::add, Modifier.fillMaxSize()) }

        private fun filterAndEdit() {
            render(scene)
            fun hasTag(tag: String) = nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            assertThat(hasTag("expert_exit_profile_p600")).isFalse()
            enterText(scene, "expert_exit_find", "нет такого")
            pressTag(scene, "exit_filter_reset")
            enterText(scene, "expert_exit_find", "600")
            assertThat(hasTag("expert_exit_profile_p600")).isTrue()
            assertThat(hasTag("expert_exit_profile_p1")).isFalse()
            screenshot(scene, "windows-expert-exit-filter")
            pressTag(scene, "expert_sleeping_only")
            click(scene, "Разбудить")
            assertThat(sent).containsExactly(ExpertIntent.WakeExit("doze"))
            sent.clear()
            pressTag(scene, "expert_sleeping_only")
            enterText(scene, "expert_exit_find", "")
            pressTag(scene, "expert_exit_sections")
            click(scene, "Папки · 1")
            pressTag(scene, "expert_folder_settings_work")
            pressTag(scene, "expert_folder_strategy")
            click(scene, "Задержка при выборе")
            pressTag(scene, "expert_folder_preferred_pick")
            enterText(scene, "choice_search", "Кассета 599")
            screenshot(scene, "windows-expert-folder-list")
            pressTag(scene, "choice:599")
            click(scene, "Автоматическая смена")
            pressTag(scene, "route-modal-save")
            val edit = sent.single() as ExpertIntent.EditPolicy
            assertThat(edit.policy.folderPolicies.single().preferredProfileId).isEqualTo("p599")
            assertThat(edit.policy.folderPolicies.single().selection)
                .isEqualTo(FolderSelection.LATENCY_AT_SELECTION)
            state = state.copy(draft = edit.policy, editReceipt = ExpertEditReceipt(requireNotNull(edit.requestId), null))
            render(scene)
            assertThat(hasTag("expert_folder_strategy")).isFalse()
            sent.clear()
            pressTag(scene, "expert_exit_sections")
            click(scene, "Каналы · 0")
            pressTag(scene, "expert_channel_add")
            enterText(scene, "expert_scope_search", "Кассета 600")
            screenshot(scene, "windows-expert-select-channel-owner")
            pressTag(scene, "expert_scope_profile_p600")
            enterText(scene, "expert_channel_name", "Переговоры")
            pressTag(scene, "route-modal-save")
            val append = sent.single() as ExpertIntent.EditPolicy
            val wire = append.policy.channels.single()
            assertThat(wire.owner).isEqualTo(PolicyScope.Profile("p600"))
            assertThat(wire.target).isEqualTo(PolicyTarget.CurrentExit)
            assertThat(wire.name).isEqualTo("Переговоры")
            state = state.copy(draft = append.policy, editReceipt = ExpertEditReceipt(requireNotNull(append.requestId), null))
            screenshot(scene, "windows-expert-channel-catalog")
            pressTag(scene, "expert_channel_row_" + wire.id)
            assertThat(hasTag("expert_channel_delete")).isTrue()
            pressTag(scene, "route-modal-cancel")
            assertThat(sent).hasSize(1)
        }

        fun verify() {
            try {
                filterAndEdit()
            } finally {
                scene.close()
            }
        }
    }

    @Test fun profileLifecycleIsIndependentAndSubscribedRowsOnlyOfferACopy() {
        val own = ExpertProfile("own", "Север")
        val supplied = ExpertProfile("provider", "Из подписки", subscriptionUrl = "https://list.invalid/demo")
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), profiles = listOf(own, supplied)))
        val sent = mutableListOf<ExpertIntent>()
        val copies = mutableListOf<String>()
        val scene = expertScene(714, 828, 1.15f) {
            ExpertExits(
                state,
                sent::add,
                Modifier.fillMaxSize(),
                library = ExpertLibraryActions(
                    onCopyProfile = {
                        copies.add(it)
                        "mine"
                    },
                ),
            )
        }
        try {
            render(scene)
            pressTag(scene, "expert_exit_profile_provider")
            screenshot(scene, "windows-expert-subscribed-profile")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_cold" }).isTrue()
            pressTag(scene, "expert_subscription_copy")
            assertThat(copies).containsExactly("provider")
            state = state.copy(profiles = state.profiles + ExpertProfile("mine", "Из подписки (копия)"))
            render(scene)
            screenshot(scene, "windows-expert-copy-ready")
            pressTag(scene, "library_open_copy")
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_subscription_copy" }).isTrue()
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "expert_exit_profile_own")
            pressTag(scene, "exit_cold")
            pressTag(scene, "exit_idle_60")
            screenshot(scene, "windows-expert-profile-sleep")
            pressTag(scene, "route-modal-save")
            val edit = sent.single() as ExpertIntent.EditPolicy
            assertThat(edit.policy.profilePolicies.single().profileId).isEqualTo(own.id)
            assertThat(edit.policy.profilePolicies.single().lifecycle.idleTimeoutMs).isEqualTo(60_000L)
            assertThat(edit.policy.folderPolicies).isEmpty()
            state = state.copy(draft = edit.policy, editReceipt = ExpertEditReceipt(requireNotNull(edit.requestId), null))
            render(scene)
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_cold" }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun anExitLibraryWithHundredsOfMembersCanFindItsFolderAndCreateAChannelWithoutChangingTheTunnel() {
        LargeLibrary().verify()
    }

    @Test fun subscriptionPolicyNeverDeletesChangedMembershipOrRenamesAnUncommittedName() {
        val address = "https://list.invalid/test"
        val profile = ExpertProfile("member", "Запас", "owned", subscriptionUrl = address)
        val folder = ExpertFolder("owned", "Редакция", address, listOf("member"))
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), profiles = listOf(profile), folders = listOf(folder)))
        val removed = mutableListOf<FolderRemoval>()
        val renamed = mutableListOf<String>()
        val scene = expertScene(690, 790) {
            ExpertExits(
                state,
                { error("Unexpected policy change") },
                Modifier.fillMaxSize(),
                library = ExpertLibraryActions(
                    onRenameFolder = { _, name -> renamed += name },
                    onDeleteFolder = {
                        removed += it
                        "Не удалось удалить подписку"
                    },
                    onRefreshSubscription = { "Обновление не требуется" },
                ),
            )
        }
        try {
            render(scene)
            pressTag(scene, "expert_folder_settings_owned")
            enterText(scene, "expert_subscription_name", " Новая ")
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(renamed).isEmpty()
            click(scene, "Вернуть имя")
            pressTag(scene, "expert_subscription_delete")
            screenshot(scene, "windows-expert-folder-remove")
            state = state.copy(
                profiles = listOf(profile, profile.copy(id = "fresh", name = "Новый")),
                folders = listOf(folder.copy(members = listOf("member", "fresh")))
            )
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Удалить подписку?")
            assertThat(removed).isEmpty()
            pressTag(scene, "expert_subscription_delete")
            pressTag(scene, "library_confirm_delete")
            assertThat(removed.single().profileIds).containsExactly("member", "fresh").inOrder()
            assertThat(nodes(scene).flatMap(::texts)).contains("Не удалось удалить подписку")
            assertThat(renamed).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun aLiveMemberOnlyShowsBranchesAndSettingsForItsPhysicalExit() {
        val folder = PolicyTarget.Folder("group", routeScope = null)
        val channel = PolicyChannel("mail", "Почта", PolicyScope.Device, folder)
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode("one", title = "Через канал", target = PolicyTarget.Channel(channel.id)),
                    PolicyNode("two", title = "В папку", target = folder),
                    PolicyNode("three", title = "Вне папки", target = PolicyTarget.Profile("de")),
                )
            ),
            channels = listOf(channel),
        )
        val via = ExpertExit(
            "primary", "Берлин", "Почта · База", ExitPhase.READY, profileId = "de",
            folderId = "group", channelId = channel.id, canSleep = true
        )
        val member = via.copy(id = "member", targetDescription = "База", channelId = null, chosen = true)
        val standalone = via.copy(id = "alone", targetDescription = "Отдельный конфиг", channelId = null, folderId = null)
        var state by mutableStateOf(
            ExpertUiState(
                policy, applied = policy,
                profiles = listOf(ExpertProfile("de", "Берлин", folderId = "group")),
                folders = listOf(ExpertFolder("group", "База", members = listOf("de"))),
                exits = listOf(via, member, standalone)
            )
        )
        val intents = mutableListOf<ExpertIntent>()
        val scene = expertScene(940, 1150) { ExpertExits(state, intents::add, Modifier.fillMaxSize()) }
        fun visible() = nodes(scene).flatMap(::texts)
        fun branches(title: String) {
            assertThat(visible().filter { it in setOf("Через канал", "В папку", "Вне папки") }.distinct()).containsExactly(title)
        }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            branches("Через канал")
            click(scene, "Настроить холодный старт и сон канала")
            byTag(scene, "expert_channel_name")
            pressTag(scene, "route-modal-cancel")
            state = state.copy(draft = policy.copy(channels = emptyList()))
            render(scene)
            assertThat(visible().none { it.startsWith("Настроить холодный старт") }).isTrue()
            assertThat(visible().joinToString()).contains("Канала уже нет в черновике")
            pressTag(scene, "route-modal-save")
            state = state.copy(draft = policy)
            render(scene)
            pressTag(scene, "expert_live_member")
            branches("В папку")
            screenshot(scene, "windows-expert-folder-physical")
            click(scene, "Настроить холодный старт папки")
            assertThat(visible()).contains("Политика папки")
            pressTag(scene, "route-modal-cancel")
            state = state.copy(folders = emptyList())
            render(scene)
            assertThat(visible().none { it.startsWith("Настроить холодный старт") }).isTrue()
            assertThat(visible().joinToString()).contains("Папки уже нет в библиотеке")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "expert_live_alone")
            branches("Вне папки")
            click(scene, "Настроить холодный старт конфига")
            byTag(scene, "exit_cold")
            pressTag(scene, "route-modal-cancel")
            state = state.copy(profiles = emptyList())
            render(scene)
            assertThat(visible().none { it.startsWith("Настроить холодный старт") }).isTrue()
            assertThat(visible().joinToString()).contains("Конфига уже нет в библиотеке")
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun liveSleepWakeAndRecoveryBelongToOneInstanceAndRespectPendingWork() {
        val ready = ExpertExit(
            "primary", "Берлин", "База", ExitPhase.READY, profileId = "de",
            folderId = "group", canSleep = true
        )
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), exits = listOf(ready),
                profiles = listOf(ExpertProfile("de", "Берлин", folderId = "group")),
                folders = listOf(ExpertFolder("group", "База"))
            )
        )
        val intents = mutableListOf<ExpertIntent>()
        val scene = expertScene(680, 865, 1.15f) { ExpertExits(state, intents::add, Modifier.fillMaxSize()) }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            pressTag(scene, "exit_sleep")
            assertThat(intents).containsExactly(ExpertIntent.SleepExit(ready.id))
            val sleeping = ready.copy(phase = ExitPhase.SLEEPING, canSleep = false, canWake = true)
            state = state.copy(exits = listOf(sleeping), busy = true)
            render(scene)
            assertThat(byTag(scene, "exit_wake").config.contains(SemanticsProperties.Disabled)).isTrue()
            state = state.copy(busy = false)
            render(scene)
            pressTag(scene, "exit_wake")
            state = state.copy(exits = listOf(sleeping.copy(phase = ExitPhase.DEGRADED)))
            render(scene)
            assertThat(texts(byTag(scene, "exit_wake"))).contains("Восстановить выход")
            pressTag(scene, "exit_wake")
            assertThat(intents).containsExactly(
                ExpertIntent.SleepExit(ready.id), ExpertIntent.WakeExit(ready.id),
                ExpertIntent.WakeExit(ready.id)
            ).inOrder()
            state = state.copy(exits = listOf(sleeping.copy(id = "different")))
            render(scene)
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_wake" }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun anExitShowsOnlyItsOwnHistoryAndSendsPayloadFreeExamplesToTheMap() {
        val exit = ExpertExit("primary", "Редакция", "База", ExitPhase.READY, profileId = "p", activeFlows = 1)
        val flow = ExpertConnection(
            "5", "Телефон", "work.example", "tcp", "По правилу", "",
            exitId = "primary", destinationPort = 443, active = true, startedAtMs = 5000,
            inspection = FlowInspection("YQ==", payloadAvailable = true)
        )
        val other = flow.copy(id = "6", exitId = "secondary", destination = "other.example")
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), profiles = listOf(ExpertProfile("p", "Офис")),
                exits = listOf(exit), connections = listOf(flow, other)
            )
        )
        var selected: ExpertConnection? = null
        val scene = expertScene(790, 820) {
            ExpertExits(
                state,
                { error("Unexpected action: $it") },
                Modifier.fillMaxSize(),
                navigation = ExitNavigation(
                    onSimulate = { row, recorded ->
                        check(recorded)
                        selected = row
                    },
                ),
            )
        }
        try {
            render(scene)
            pressTag(scene, "expert_live_primary")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_sleep" }).isFalse()
            screenshot(scene, "windows-expert-live-exit")
            pressTag(scene, "exit_history")
            assertThat(texts(byTag(scene, "flow_history_item_0"))).contains("work.example:443")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("other.example:443")
            state = state.copy(historyChange = 1, connections = listOf(flow))
            render(scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_history_list" }).isFalse()
            pressTag(scene, "exit_history")
            pressTag(scene, "flow_history_item_0")
            click(scene, "Показать путь")
            assertThat(selected).isEqualTo(flow.copy(inspection = null))
        } finally {
            scene.close()
        }
    }
}
