package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.FolderRemoval
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.routing.policy.normalized
import app.lernet.ui.controls.DialogList
import app.lernet.ui.controls.ExitHistoryButton
import app.lernet.ui.controls.ExitTimingEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.LibraryCopyStrip
import app.lernet.ui.controls.PolicyChannelInputs
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.PolicyScopePicker
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.RemovePolicyChannel
import app.lernet.ui.controls.rememberExitTiming
import app.lernet.ui.controls.rememberExpertDismiss
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ExpertExits(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    onIntent: (ExpertIntent) -> Unit,
    onSaveExternal: (suspend (ExternalExitRequest, TransferProfile?) -> String?)? = null,
    onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)? = null,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    onCopyProfile: (suspend (String) -> String)? = null,
    onRenameFolder: (suspend (String, String) -> Unit)? = null,
    onDeleteFolder: (suspend (FolderRemoval) -> String?)? = null,
    onRefreshSubscription: (suspend (String) -> String)? = null,
    openLibrary: (() -> Unit)? = null,
    onSimulate: ((ExpertConnectionObservation, Boolean) -> Unit)? = null,
    warning: @Composable () -> Unit = {},
) {
    val jobs = rememberCoroutineScope()
    var editingChannel by formMemory.rememberField<PolicyChannel?> { null }
    var chooseOwner by remember { mutableStateOf(false) }
    var lifecycleOwner by formMemory.rememberField<PolicyScope?> { null }
    var externalEditor by formMemory.rememberField { false }
    var externalProfile by formMemory.rememberField<TransferProfile?> { null }
    var externalDetails by remember { mutableStateOf<TransferProfile?>(null) }
    var liveDetails by remember(runtime.tun) { mutableStateOf<ExpertExitState?>(null) }
    var folderSettingsId by rememberSaveable { mutableStateOf<String?>(null) }
    var profileDetails by rememberSaveable { mutableStateOf<String?>(null) }
    var copiedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingLibrary by remember { mutableStateOf(false) }
    fun writeLibrary(onFailure: () -> Unit, operation: suspend () -> Unit) {
        if (editingLibrary) return
        editingLibrary = true
        jobs.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFailure()
            } finally {
                editingLibrary = false
            }
        }
    }
    val unsupportedProfiles = remember(bundle.profiles) {
        bundle.profiles.filter {
            runCatching { ExternalExitProfiles.platformRequirement(it) == RoutePlatform.WINDOWS }
                .getOrDefault(false)
        }.mapTo(HashSet()) { it.id }
    }
    val policy = runtime.draft
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            ExpertExitList(
                runtime, bundle, onIntent, unsupportedProfiles, { folderSettingsId = it }, { profileDetails = it.id },
                { editingChannel = it }, { chooseOwner = true },
                if (onSaveExternal == null) {
                    null
                } else {
                    (
                        {
                            externalProfile = null
                            formMemory.passwords.clear()
                            externalEditor = true
                        }
                        )
                },
                openLibrary, { liveDetails = it }, warning
            )
        }
        copiedId?.let { id ->
            val copy = bundle.profiles.singleOrNull { it.id == id && it.subscriptionUrl.isNullOrBlank() }
            LibraryCopyStrip(id, copy?.name, consume = { expected ->
                if (copiedId == expected) {
                    copiedId = null
                    true
                } else {
                    false
                }
            }, open = { profileDetails = it })
        }
    }

    folderSettingsId?.let { folderId ->
        val folder = bundle.groups.firstOrNull { it.id == folderId }
        if (folder == null) {
            folderSettingsId = null
        } else {
            val settings = policy.folderPolicies.firstOrNull { it.folderId == folder.id } ?: FolderPolicy(folder.id)
            val subscription = SubscriptionFolders.owned(folder.subscriptionUrl)
            var draftName by formMemory.rememberField(folder.id, folder.name) { folder.name }
            var preferredOpen by rememberSaveable(folder.id) { mutableStateOf(false) }
            var confirmDelete by remember(folder.id) { mutableStateOf<FolderRemoval?>(null) }
            var refreshMessage by remember(folder.id) { mutableStateOf<String?>(null) }
            var saving by remember(folder.id) { mutableStateOf(false) }
            var draftError by remember(folder.id) { mutableStateOf<String?>(null) }
            val close = rememberExpertDismiss(subscription && draftName != folder.name, saving || editingLibrary) {
                folderSettingsId = null
            }
            fun update(next: FolderPolicy) {
                if (saving || editingLibrary || next == settings) return
                val changed = PolicyEditing.putFolder(policy, next)
                if (onSaveDraft == null) {
                    onIntent(ExpertIntent.EditChecked(policy, changed))
                    return
                }
                saving = true
                jobs.launch {
                    try {
                        draftError = onSaveDraft(policy, changed)
                    } finally {
                        saving = false
                    }
                }
            }
            InstrumentDialog(
                onDismissRequest = close,
                title = { Text(stringResource(R.string.expert_folder_settings)) },
                scroll = rememberScrollState(), viewport = Modifier.heightIn(max = 420.dp),
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(folder.name, style = MaterialTheme.typography.titleSmall)
                        draftError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (subscription) {
                            if (onRenameFolder != null) {
                                InstrumentField(
                                    draftName,
                                    { if (!editingLibrary) draftName = it },
                                    Modifier.fillMaxWidth().testTag("expert_subscription_rename"),
                                    label = { Text(stringResource(R.string.expert_subscription_rename)) },
                                    singleLine = true,
                                )
                                val trimmed = draftName.trim()
                                if (trimmed.isNotEmpty() && trimmed.none(Char::isISOControl) && trimmed != folder.name) {
                                    val rename = onRenameFolder
                                    InstrumentAuxKey(
                                        {
                                            writeLibrary({ refreshMessage = "Не удалось изменить имя. Попробуйте ещё раз." }) {
                                                rename(folder.id, trimmed)
                                                refreshMessage = "Имя сохранено"
                                            }
                                        },
                                        Modifier.testTag("expert_subscription_rename_apply"), enabled = !editingLibrary && !saving,
                                    ) { Text(stringResource(R.string.rename)) }
                                }
                                if (draftName != folder.name) {
                                    InstrumentAuxKey({ draftName = folder.name }, enabled = !editingLibrary) {
                                        Text("Вернуть имя")
                                    }
                                }
                            }
                            val subscriptionUrl = folder.subscriptionUrl
                            if (onRefreshSubscription != null && !subscriptionUrl.isNullOrBlank()) {
                                val refresh = onRefreshSubscription
                                InstrumentKey(
                                    {
                                        refreshMessage = null
                                        writeLibrary({ refreshMessage = "Не удалось обновить список. Повторите попытку." }) {
                                            refreshMessage = refresh(subscriptionUrl)
                                        }
                                    },
                                    Modifier.fillMaxWidth().testTag("expert_subscription_refresh"), enabled = !editingLibrary,
                                ) { Text(if (editingLibrary) "Подождите…" else stringResource(R.string.expert_subscription_refresh)) }
                            }
                            refreshMessage?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (onDeleteFolder != null) {
                                InstrumentAuxKey(
                                    {
                                        confirmDelete = FolderRemoval(
                                            folder.id, folder.name, folder.profileIds, folder.subscriptionUrl
                                        )
                                    },
                                    Modifier.testTag("expert_subscription_delete"), enabled = !editingLibrary,
                                ) {
                                    Text(
                                        stringResource(R.string.expert_subscription_delete),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        Text(
                            stringResource(
                                when (settings.selection.normalized()) {
                                    FolderSelection.PREFERRED -> R.string.expert_folder_preferred_hint
                                    FolderSelection.LATENCY_AT_SELECTION -> R.string.expert_folder_latency_hint
                                    FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY -> R.string.expert_folder_stable_hint
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(stringResource(R.string.expert_folder_preferred), style = MaterialTheme.typography.labelLarge)
                        InstrumentKey(
                            { preferredOpen = true },
                            Modifier.fillMaxWidth().testTag("expert_folder_preferred_pick"), enabled = !saving && !editingLibrary,
                        ) {
                            Text(
                                bundle.profiles.firstOrNull { it.id == settings.preferredProfileId && it.id in folder.profileIds }?.name
                                    ?: stringResource(R.string.expert_folder_preferred_none),
                            )
                        }
                        ExpertCheckRow(R.string.expert_folder_swap, settings.autoSwap, enabled = !saving && !editingLibrary) {
                            update(settings.copy(autoSwap = it))
                        }
                        LifecycleSummary(settings.lifecycle) {
                            if (!saving && !editingLibrary) lifecycleOwner = PolicyScope.Folder(folder.id)
                        }
                        runtime.evidence.member(folder.id)?.let { selected ->
                            Text(
                                stringResource(
                                    R.string.expert_exit_choice_named,
                                    bundle.profiles.firstOrNull { it.id == selected.profileId }?.name
                                        ?: stringResource(R.string.expert_session_profile)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                confirmButton = {
                    InstrumentAuxKey(close, enabled = !saving && !editingLibrary) { Text(stringResource(R.string.expert_node_accept)) }
                },
            )
            val target = confirmDelete
            if (target != null && onDeleteFolder != null) {
                RemoveLibraryFolder(target, { confirmDelete = null }) {
                    confirmDelete = null
                    writeLibrary({ refreshMessage = "Не удалось удалить подписку." }) {
                        refreshMessage = onDeleteFolder(target)
                        if (refreshMessage == null && folderSettingsId == target.id) folderSettingsId = null
                    }
                }
            }
            if (preferredOpen) {
                InstrumentDialog(
                    onDismissRequest = { preferredOpen = false },
                    title = { Text(stringResource(R.string.expert_folder_preferred)) },
                    text = {
                        val members = remember(bundle.profiles, folder.profileIds) {
                            val byId = bundle.profiles.associateBy { it.id }
                            folder.profileIds.mapNotNull(byId::get)
                        }
                        var query by formMemory.rememberField(folder.id) { "" }
                        val matches = remember(members, query) { members.filter { it.name.contains(query.trim(), true) } }
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (members.size > 8 || query.isNotEmpty()) {
                                InstrumentSearch(
                                    query, { query = it }, "Найти конфиг",
                                    Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("expert_preferred_search")
                                )
                            }
                            val state = key(query) { rememberLazyListState() }
                            DialogList(
                                Modifier.fillMaxWidth().heightIn(max = 360.dp), state = state,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                item("automatic") {
                                    InstrumentChoice(
                                        settings.preferredProfileId == null, {
                                            update(settings.copy(preferredProfileId = null))
                                            preferredOpen = false
                                        }, { Text(stringResource(R.string.expert_folder_preferred_none)) },
                                        Modifier.fillMaxWidth().testTag("expert_preferred_auto")
                                    )
                                }
                                items(matches, key = { "config/" + it.id }) { profile ->
                                    InstrumentChoice(settings.preferredProfileId == profile.id, {
                                        update(settings.copy(preferredProfileId = profile.id))
                                        preferredOpen = false
                                    }, { Text(profile.name) }, Modifier.fillMaxWidth().testTag("expert_prefer_" + profile.id))
                                }
                                if (matches.isEmpty()) item { Text(if (query.isBlank()) "В папке пока нет конфигов" else "Совпадений нет") }
                            }
                        }
                    },
                    confirmButton = { InstrumentAuxKey({ preferredOpen = false }) { Text(stringResource(R.string.cancel)) } },
                )
            }
        }
    }

    val profile = profileDetails?.let { id -> bundle.profiles.firstOrNull { it.id == id } }
    if (profileDetails != null && profile == null) SideEffect { profileDetails = null }
    profile?.let {
        var copyError by remember(profile.id) { mutableStateOf(false) }
        val settings = policy.profilePolicies.firstOrNull { it.profileId == profile.id } ?: ProfileExitPolicy(profile.id)
        val external = remember(profile) { ExternalExitProfiles.describe(profile) }
        val windowsOnly = profile.id in unsupportedProfiles
        val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
        val liveExits = runtime.exits.filter { it.key.profileId == profile.id }
        InstrumentDialog(
            onDismissRequest = { profileDetails = null },
            title = { Text(profile.name) },
            scroll = rememberScrollState(), viewport = Modifier.heightIn(max = 440.dp),
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (owned) {
                        Text(
                            stringResource(R.string.expert_subscription_readonly),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (onCopyProfile != null) {
                            val copy = onCopyProfile
                            InstrumentKey(
                                onClick = {
                                    copyError = false
                                    writeLibrary({ copyError = true }) {
                                        copiedId = copy(profile.id)
                                        if (profileDetails == profile.id) profileDetails = null
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("expert_subscription_copy"), enabled = !editingLibrary,
                            ) { Text(stringResource(R.string.expert_subscription_copy)) }
                            if (copyError) {
                                Text(
                                    "Не удалось создать копию. Проверьте конфиг и повторите попытку.",
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    } else {
                        if (external != null || windowsOnly) {
                            if (windowsOnly) {
                                ExpertHint(R.string.expert_external_corporate_unavailable)
                            } else {
                                val described = requireNotNull(external)
                                Text(
                                    stringResource(
                                        if (described.kind == ExternalExitKind.SOCKS5) {
                                            R.string.expert_external_socks
                                        } else {
                                            R.string.expert_external_http
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Text(described.serverAddress, style = MaterialTheme.typography.bodySmall)
                                InstrumentKey(
                                    onClick = {
                                        externalDetails = profile
                                        profileDetails = null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(stringResource(R.string.expert_external_details)) }
                            }
                        }
                        LifecycleSummary(settings.lifecycle) { lifecycleOwner = PolicyScope.Profile(profile.id) }
                    }
                    if (liveExits.isEmpty()) {
                        Text(
                            stringResource(R.string.expert_exit_card_idle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    liveExits.forEach { exit ->
                        if (liveExits.size > 1 || exit.key.channelId != null) {
                            Text(exitTitle(exit.key, bundle, runtime.appliedPolicy), style = MaterialTheme.typography.labelLarge)
                        }
                        ExpertExitStatusLine(exit)
                        InstrumentAuxKey({
                            liveDetails = exit
                            profileDetails = null
                        }, Modifier.testTag("expert_exit_details")) { Text(stringResource(R.string.expert_live_exit_details)) }
                        ExpertExitControls(exit, runtime.phase == ExpertSessionPhase.RUNNING && !runtime.applying, onIntent, windowsOnly)
                    }
                }
            },
            confirmButton = {
                InstrumentAuxKey({ profileDetails = null }) { Text(stringResource(R.string.expert_node_accept)) }
            },
        )
    }

    liveDetails?.let { initial ->
        val current = runtime.exits.firstOrNull { it.key == initial.key }
        val exit = current ?: initial
        InstrumentDialog(
            onDismissRequest = { liveDetails = null },
            title = { Text("Сведения о выходе") },
            scroll = rememberScrollState(), viewport = Modifier.heightIn(max = 440.dp),
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(exitTitle(exit.key, bundle, runtime.appliedPolicy), style = MaterialTheme.typography.titleMedium)
                    if (current == null) ExpertHint(R.string.expert_exit_snapshot_stale)
                    Text(stringResource(exit.phase.titleResource()), style = MaterialTheme.typography.titleSmall)
                    Text(exitIdentity(exit.key), style = MaterialTheme.typography.labelSmall)
                    Text(
                        stringResource(
                            R.string.expert_exit_latency,
                            exit.latencyMs?.let { stringResource(R.string.expert_latency_ms, it) }
                                ?: stringResource(R.string.expert_value_unknown),
                        ),
                    )
                    Text(stringResource(R.string.expert_exit_last_check, observationTimeTitle(exit.lastCheckMs)))
                    Text(stringResource(R.string.expert_observation_connections, exit.activeFlows, exit.pendingFlows))
                    if (exit.drainingFlows > 0) Text(stringResource(R.string.expert_draining_flows, exit.drainingFlows))
                    exit.reason?.let { Text(it) }
                    if (current != null) {
                        ExpertExitControls(
                            current,
                            runtime.phase == ExpertSessionPhase.RUNNING && !runtime.applying,
                            onIntent, current.key.profileId in unsupportedProfiles
                        )
                    }
                    val unknown = stringResource(R.string.expert_unknown_app)
                    val users = runtime.connections.filter { it.exit == exit.key }
                    ExitHistoryButton(
                        users.size, runtime.connectionHistoryTruncated, runtime.historyChange,
                        capture = { users.map { it.historyRow(unknown) } }
                    ) { captured, dismiss ->
                        ConnectionDialog(
                            captured, runtime, bundle, false, dismiss,
                            onSimulate?.let { action ->
                                { selected, historical ->
                                    liveDetails = null
                                    action(selected, historical)
                                }
                            }
                        )
                    }
                }
            },
            confirmButton = {
                InstrumentAuxKey({ liveDetails = null }) { Text(stringResource(R.string.expert_node_accept)) }
            },
        )
    }
    if (externalEditor && onSaveExternal != null) {
        ExpertExternalExitEditor(externalProfile, onDismiss = {
            externalEditor = false
            formMemory.passwords.clear()
            externalProfile = null
        }, onSave = onSaveExternal, formMemory = formMemory)
    }
    externalDetails?.let { profile ->
        val editAction: (() -> Unit)? = if (onSaveExternal == null) {
            null
        } else {
            {
                externalProfile = profile
                formMemory.passwords.clear()
                externalDetails = null
                externalEditor = true
            }
        }
        ExpertExternalExitDetails(
            profile, onDismiss = { externalDetails = null },
            onEdit = editAction,
        )
    }
    lifecycleOwner?.let { owner ->
        val base by formMemory.rememberField(owner) { policy }
        val initial = when (owner) {
            is PolicyScope.Profile -> base.profilePolicies.firstOrNull { it.profileId == owner.id }?.lifecycle
            is PolicyScope.Folder -> base.folderPolicies.firstOrNull { it.folderId == owner.id }?.lifecycle
            PolicyScope.Device -> null
        } ?: ExitLifecyclePolicy()
        val ownerName = when (owner) {
            is PolicyScope.Profile -> bundle.profiles.firstOrNull {
                it.id == owner.id && !SubscriptionFolders.owned(it.subscriptionUrl)
            }?.name
            is PolicyScope.Folder -> bundle.groups.firstOrNull { it.id == owner.id }?.name
            PolicyScope.Device -> null
        }
        val unavailable = if (ownerName != null) {
            null
        } else {
            stringResource(
                if (owner is PolicyScope.Profile) R.string.exit_profile_gone else R.string.exit_folder_gone
            )
        }
        val target = ownerName?.let { name ->
            stringResource(
                if (owner is PolicyScope.Profile) R.string.exit_profile_name else R.string.exit_folder_name, name
            )
        }
        ExpertLifecycleEditor(
            initial, onDismiss = { lifecycleOwner = null },
            target = target, unavailable = unavailable, onCommit = { lifecycle ->
                val updated = when (owner) {
                    is PolicyScope.Profile -> PolicyEditing.putProfile(base, ProfileExitPolicy(owner.id, lifecycle))
                    is PolicyScope.Folder -> {
                        val settings = base.folderPolicies.firstOrNull { it.folderId == owner.id } ?: FolderPolicy(owner.id)
                        PolicyEditing.putFolder(base, settings.copy(lifecycle = lifecycle))
                    }
                    PolicyScope.Device -> base
                }
                if (onSaveDraft == null) "Сохранение недоступно" else onSaveDraft(base, updated)
            }
        )
    }
    if (chooseOwner) {
        val owners = remember(bundle.groups, bundle.profiles, bundle.rules) { PolicyOwners.library(bundle) }
        PolicyScopePicker(stringResource(R.string.expert_choose_scope), owners, null, { chooseOwner = false }) { owner ->
            editingChannel = PolicyChannel(
                UUID.randomUUID().toString(), "", owner,
                if (owner == PolicyScope.Device) PolicyTarget.Block else PolicyTarget.CurrentExit
            )
            chooseOwner = false
        }
    }
    editingChannel?.let { initial ->
        val base by formMemory.rememberField(initial.id) { policy }
        ExpertChannelEditor(initial, base, bundle, formMemory, { editingChannel = null }, policy, onSaveDraft)
    }
}

@Composable
internal fun ExpertChannelEditor(
    initial: PolicyChannel,
    base: NetworkPolicy,
    bundle: TransferBundle,
    formMemory: ExpertFormMemory,
    onDismiss: () -> Unit,
    current: NetworkPolicy = base,
    onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)?,
) {
    var channel by formMemory.rememberField(initial.id) { initial }
    var busy by remember(initial.id) { mutableStateOf(false) }
    var error by remember(initial.id) { mutableStateOf<String?>(null) }
    var deleting by remember(initial.id) { mutableStateOf(false) }
    val commitScope = rememberCoroutineScope()
    val timing = rememberExitTiming(initial.lifecycle, initial.id)
    val existing = base.channels.any { it.id == initial.id }
    val links = remember(current, initial.id) { PolicyChannelLinks(current, initial.id) }
    val removable = !busy &&
        links.inputs.isEmpty() &&
        current.revision == base.revision &&
        current.channels.singleOrNull { it.id == initial.id } == initial
    val owners = remember(bundle.groups, bundle.profiles, bundle.rules) { PolicyOwners.library(bundle) }
    val close = rememberExpertDismiss(channel != initial || timing.modified, busy, onDismiss)
    fun persist(value: PolicyChannel?) {
        if (busy) return
        busy = true
        error = null
        commitScope.launch {
            try {
                val (candidate, problem) = withContext(Dispatchers.Default) {
                    val next = if (value == null) {
                        PolicyEditing.deleteChannel(base, initial.id)
                    } else {
                        PolicyEditing.putChannel(base, value)
                    }
                    val issues = if (value == null) {
                        emptyList()
                    } else {
                        PolicyProgramCompiler.compile(
                            next, PolicyMigration.inventory(bundle), RoutePlatform.ANDROID
                        ).errors
                    }
                    next to issues.firstOrNull()?.message
                }
                error = problem ?: if (onSaveDraft == null) "Сохранение недоступно" else onSaveDraft(base, candidate)
                if (error == null) onDismiss()
            } finally {
                busy = false
            }
        }
    }
    InstrumentDialog(close, title = {
        Text(stringResource(if (existing) R.string.expert_channel_edit else R.string.expert_channel_add))
    }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            error?.let {
                Text(
                    it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.heightIn(max = 94.dp).verticalScroll(rememberScrollState())
                )
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(owners.name(channel.owner), style = MaterialTheme.typography.labelLarge)
                InstrumentField(
                    channel.name, {
                        if (!busy) {
                            channel = channel.copy(name = it)
                            error = null
                        }
                    },
                    label = { Text(stringResource(R.string.expert_channel_name)) },
                    modifier = Modifier.fillMaxWidth().testTag("expert_channel_name"), singleLine = true
                )
                ExpertHint(R.string.expert_channel_hint)
                if (existing) {
                    Text(stringResource(R.string.expert_channel_incoming), style = MaterialTheme.typography.labelLarge)
                    PolicyChannelInputs(links, owners)
                }
                ExpertTargetSelector(channel.target, channel.owner, bundle, base, links.protected, links.rules) {
                    if (!busy) {
                        channel = channel.copy(target = it)
                        error = null
                    }
                }
                ExitTimingEditor(timing, enabled = !busy)
                if (existing && links.inputs.isEmpty()) {
                    InstrumentAuxKey({ deleting = true }, Modifier.testTag("expert_channel_delete"), enabled = removable) {
                        Text(stringResource(R.string.expert_channel_remove), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }, confirmButton = {
        InstrumentCommand(onClick = {
            val life = timing.value() ?: return@InstrumentCommand
            persist(channel.copy(name = channel.name.trim(), lifecycle = life))
        }, modifier = Modifier.testTag("expert_channel_save"), enabled = !busy && channel.name.isNotBlank() && timing.value() != null) {
            Text(stringResource(R.string.expert_node_accept))
        }
    }, dismissButton = {
        InstrumentAuxKey(close, Modifier.testTag("expert_channel_cancel"), enabled = !busy) { Text(stringResource(R.string.cancel)) }
    })
    if (deleting) {
        RemovePolicyChannel(initial.name, { deleting = false }, removable) {
            deleting = false
            if (removable) persist(null)
        }
    }
}

@Composable
private fun ExpertExitStatusLine(exit: ExpertExitState) {
    Text(stringResource(exit.phase.titleResource()), style = MaterialTheme.typography.titleSmall)
    exit.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    Text(
        stringResource(
            R.string.expert_exit_card_latency,
            exit.latencyMs?.let { stringResource(R.string.expert_latency_ms, it) }
                ?: stringResource(R.string.expert_value_unknown),
        ),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        stringResource(R.string.expert_observation_connections, exit.activeFlows, exit.pendingFlows),
        style = MaterialTheme.typography.labelSmall,
    )
    if (exit.drainingFlows > 0) {
        Text(
            stringResource(R.string.expert_draining_flows, exit.drainingFlows),
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun ExpertExitControls(
    exit: ExpertExitState,
    running: Boolean,
    onIntent: (ExpertIntent) -> Unit,
    unsupported: Boolean = false,
) {
    val awake = exit.phase == ExitPhase.READY
    if (unsupported) {
        ExpertHint(R.string.expert_external_corporate_unavailable)
    } else if (exit.phase == ExitPhase.READY && exit.latencyMs == null) {
        ExpertHint(R.string.expert_exit_ready_unverified)
    }
    if (awake && !exit.canSleep) {
        Text(
            "Есть соединения или очередь. После их завершения выход можно усыпить.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    InstrumentKey(
        onClick = {
            onIntent(if (awake) ExpertIntent.SleepExit(exit.key) else ExpertIntent.WakeExit(exit.key))
        }, enabled = running && !unsupported && (exit.canWake || exit.canSleep),
        modifier = Modifier.fillMaxWidth().testTag(if (awake) "exit_sleep" else "exit_wake")
    ) {
        if (exit.phase == ExitPhase.DEGRADED) {
            Text("Восстановить выход")
        } else {
            Text(stringResource(if (awake) R.string.expert_sleep_exit else R.string.expert_wake_exit))
        }
    }
}

@Composable
private fun LifecycleSummary(lifecycle: ExitLifecyclePolicy, onEdit: () -> Unit) {
    Text(
        stringResource(if (lifecycle.coldStart) R.string.expert_cold_start else R.string.expert_lifecycle_warm),
        style = MaterialTheme.typography.bodySmall
    )
    if (lifecycle.coldStart) {
        Text(
            stringResource(R.string.expert_lifecycle_cold, idleDurationTitle(lifecycle.idleTimeoutMs)),
            style = MaterialTheme.typography.bodySmall
        )
    }
    InstrumentKey(onEdit, Modifier.fillMaxWidth().testTag("exit_timing_open")) {
        Text(stringResource(R.string.expert_lifecycle))
    }
}

@Composable
internal fun ExpertLifecycleEditor(
    initial: ExitLifecyclePolicy,
    onDismiss: () -> Unit,
    onCommit: suspend (ExitLifecyclePolicy) -> String?,
    target: String? = null,
    unavailable: String? = null,
) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val commitScope = rememberCoroutineScope()
    val timing = rememberExitTiming(initial)
    val scroll = rememberScrollState()
    val notice = unavailable ?: error
    LaunchedEffect(notice) {
        if (notice != null) scroll.scrollTo(0)
    }
    val close = rememberExpertDismiss(timing.modified, busy, onDismiss)
    InstrumentDialog(
        onDismissRequest = close, title = { Text(stringResource(R.string.expert_lifecycle)) },
        scroll = scroll, viewport = Modifier.heightIn(max = 400.dp),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                target?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                ExitTimingEditor(timing, enabled = !busy && unavailable == null)
                if (target != null) ExpertHint(R.string.expert_lifecycle_priority)
            }
        }, confirmButton = {
            InstrumentCommand(
                onClick = {
                    if (busy || unavailable != null) return@InstrumentCommand
                    val next = timing.value() ?: return@InstrumentCommand
                    busy = true
                    error = null
                    commitScope.launch {
                        try {
                            error = onCommit(next)
                            if (error == null) onDismiss()
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy && unavailable == null && timing.value() != null,
                modifier = Modifier.testTag("exit_timing_save")
            ) { Text(stringResource(R.string.expert_node_accept)) }
        },
        dismissButton = { InstrumentAuxKey(close, enabled = !busy) { Text(stringResource(R.string.cancel)) } }
    )
}
