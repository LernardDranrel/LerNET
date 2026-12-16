package app.lernet.ui.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.LibraryCopyStrip
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.PolicyScopePicker
import java.util.UUID

@Composable
internal fun ExpertExits(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    onIntent: (ExpertIntent) -> Unit,
    edits: ExpertWorkspaceEdits = ExpertWorkspaceEdits(),
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    links: ExpertExitLinks = ExpertExitLinks(),
    warning: @Composable () -> Unit = {},
) {
    val jobs = rememberCoroutineScope()
    val dialogs = ExpertExitDialogs(
        editingChannelState = formMemory.rememberField<PolicyChannel?> { null },
        chooseOwnerState = remember { mutableStateOf(false) },
        lifecycleOwnerState = formMemory.rememberField<PolicyScope?> { null },
        externalEditorState = formMemory.rememberField { false },
        externalProfileState = formMemory.rememberField<TransferProfile?> { null },
        externalDetailsState = remember { mutableStateOf<TransferProfile?>(null) },
        liveDetailsState = remember(runtime.tun) { mutableStateOf<ExpertExitState?>(null) },
        folderSettingsIdState = rememberSaveable { mutableStateOf<String?>(null) },
        profileDetailsState = rememberSaveable { mutableStateOf<String?>(null) },
    )
    val copied = rememberSaveable { mutableStateOf<String?>(null) }
    val writes = remember(jobs, copied) { ExitWrites(jobs, copied) }
    val unsupportedProfiles = remember(bundle.profiles) {
        bundle.profiles.filter {
            runCatching { ExternalExitProfiles.platformRequirement(it) == RoutePlatform.WINDOWS }
                .getOrDefault(false)
        }.mapTo(HashSet()) { it.id }
    }
    val host = ExpertExitHost(runtime, bundle, edits, formMemory, links, onIntent, unsupportedProfiles, dialogs, writes)
    host.ListAndCopy(warning)
    host.FolderEditor()
    host.ProfileDetails()
    host.LiveExit()
    host.ExternalExit()
    host.Lifecycle()
    host.Channel()
}

@Composable
private fun ExpertExitHost.ListAndCopy(warning: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            ExpertExitList(
                runtime,
                bundle,
                onIntent,
                unsupportedProfiles,
                actions = ExpertExitActions(
                    onFolderSettings = { dialogs.folderSettingsId = it },
                    onProfileTap = { dialogs.profileDetails = it.id },
                    onEditChannel = { dialogs.editingChannel = it },
                    onAddChannel = { dialogs.chooseOwner = true },
                    onOpenExternal = if (edits.onSaveExternal == null) {
                        null
                    } else {
                        {
                            dialogs.externalProfile = null
                            formMemory.passwords.clear()
                            dialogs.externalEditor = true
                        }
                    },
                    openLibrary = links.openLibrary,
                    onExit = { dialogs.liveDetails = it },
                ),
                warning = warning,
            )
        }
        writes.copiedId?.let { id ->
            val copy = bundle.profiles.singleOrNull { it.id == id && it.subscriptionUrl.isNullOrBlank() }
            LibraryCopyStrip(id, copy?.name, consume = { expected ->
                if (writes.copiedId == expected) {
                    writes.copiedId = null
                    true
                } else {
                    false
                }
            }, open = { dialogs.profileDetails = it })
        }
    }
}

@Composable
private fun ExpertExitHost.ExternalExit() {
    if (dialogs.externalEditor && edits.onSaveExternal != null) {
        ExpertExternalExitEditor(dialogs.externalProfile, onDismiss = {
            dialogs.externalEditor = false
            formMemory.passwords.clear()
            dialogs.externalProfile = null
        }, onSave = edits.onSaveExternal, formMemory = formMemory)
    }
    dialogs.externalDetails?.let { profile ->
        val editAction: (() -> Unit)? = if (edits.onSaveExternal == null) {
            null
        } else {
            {
                dialogs.externalProfile = profile
                formMemory.passwords.clear()
                dialogs.externalDetails = null
                dialogs.externalEditor = true
            }
        }
        ExpertExternalExitDetails(
            profile, onDismiss = { dialogs.externalDetails = null },
            onEdit = editAction,
        )
    }
}

@Composable
private fun ExpertExitHost.Channel() {
    if (dialogs.chooseOwner) {
        val owners = remember(bundle.groups, bundle.profiles, bundle.rules) { PolicyOwners.library(bundle) }
        PolicyScopePicker(stringResource(R.string.expert_choose_scope), owners, null, { dialogs.chooseOwner = false }) { owner ->
            dialogs.editingChannel = PolicyChannel(
                UUID.randomUUID().toString(), "", owner,
                if (owner == PolicyScope.Device) PolicyTarget.Block else PolicyTarget.CurrentExit
            )
            dialogs.chooseOwner = false
        }
    }
    dialogs.editingChannel?.let { initial ->
        val base by formMemory.rememberField(initial.id) { policy }
        ExpertChannelEditor(initial, base, bundle, formMemory, { dialogs.editingChannel = null }, policy, edits.onSaveDraft)
    }
}
