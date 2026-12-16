package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.ExpertActionJournal
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.TabLayout
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.TabOverflow

/** Navigation and dialogs live above AnimatedContent so an outgoing page cannot reset the next page. */
internal class ExpertPages(
    val state: ExpertUiState,
    val session: ExpertSessionActions,
    val edits: ExpertWorkspaceEdits,
    val formMemory: ExpertFormMemory,
    val details: ExpertDetails,
    val selectSection: (ExpertSection) -> Unit,
    val openLibrary: () -> Unit,
) {
    val runtime = requireNotNull(state.runtime)
    val bundle = requireNotNull(state.inventory)
    val denial = state.environment?.vpn?.startBlock ?: R.string.expert_permission_denied

    fun inspectConnection(connection: ExpertConnectionObservation?, historical: Boolean) {
        details.simulationConnection = connection?.copy(inspection = null)
        details.historicalPath = historical
        details.simulationRequest++
        selectSection(ExpertSection.SIMULATION)
    }
}

internal class ExpertDetails(
    requested: MutableState<String?>,
    connection: MutableState<ExpertConnectionObservation?>,
    sequence: MutableState<Long>,
    historical: MutableState<Boolean>,
    dns: MutableState<PolicyDnsSettings?>,
    health: MutableState<PolicyHealthSettings?>,
) {
    var requestedDeviceRule by requested
    var simulationConnection by connection
    var simulationRequest by sequence
    var historicalPath by historical
    var dnsEditor by dns
    var healthEditor by health
}

@Composable
internal fun rememberExpertDetails(state: ExpertUiState, memory: ExpertFormMemory) = ExpertDetails(
    rememberSaveable(state.selectedTemplateId) { mutableStateOf<String?>(null) },
    memory.rememberField<ExpertConnectionObservation?>(state.selectedTemplateId, state.runtime?.historyChange) { null },
    memory.rememberField(state.selectedTemplateId) { 0L },
    memory.rememberField(state.selectedTemplateId) { false },
    memory.rememberField<PolicyDnsSettings?>(state.selectedTemplateId) { null },
    memory.rememberField<PolicyHealthSettings?>(state.selectedTemplateId) { null },
)

@Composable
internal fun ExpertPages.Page(visible: ExpertSection, sectionStates: SaveableStateHolder, reduced: Boolean) {
    when (visible) {
        ExpertSection.SCHEMA -> Schema()
        ExpertSection.OVERVIEW -> Overview(sectionStates, reduced)
        ExpertSection.EXITS -> Exits()
        ExpertSection.JOURNAL -> Journal()
        ExpertSection.SIMULATION -> ScrollingPage {
            ExpertSimulation(
                runtime, bundle, details.simulationConnection, details.historicalPath, details.simulationRequest, formMemory,
            )
        }
        ExpertSection.SAFETY -> ScrollingPage { Safety() }
    }
}

@Composable
private fun ExpertPages.Schema() {
    Column(
        Modifier.fillMaxSize().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.storageError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (session.permissionDenied) {
            Text(
                stringResource(denial),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        key(state.selectedTemplateId) {
            ExpertSchema(
                state,
                session.onIntent,
                Modifier.weight(1f),
                edits.onSaveDraft,
                formMemory,
                links = ExpertSchemaLinks(
                    requestedDeviceRule = details.requestedDeviceRule,
                    onPathCheck = { selectSection(ExpertSection.SIMULATION) },
                    onRuleOpened = { details.requestedDeviceRule = null },
                ),
            )
        }
    }
}

@Composable
private fun ExpertPages.Exits() {
    ExpertExits(
        runtime,
        bundle,
        session.onIntent,
        edits = edits,
        formMemory = formMemory,
        links = ExpertExitLinks(
            openLibrary = openLibrary,
            onSimulate = ::inspectConnection,
        ),
    ) {
        state.storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (session.permissionDenied) {
            Text(
                stringResource(denial),
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun ExpertPages.Journal() {
    var actions by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ExpertEventsSwitch(runtime, actions) { actions = it }
        Box(Modifier.weight(1f)) {
            if (actions) {
                ExpertActionJournal(runtime.reasons, Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    actions = false
                }
            } else {
                ExpertActivity(
                    runtime, bundle, onSimulate = ::inspectConnection,
                    onClear = { session.onIntent(ExpertIntent.ClearConnectionHistory) },
                    openPreview = { inspectConnection(null, false) }
                )
            }
        }
    }
}

@Composable
private fun ExpertPages.ScrollingPage(content: @Composable () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.storageError != null) {
            item {
                Text(state.storageError, color = MaterialTheme.colorScheme.error)
            }
        }
        if (session.permissionDenied) {
            item {
                Text(
                    stringResource(denial),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        item { content() }
    }
}

@Composable
private fun ExpertPages.Safety() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.expert_section_safety), style = MaterialTheme.typography.titleLarge)
        PanelCard {
            ExpertLinkRow(
                stringResource(R.string.expert_dns_row), stringResource(R.string.expert_dns_row_hint),
                enabled = edits.onSaveDns != null, tag = "expert_dns_row"
            ) { details.dnsEditor = runtime.draft.dns }
            HorizontalDivider()
            ExpertLinkRow(
                stringResource(R.string.expert_health_row),
                stringResource(R.string.expert_health_row_hint),
                enabled = edits.onSaveHealth != null, tag = "expert_health_row"
            ) { details.healthEditor = runtime.draft.health }
        }
        PanelCard {
            Text(
                stringResource(R.string.expert_safety_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                stringResource(
                    R.string.expert_protected_count,
                    (runtime.draft.device.nodes + runtime.draft.trees.flatMap { it.nodes })
                        .count { it.protected },
                )
            )
            Text(stringResource(R.string.expert_inactive_count, runtime.inactiveNodeIds.size))
            ExpertInactiveProtections(state)
            ExpertHint(R.string.expert_safety_body)
            ExpertHint(R.string.expert_domain_identity_limit)
            Text(
                stringResource(
                    if (state.environment?.crashProtectionVerified == true) {
                        R.string.expert_lockdown_verified
                    } else {
                        R.string.expert_lockdown_unverified
                    }
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            if (state.environment?.packageAttributionAvailable == false) {
                ExpertHint(R.string.expert_package_limit)
            }
            InstrumentCommand(session.onAndroidSettings, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.expert_android_settings))
            }
        }
    }
}

@Composable
internal fun ExpertPages.Editors() {
    if (details.dnsEditor != null && edits.onSaveDns != null) {
        val initialDns = requireNotNull(details.dnsEditor)
        ExpertDnsEditor(
            initialDns,
            formMemory = formMemory,
            onDismiss = { details.dnsEditor = null },
            onCommit = { edits.onSaveDns(initialDns, it) }
        )
    }
    if (details.healthEditor != null && edits.onSaveHealth != null) {
        val initialHealth = requireNotNull(details.healthEditor)
        ExpertHealthEditor(
            initialHealth,
            onDismiss = { details.healthEditor = null },
            onCommit = { edits.onSaveHealth(initialHealth, it) },
        )
    }
}

/** Top of «События»: the two lists side by side as one segmented switch, with their sizes. */
@Composable
private fun ExpertEventsSwitch(runtime: ExpertRuntimeState, actions: Boolean, onChange: (Boolean) -> Unit) {
    val connections = stringResource(R.string.expert_events_connections, runtime.connections.size)
    val activities = stringResource(R.string.expert_events_actions, runtime.reasons.size)
    InstrumentTabs(
        listOf(false, true),
        actions,
        { if (it) activities else connections },
        onChange,
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
        options = TabOptions(tag = { if (it) "expert_events_actions" else "expert_events_connections" }),
        layout = TabLayout(overflow = TabOverflow.FIT),
    )
}
