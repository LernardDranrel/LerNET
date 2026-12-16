package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyStage
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.PathComparisonKey
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.label
import app.lernet.ui.controls.title

@Composable
internal fun ExpertSimulation(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    initialConnection: ExpertConnectionObservation? = null,
    historicalPath: Boolean = false,
    requestId: Long = 0,
    memory: ExpertFormMemory = remember { ExpertFormMemory() },
) {
    val versions = remember(runtime.appliedPolicy, runtime.appliedProgram, runtime.saved, runtime.draft, bundle) {
        PolicyPathVersions(runtime.appliedPolicy, runtime.saved, runtime.draft, runtime.appliedProgram, RoutePlatform.ANDROID) {
            PolicyMigration.inventory(bundle)
        }
    }
    val session by memory.rememberField { SimulationSession(initialConnection, historicalPath, runtime.historyChange) }
    val calculation = remember(memory) { SimulationCalculation(memory) }
    val cleared = session.removed(runtime)
    LaunchedEffect(runtime.historyChange, initialConnection?.id, initialConnection?.identity, historicalPath, requestId) {
        if (session.refresh(runtime, initialConnection, historicalPath, requestId)) calculation.reset()
    }
    if (cleared) return

    val fields = session.fields
    val source = session.requested?.takeIf { it in versions.stages } ?: versions.current
    val request = SimulationRequest(
        versions.policy(source), source, runtime.appliedProgram, bundle, fields.input(), fields.port, fields.sourcePort
    )
    LaunchedEffect(request) { calculation.bind(request) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ExpertHint(R.string.expert_simulation_hint)
        session.InputActions(calculation)
        session.History(runtime, bundle, calculation)
        if (!session.hasInput) ExpertHint(R.string.expert_simulation_history_first)
        if (session.hasInput) session.VersionPicker(versions, source, calculation.busy)
        if (session.editorOpen) {
            Text(stringResource(session.inputSource.label), style = MaterialTheme.typography.titleSmall)
            fields.Parameters(request.policy, calculation.busy || session.inputSource == SimulationInputSource.HISTORY)
        }
        session.InputErrors()
        if (session.hasInput) session.RunButtons(versions, request, calculation)
        calculation.failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        calculation.preview?.takeIf { memory.simulationInputs == request && !session.showHistoryPath }?.let { (checkedPolicy, result) ->
            session.NetworkCaption(request.input)
            ExpertPreview(result, checkedPolicy, bundle, versions.label(source))
            ExpertSimulationPath(result, checkedPolicy, bundle)
        }
    }
}

@Composable
private fun SimulationSession.InputActions(calculation: SimulationCalculation) {
    val busy = calculation.busy
    InstrumentActions(
        listOf(
            InstrumentAction(
                stringResource(
                    if (editorOpen) R.string.expert_simulation_hide_editor else R.string.expert_simulation_edit_parameters
                ),
                {
                    edit()
                    calculation.reset()
                }, enabled = !busy && (history != null || inputSource == SimulationInputSource.NEW), tag = "simulation_edit"
            ),
            InstrumentAction(stringResource(R.string.expert_simulation_create_example), {
                create()
                calculation.reset()
            }, enabled = !busy, tag = "simulation_create"),
        )
    )
}

@Composable
private fun SimulationSession.VersionPicker(versions: PolicyPathVersions, source: PolicyStage, busy: Boolean) {
    if (versions.stages.size > 1) {
        InstrumentTabs(
            versions.stages,
            source,
            title = { it.title() },
            onSelect = {
                requested = if (it == versions.current) null else it
                showHistoryPath = false
            },
            options = TabOptions(
                tag = { "simulation_" + it.name },
                enabled = { !busy },
                reactivateSelected = true,
            ),
        )
    }
    Text(
        versions.label(source), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("simulation_version")
    )
}

@Composable
private fun SimulationSession.InputErrors() {
    if (!fields.validNetwork) {
        Text(stringResource(R.string.expert_simulation_invalid_network), color = MaterialTheme.colorScheme.error)
    }
    if (!editorOpen && (!fields.validPorts || !fields.validAddresses)) {
        Text(stringResource(R.string.expert_simulation_invalid_example), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun SimulationSession.RunButtons(
    versions: PolicyPathVersions,
    request: SimulationRequest,
    calculation: SimulationCalculation,
) {
    val busy = calculation.busy
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(request)
    val enabled = fields.valid && !busy
    PathComparisonKey(
        versions, request.input,
        { target, policyAtStage -> targetTitle(target, request.inventory, policyAtStage) }, Modifier.fillMaxWidth(),
        enabled = enabled
    )
    InstrumentCommand(
        onClick = {
            showHistoryPath = false
            calculation.calculate(scope, versions, request) { current == request }
        }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag("simulation_run")
    ) {
        Text(stringResource(if (busy) R.string.expert_simulation_busy else R.string.expert_simulation_run))
    }
}

@Composable
private fun SimulationSession.NetworkCaption(input: PolicySimulationInput) {
    Text(
        when {
            fields.networkObserved -> input.connection.asObservation().caption()
            inputSource == SimulationInputSource.HISTORY -> "Сеть подключения не записана"
            else -> "Сеть примера не задана"
        },
        modifier = Modifier.testTag("simulation_result_network"), style = MaterialTheme.typography.labelLarge
    )
}
