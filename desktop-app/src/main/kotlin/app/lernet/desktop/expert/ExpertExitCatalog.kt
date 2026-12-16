package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.ExitPhase
import app.lernet.routing.policy.PolicyChannel
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSearch

internal enum class ExitSection(val label: String) {
    ALL("Все разделы"),
    PROFILES("Конфиги"),
    FOLDERS("Папки"),
    CHANNELS("Каналы"),
    LIVE("Выходы сейчас"),
    EXTERNAL("Внешние"),
}

/** Match display values only. No raw JSON, subscription URL, proxy username or secret is indexed. */
internal class ExpertExitCatalog(state: ExpertUiState, val section: ExitSection, query: String, sleepingOnly: Boolean) {
    private val needle = query.trim()
    private fun matches(vararg strings: String?) =
        needle.isEmpty() || strings.any { it?.contains(needle, ignoreCase = true) == true }

    val foldersById = state.folders.associateBy { it.id }
    val memberCounts = state.profiles.groupingBy { it.folderId }.eachCount()
    val byProfile = state.exits.groupBy { it.profileId }
    val policies = state.draft.folderPolicies.associateBy { it.folderId }
    val activeMembers = state.exits.filter { it.chosen && it.channelId == null }
        .groupBy { it.folderId }.mapValues { it.value.singleOrNull() }
    val showLibrary = !sleepingOnly && (section == ExitSection.ALL || section == ExitSection.PROFILES)
    val showRuntime = section == ExitSection.ALL || section == ExitSection.LIVE
    val showChannels = !sleepingOnly && (section == ExitSection.ALL || section == ExitSection.CHANNELS)
    val search = needle.isNotEmpty()
    val profiles: List<ExpertProfile>
    val folders: List<ExpertFolder>
    val channels: List<PolicyChannel>
    val live: List<ExpertExit>
    val external: Set<String>
    val empty: Boolean get() = profiles.isEmpty() && folders.isEmpty() && channels.isEmpty() && live.isEmpty() && external.isEmpty()
    val sizes = linkedMapOf<ExitSection, Int>()

    init {
        val matchedProfiles = state.profiles.filter {
            matches(it.name, it.protocol, foldersById[it.folderId]?.name, it.interfaceBinding?.name)
        }
        val candidates = matchedProfiles.mapTo(hashSetOf()) { it.id }
        val channelNames = state.draft.channels.associate { it.id to it.name }
        val externalIds = state.externalProfiles.mapTo(hashSetOf()) { it.id }
        for (profile in state.profiles) if (profile.interfaceBinding != null) externalIds += profile.id
        sizes[ExitSection.PROFILES] = state.profiles.size
        sizes[ExitSection.FOLDERS] = state.folders.size
        sizes[ExitSection.CHANNELS] = state.draft.channels.size
        sizes[ExitSection.LIVE] = state.exits.size
        sizes[ExitSection.EXTERNAL] = externalIds.size
        profiles = if (showLibrary) matchedProfiles else emptyList()
        folders = if (!sleepingOnly && (section == ExitSection.ALL || section == ExitSection.FOLDERS)) {
            state.folders.filter { matches(it.name) }
        } else {
            emptyList()
        }
        channels = if (showChannels) {
            state.draft.channels.filter {
                !search || matches(it.name, ExpertPolicyEditing.scopeName(it.owner, state))
            }
        } else {
            emptyList()
        }
        live = if (showRuntime) {
            state.exits.filter {
                (!sleepingOnly || it.phase == ExitPhase.SLEEPING) &&
                    (
                        !search || it.profileId in candidates ||
                            matches(
                                it.name, it.targetDescription, foldersById[it.folderId]?.name, channelNames[it.channelId],
                                exitDisplayName(it, state)
                            )
                        )
            }
        } else {
            emptyList()
        }
        external = if (!sleepingOnly && (section == ExitSection.ALL || section == ExitSection.EXTERNAL)) {
            buildSet {
                for (id in externalIds) if (id in candidates) add(id)
                for (profile in state.externalProfiles) {
                    if (matches(profile.request.name, profile.request.binding?.name)) add(profile.id)
                }
            }
        } else {
            emptySet()
        }
    }
}

@Composable
internal fun ExitFilters(catalog: ExpertExitCatalog, query: String, search: (String) -> Unit, select: (ExitSection) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val sectionWidth = minOf(maxWidth * .42f, 190.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentSearch(
                query,
                search,
                "Название или протокол",
                Modifier.weight(1f),
                inputModifier = Modifier.testTag("expert_exit_find")
            )
            Box(Modifier.width(sectionWidth)) {
                InstrumentKey({ menu = true }, Modifier.fillMaxWidth().testTag("expert_exit_sections")) {
                    Text(catalog.section.label + " ▾")
                }
                InstrumentMenu(menu, { menu = false }) {
                    ExitSection.entries.forEach { option ->
                        val count = catalog.sizes[option]
                        if (count != 0 || option == ExitSection.CHANNELS || option == catalog.section) {
                            InstrumentMenuItem(
                                text = { Text(option.label + (count?.let { " · $it" } ?: "")) },
                                trailingIcon = { if (option == catalog.section) Text("✓") },
                                onClick = {
                                    menu = false
                                    select(option)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
