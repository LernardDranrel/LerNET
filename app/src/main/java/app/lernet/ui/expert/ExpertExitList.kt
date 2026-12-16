package app.lernet.ui.expert

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.normalized
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.TabLayout
import app.lernet.ui.controls.TabOptions

private const val CONFIGS = 0
private const val ROWS_PER_PLATE = 6

private data class ExitSection(val folder: TransferGroup?, val members: List<TransferProfile>, val page: Int)

/** Preserve folder order and membership when searching. No library or policy objects are modified. */
private fun sections(bundle: TransferBundle, query: String, sleeping: Set<String>?): List<ExitSection> {
    val byId = bundle.profiles.associateBy { it.id }
    val grouped = hashSetOf<String>()
    val needle = query.trim()
    val pages = ArrayList<ExitSection>()
    fun add(folder: TransferGroup?, profiles: List<TransferProfile>) {
        val all = needle.isEmpty() || folder?.name?.contains(needle, ignoreCase = true) == true
        val rows = profiles.filter {
            (sleeping == null || it.id in sleeping) && (all || it.name.contains(needle, ignoreCase = true))
        }
        if (rows.isEmpty() && folder != null && sleeping == null && all) pages += ExitSection(folder, rows, 0)
        rows.chunked(ROWS_PER_PLATE).forEachIndexed { index, part -> pages += ExitSection(folder, part, index) }
    }
    bundle.groups.forEach { folder ->
        grouped.addAll(folder.profileIds)
        add(folder, folder.profileIds.mapNotNull(byId::get))
    }
    add(null, bundle.profiles.filterNot { it.id in grouped })
    return pages
}

/** One scroll owner for both segments. The editor and its work outlive recycled list items. */
@Composable
internal fun ExpertExitList(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    onIntent: (ExpertIntent) -> Unit,
    unsupportedProfiles: Set<String>,
    actions: ExpertExitActions,
    warning: @Composable () -> Unit,
) {
    val filters = ExitFilters(
        rememberSaveable { mutableIntStateOf(CONFIGS) },
        rememberSaveable { mutableStateOf(false) },
        rememberSaveable { mutableStateOf("") },
        rememberSaveable { mutableStateOf("") },
    )
    val configs = filters.configs
    val sleepingOnly = filters.sleepingOnly
    val profileQuery = filters.profileQuery
    val channelQuery = filters.channelQuery
    val policy = runtime.draft
    val query = if (configs) profileQuery else channelQuery
    val showSearch = filters.showSearch(bundle, runtime)
    val sleeping = if (!configs || !sleepingOnly) {
        null
    } else {
        remember(runtime.exits) {
            runtime.exits.filter { it.phase == ExitPhase.SLEEPING }.mapTo(hashSetOf()) { it.key.profileId }
        }
    }
    val pages = remember(bundle.groups, bundle.profiles, profileQuery, sleeping) { sections(bundle, profileQuery, sleeping) }
    // A profile may belong to a folder, a direct route and several channels.
    val byProfile = remember(runtime.exits, sleepingOnly) {
        runtime.exits.filter { !sleepingOnly || it.phase == ExitPhase.SLEEPING }.groupBy { it.key.profileId }
    }
    val settings = remember(policy.folderPolicies) { policy.folderPolicies.associateBy { it.folderId } }
    val channels = remember(policy.channels, channelQuery) {
        policy.channels.filter { it.name.contains(channelQuery.trim(), ignoreCase = true) }
    }
    val list = key(filters.segment, query, configs && sleepingOnly) { rememberLazyListState() }
    LazyColumn(
        Modifier.fillMaxSize().testTag(if (configs) "expert_exits_configs" else "expert_exits_channels"),
        state = list, contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item("header") {
            val empty = if (configs) pages.isEmpty() else channels.isEmpty()
            ExitListHeader(runtime, bundle, filters, actions, empty, onIntent, warning)
        }
        if (configs) {
            itemsIndexed(pages, key = { _, section ->
                (section.folder?.let { "folder:" + it.id } ?: "ungrouped") + ":" + section.page
            }) { _, section ->
                ConfigPage(section, runtime, actions, settings, byProfile, unsupportedProfiles, onIntent)
            }
            if (!showSearch && actions.onOpenExternal != null) item("external") { AddExternal(actions.onOpenExternal) }
        } else {
            itemsIndexed(channels, key = { _, channel -> "channel:" + channel.id }) { _, channel ->
                ChannelRow(channel, runtime, bundle, actions)
            }
            if (!showSearch) item("new-channel") { AddChannel(actions.onAddChannel) }
        }
    }
}

private class ExitFilters(
    segmentState: MutableIntState,
    sleep: MutableState<Boolean>,
    profiles: MutableState<String>,
    channels: MutableState<String>,
) {
    var segment by segmentState
    var sleepingOnly by sleep
    var profileQuery by profiles
    var channelQuery by channels
    val configs get() = segment == CONFIGS
    val query get() = if (configs) profileQuery else channelQuery

    fun showSearch(bundle: TransferBundle, runtime: ExpertRuntimeState): Boolean {
        val count = if (configs) bundle.profiles.size + bundle.groups.size else runtime.draft.channels.size
        return query.isNotEmpty() || count > 12
    }
}

@Composable
private fun ExitListHeader(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    filters: ExitFilters,
    actions: ExpertExitActions,
    empty: Boolean,
    onIntent: (ExpertIntent) -> Unit,
    warning: @Composable () -> Unit,
) {
    val profileCount = bundle.profiles.size
    val showSearch = filters.showSearch(bundle, runtime)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        warning()
        if (profileCount == 0 && filters.configs) {
            EmptySignalPanel(
                stringResource(R.string.expert_exits_empty_title),
                stringResource(R.string.expert_exits_empty_body), Modifier.testTag("expert_exits_empty"),
                action = "Открыть библиотеку", onAction = actions.openLibrary, media = true
            )
        }
        ExpertDraftActions(runtime, onIntent, bundle)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LerSegmented(
                listOf(stringResource(R.string.expert_configs_heading), stringResource(R.string.expert_channels_heading)),
                filters.segment, { filters.segment = it }, Modifier.widthIn(max = 300.dp).fillMaxWidth().testTag("expert_exits_segments")
            )
        }
        if (showSearch) {
            InstrumentSearch(
                filters.query, { if (filters.configs) filters.profileQuery = it else filters.channelQuery = it },
                if (filters.configs) "Конфиг или папка" else "Найти канал", Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("expert_exit_find")
            )
        }
        if (filters.configs) {
            ConfigFilters(runtime, filters, actions, profileCount, empty, showSearch)
        } else {
            if (showSearch) AddChannel(actions.onAddChannel)
            if (empty) {
                if (filters.query.isNotBlank()) Text("Нет каналов с таким названием") else ExpertHint(R.string.expert_channels_empty)
            }
        }
    }
}

@Composable
private fun ConfigFilters(
    runtime: ExpertRuntimeState,
    filters: ExitFilters,
    actions: ExpertExitActions,
    profileCount: Int,
    empty: Boolean,
    showSearch: Boolean,
) {
    if (profileCount > 0 && !empty) ExpertHint(R.string.expert_configs_hint)
    if (runtime.exits.isNotEmpty() || filters.sleepingOnly) {
        InstrumentChoice(
            filters.sleepingOnly, { filters.sleepingOnly = !filters.sleepingOnly },
            { Text(stringResource(R.string.expert_sleeping_only)) }, Modifier.testTag("expert_sleeping_only")
        )
    }
    if (showSearch && actions.onOpenExternal != null) AddExternal(actions.onOpenExternal)
    if (empty) {
        when {
            filters.query.isNotBlank() -> Text("Нет конфигов или папок с таким названием")
            filters.sleepingOnly -> ExpertHint(R.string.expert_sleeping_none)
        }
    }
}

@Composable
private fun ConfigPage(
    section: ExitSection,
    runtime: ExpertRuntimeState,
    actions: ExpertExitActions,
    settings: Map<String, FolderPolicy>,
    byProfile: Map<String, List<ExpertExitState>>,
    unsupportedProfiles: Set<String>,
    onIntent: (ExpertIntent) -> Unit,
) {
    val policy = runtime.draft
    val folder = section.folder
    val id = folder?.id
    val first = section.page == 0
    val plate = if (first) Modifier.testTag(if (id != null) "expert_folder_$id" else "expert_folder_ungrouped") else Modifier
    PanelCard(plate) {
        if (folder != null && first) {
            val state = settings[folder.id] ?: FolderPolicy(folder.id)
            FolderHead(folder, state.selection.normalized(), { actions.onFolderSettings(folder.id) }) { mode ->
                onIntent(
                    ExpertIntent.EditChecked(
                        policy,
                        policy.copy(
                            folderPolicies =
                            policy.folderPolicies.filterNot { it.folderId == folder.id } + state.copy(selection = mode)
                        )
                    )
                )
            }
        } else {
            Text(
                folder?.name ?: stringResource(R.string.expert_folder_ungrouped),
                style = if (first) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val current = id?.let { runtime.evidence.member(it)?.profileId }
        if (section.members.isEmpty()) ExpertHint(R.string.expert_exit_card_idle)
        Column {
            section.members.forEachIndexed { index, profile ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                ProfileRow(profile, profile.id in unsupportedProfiles, profile.id == current, byProfile[profile.id].orEmpty(), id, actions)
            }
        }
    }
}

@Composable
private fun ProfileRow(
    profile: TransferProfile,
    windowsOnly: Boolean,
    selected: Boolean,
    contexts: List<ExpertExitState>,
    id: String?,
    actions: ExpertExitActions,
) {
    val shown = contexts.singleOrNull { it.key.channelId == null && it.key.folderId == id }
        ?: contexts.singleOrNull()
    ExitRow(
        "expert_config_row_" + profile.id, shown,
        { actions.onProfileTap(profile) }
    ) {
        Text(
            profile.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2,
            overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (windowsOnly) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
        if (selected) {
            Text(
                stringResource(R.string.expert_exit_choice),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary
            )
        }
        if (contexts.size > 1) {
            Text(
                "Выходы · " + contexts.size,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (windowsOnly) {
            Text(
                stringResource(R.string.expert_external_corporate_unavailable),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ChannelRow(channel: PolicyChannel, runtime: ExpertRuntimeState, bundle: TransferBundle, actions: ExpertExitActions) {
    val policy = runtime.draft
    val exit = runtime.exits.singleOrNull { exit ->
        exit.key.channelId == channel.id &&
            (exit.key.folderId == null || runtime.evidence.selected(exit.key)) &&
            runtime.appliedPolicy?.channels?.any { it.id == channel.id && it.target == channel.target } == true
    }
    PanelCard {
        ExitRow("expert_channel_row_" + channel.id, exit, { actions.onEditChannel(channel) }) {
            Text(channel.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                scopeTitle(channel.owner, bundle) + " · " + targetTitle(channel.target, bundle, policy),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (exit != null) {
            InstrumentAuxKey(
                { actions.onExit(exit) },
                Modifier.fillMaxWidth().testTag("expert_channel_details_" + channel.id)
            ) {
                Text(stringResource(R.string.expert_live_exit_details))
            }
        }
    }
}

@Composable
private fun AddExternal(onClick: () -> Unit) {
    InstrumentAuxKey(onClick, Modifier.fillMaxWidth().testTag("expert_external_advanced")) {
        Text(stringResource(R.string.expert_external_advanced))
    }
}

@Composable
private fun AddChannel(onClick: () -> Unit) {
    InstrumentCommand(onClick, Modifier.fillMaxWidth().testTag("expert_channel_add")) {
        Text(stringResource(R.string.expert_channel_add))
    }
}

@Composable
private fun FolderHead(folder: TransferGroup, current: FolderSelection, onSettings: () -> Unit, onSelect: (FolderSelection) -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("expert_folder_header_" + folder.id),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (SubscriptionFolders.owned(folder.subscriptionUrl)) {
            Icon(
                Icons.Outlined.Public,
                contentDescription = stringResource(R.string.expert_subscription_folder), tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp).testTag("expert_subscription_icon_" + folder.id)
            )
        }
        Text(
            folder.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis
        )
        InstrumentIconKey(onSettings, Modifier.testTag("expert_folder_settings_" + folder.id)) {
            Icon(
                Icons.Outlined.Settings, contentDescription = stringResource(R.string.expert_folder_settings),
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)
            )
        }
    }
    val modes = listOf(FolderSelection.PREFERRED, FolderSelection.STABLE, FolderSelection.LATENCY_AT_SELECTION)
    val labels = listOf(
        stringResource(R.string.expert_folder_strategy_preferred), stringResource(R.string.expert_folder_strategy_stable),
        stringResource(R.string.expert_folder_latency)
    )
    val keys = listOf("preferred", "stable", "latency")
    InstrumentTabs(
        modes,
        current,
        title = { labels[modes.indexOf(it)] },
        onSelect = onSelect,
        options = TabOptions(tag = { "expert_folder_chip_" + keys[modes.indexOf(it)] + "_" + folder.id }),
        layout = TabLayout(minKeyHeight = 44.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExitRow(tag: String, exit: ExpertExitState?, onClick: () -> Unit, name: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 7.dp)
    ) {
        val readings: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(exitShortStatus(exit), style = MaterialTheme.typography.labelMedium, color = exitStatusColor(exit))
                Text(
                    exit?.latencyMs?.let { stringResource(R.string.expert_latency_ms, it) }
                        ?: stringResource(R.string.expert_exit_ping_none),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(R.string.expert_exit_requests_short, exit?.activeFlows ?: 0),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (maxWidth < 346.dp * LocalDensity.current.fontScale) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(content = name)
                readings()
            }
        } else {
            val limit = maxWidth * .55f
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), content = name)
                Box(Modifier.widthIn(max = limit)) { readings() }
            }
        }
    }
}

@Composable
private fun exitShortStatus(exit: ExpertExitState?): String = when (exit?.phase) {
    null -> stringResource(R.string.expert_exit_card_idle)
    ExitPhase.SLEEPING -> stringResource(R.string.expert_exit_sleeping)
    ExitPhase.STARTING -> stringResource(R.string.expert_exit_starting_short)
    ExitPhase.READY -> stringResource(R.string.expert_exit_ready_short)
    ExitPhase.DEGRADED -> stringResource(R.string.expert_exit_degraded_short)
    ExitPhase.FAILED -> stringResource(R.string.expert_exit_failed)
    ExitPhase.DRAINING -> stringResource(R.string.expert_exit_draining_short)
}

@Composable
private fun exitStatusColor(exit: ExpertExitState?) = when (exit?.phase) {
    ExitPhase.READY -> MaterialTheme.colorScheme.primary
    ExitPhase.DEGRADED -> MaterialTheme.colorScheme.tertiary
    ExitPhase.FAILED -> MaterialTheme.colorScheme.error
    ExitPhase.SLEEPING, ExitPhase.DRAINING, ExitPhase.STARTING -> MaterialTheme.colorScheme.onSurfaceVariant
    null -> MaterialTheme.colorScheme.onSurfaceVariant
}
