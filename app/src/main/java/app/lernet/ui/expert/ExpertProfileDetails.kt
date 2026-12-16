package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.ExitHistoryButton
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey

@Composable
internal fun ExpertExitHost.ProfileDetails() {
    val profile = dialogs.profileDetails?.let { id -> bundle.profiles.firstOrNull { it.id == id } }
    if (dialogs.profileDetails != null && profile == null) SideEffect { dialogs.profileDetails = null }
    profile?.let {
        val settings = policy.profilePolicies.firstOrNull { it.profileId == profile.id } ?: ProfileExitPolicy(profile.id)
        val external = remember(profile) { ExternalExitProfiles.describe(profile) }
        val windowsOnly = profile.id in unsupportedProfiles
        val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
        val liveExits = runtime.exits.filter { it.key.profileId == profile.id }
        InstrumentDialog(
            onDismissRequest = { dialogs.profileDetails = null },
            title = { Text(profile.name) },
            scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.heightIn(max = 440.dp)),
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (owned) {
                        SubscriptionCopy(profile)
                    } else {
                        ProfileType(profile, windowsOnly, external)
                        LifecycleSummary(settings.lifecycle) { dialogs.lifecycleOwner = PolicyScope.Profile(profile.id) }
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
                            dialogs.liveDetails = exit
                            dialogs.profileDetails = null
                        }, Modifier.testTag("expert_exit_details")) { Text(stringResource(R.string.expert_live_exit_details)) }
                        ExpertExitControls(exit, runtime.phase == ExpertSessionPhase.RUNNING && !runtime.applying, onIntent, windowsOnly)
                    }
                }
            },
            confirmButton = {
                InstrumentAuxKey({ dialogs.profileDetails = null }) { Text(stringResource(R.string.expert_node_accept)) }
            },
        )
    }
}

@Composable
private fun ExpertExitHost.SubscriptionCopy(profile: TransferProfile) {
    var copyError by remember(profile.id) { mutableStateOf(false) }
    Text(
        stringResource(R.string.expert_subscription_readonly),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (edits.onCopyProfile != null) {
        val copy = edits.onCopyProfile
        InstrumentKey(
            onClick = {
                copyError = false
                writes.writeLibrary({ copyError = true }) {
                    writes.copiedId = copy(profile.id)
                    if (dialogs.profileDetails == profile.id) dialogs.profileDetails = null
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("expert_subscription_copy"), enabled = !writes.editingLibrary,
        ) { Text(stringResource(R.string.expert_subscription_copy)) }
        if (copyError) {
            Text(
                "Не удалось создать копию. Проверьте конфиг и повторите попытку.",
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun ExpertExitHost.ProfileType(profile: TransferProfile, windowsOnly: Boolean, external: ExternalExitRequest?) {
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
                    dialogs.externalDetails = profile
                    dialogs.profileDetails = null
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.expert_external_details)) }
        }
    }
}

@Composable
internal fun ExpertExitHost.LiveExit() {
    dialogs.liveDetails?.let { initial ->
        val current = runtime.exits.firstOrNull { it.key == initial.key }
        val exit = current ?: initial
        InstrumentDialog(
            onDismissRequest = { dialogs.liveDetails = null },
            title = { Text("Сведения о выходе") },
            scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.heightIn(max = 440.dp)),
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
                            links.onSimulate?.let { action ->
                                { selected, historical ->
                                    dialogs.liveDetails = null
                                    action(selected, historical)
                                }
                            }
                        )
                    }
                }
            },
            confirmButton = {
                InstrumentAuxKey({ dialogs.liveDetails = null }) { Text(stringResource(R.string.expert_node_accept)) }
            },
        )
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
