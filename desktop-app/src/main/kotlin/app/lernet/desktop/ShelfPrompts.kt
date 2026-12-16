package app.lernet.desktop

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.type
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.ProfileFacts
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.text.ShelfReadings
import app.lernet.ui.controls.BoostLaunch
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.FolderBench
import app.lernet.ui.controls.FolderBenchState
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderControls
import app.lernet.ui.controls.FolderLibrary
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.ShelfOrder
import app.lernet.ui.controls.SubscriptionActions
import app.lernet.ui.controls.SubscriptionDetails
import kotlinx.coroutines.launch

internal class ShelfPrompts {
    var settingsGroup by mutableStateOf<String?>(null)
    var folderPage by mutableStateOf(FolderPage.CONNECTION)
    val searchFocus = FocusRequester()
    var searchActive by mutableStateOf(false)
    var editProfile by mutableStateOf<StoredProfile?>(null)
    var comparing by mutableStateOf<String?>(null)
    var subscriptionInfo by mutableStateOf<String?>(null)
    var renameGroup by mutableStateOf<StoredGroup?>(null)
    var deleteGroup by mutableStateOf<FolderRemoval?>(null)
    var groupMenu by mutableStateOf<String?>(null)

    fun openFolderSettings(groupId: String, page: FolderPage = FolderPage.CONNECTION) {
        folderPage = page
        settingsGroup = groupId
    }
}

@Composable
internal fun ShelfContent.Dialogs() {
    session.FolderSettings()
    session.FolderMenu()
    session.Compare()
    Subscription()
    session.EditDialogs()
}

@Composable
private fun ShelfSession.FolderSettings() {
    with(prompts) {
        saved.groups.firstOrNull { it.id == settingsGroup }?.let { group ->
            FolderConnectionDialog(
                FolderSource(
                    names.folders.getValue(group.id),
                    members = grouped[group.id].orEmpty().map { it.id to names.profiles.getValue(it.id) },
                    initial = group.connection,
                    autoSwap = group.autoSwap,
                ),
                session = FolderSession(
                    folderId = group.id,
                    boostRuntime = controller.boostRuntime,
                    boostSession = BoostSession(
                        saved.selectedFolderId, controller.state.value.vpnStatus(tunnel),
                        expert = interaction.expertActive, launch = BoostLaunch(tunnel.attemptId),
                        savedExits = rememberSavedExits(saved.profiles)
                    ),
                    readings = { controller.choices.folderReadings() },
                    liveProfileId = controller.liveSession.runningProfileId(),
                ),
                initialPage = folderPage,
                applyNow = { swap, policy ->
                    if (controller.choices.applyFolderConnection(group.id, swap, policy, saved, tunnel)) settingsGroup = null
                },
                chooseFolder = picker?.let { available ->
                    { swap, policy ->
                        if (available.chooseBoost(group.id, swap, policy)) settingsGroup = null
                    }
                },
                close = { settingsGroup = null },
            ) { swap, policy ->
                if (controller.choices.setFolderConnection(group.id, swap, policy, saved)) settingsGroup = null
            }
        }
    }
}

@Composable
private fun ShelfSession.FolderMenu() {
    with(prompts) {
        saved.groups.firstOrNull { it.id == groupMenu }?.let { group ->
            val position = saved.groups.indexOfFirst { it.id == group.id }
            val url = group.subscriptionUrl?.takeIf { SubscriptionFolders.owned(it) }
            val members = grouped[group.id].orEmpty()
            val readings = remember(members, probes) { ShelfReadings.of(members) { probes[it.id].shelfCheck() } }
            FolderBench(
                FolderBenchState(
                    names.folders.getValue(group.id),
                    readings = readings,
                    autoSwap = group.autoSwap,
                    folderId = group.id,
                    members = members.map { it.id },
                    connection = group.connection,
                    session = BoostSession(
                        saved.selectedFolderId, controller.state.value.vpnStatus(tunnel), expert = interaction.expertActive,
                    ),
                    runtime = controller.boostRuntime,
                ),
                controls = FolderControls(
                    close = { groupMenu = null },
                    probe = { controller.probes.check(members.map { it.id }) },
                    settings = { openFolderSettings(group.id) },
                    boost = { openFolderSettings(group.id, FolderPage.BOOST) },
                    swap = { controller.library.setGroupSwap(group.id, it) },
                    rules = { commands.onGroupRoutes(group.id) },
                ),
                library = FolderLibrary(
                    add = if (url == null) ({ commands.onImport(group.id) }) else null,
                    subscription = url?.let { { subscriptionInfo = group.id } },
                    refresh = url?.let { source -> { controller.subscriptions.refresh(source) } },
                    export = { commands.onExportGroup(group) },
                    rename = { renameGroup = group },
                    remove = { deleteGroup = DesktopLibrary.removal(saved, group) },
                ),
                order = ShelfOrder(
                    earlier = saved.groups.getOrNull(position - 1)?.let { previous ->
                        {
                            controller.library.reorderGroup(group.id, previous.id, false)
                            Unit
                        }
                    },
                    later = saved.groups.getOrNull(position + 1)?.let { next ->
                        {
                            controller.library.reorderGroup(group.id, next.id, true)
                            Unit
                        }
                    },
                ),
            )
        }
    }
}

@Composable
private fun ShelfContent.Subscription() {
    with(session) {
        saved.groups.firstOrNull { it.id == prompts.subscriptionInfo }?.let { folder ->
            folder.subscriptionUrl?.let { url ->
                SubscriptionDetails(
                    names.folders.getValue(folder.id),
                    url,
                    saved.profiles.count { it.groupId == folder.id },
                    SubscriptionActions(
                        read = controller.subscriptions::entry,
                        request = controller.subscriptions::refresh,
                        schedule = controller.subscriptions::schedule,
                        waitForConnection = controller.subscriptions::waitForConnection,
                    ),
                    subscriptionNotices,
                ) { prompts.subscriptionInfo = null }
            }
        }
    }
}

@Composable
private fun ShelfSession.Compare() {
    with(prompts) {
        comparing?.let { origin ->
            val slots = remember(saved.profiles, saved.groups) {
                saved.profiles.map { profile ->
                    val outbound = profile.selectedOutbound
                    ComparisonSlot(
                        profile.id, names.profiles.getValue(profile.id),
                        names.owner(profile.id) ?: "Без папки",
                        outbound?.type?.uppercase().orEmpty()
                    ) {
                        ProfileFacts.of(
                            outbound, profile.outbounds.size, profile.modeOverride,
                            profile.dnsPolicy, !profile.dnsJson.isNullOrBlank(), !profile.extensionsJson.isNullOrBlank(),
                            SubscriptionFolders.owned(profile.subscriptionUrl)
                        )
                    }
                }
            }
            CompareProfiles(origin, slots) { comparing = null }
        }
    }
}

@Composable
private fun ShelfSession.EditDialogs() {
    with(prompts) {
        renameGroup?.let { group ->
            NameDialog("Название папки", group.name, { renameGroup = null }) {
                controller.library.renameGroup(group.id, it)
                renameGroup = null
            }
        }
        deleteGroup?.let { target ->
            RemoveLibraryFolder(target, { deleteGroup = null }) {
                controller.library.deleteGroup(target)
                deleteGroup = null
            }
        }
        editProfile?.let { profile -> DesktopProfileEditor(profile, saved, controller) { editProfile = null } }
    }
}
