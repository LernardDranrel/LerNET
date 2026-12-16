package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.SimulationAddress
import app.lernet.ui.controls.validSimulationNetwork
import app.lernet.ui.controls.withoutRecordedValues

internal enum class PreviewVersion { DRAFT, SAVED, APPLIED, RECORDED }

internal class ExampleFields(
    val example: MutableState<PolicySimulationInput>,
    val editable: MutableState<Boolean>,
    val editorOpen: MutableState<Boolean>,
    val calculated: MutableState<Boolean>,
    val advanced: MutableState<Boolean>,
    val port: MutableState<String>,
    val sourcePort: MutableState<String>,
)

internal class RecordedSelection(
    val history: MutableState<ExpertConnection?>,
    val version: MutableState<PreviewVersion>,
    val showRecorded: MutableState<Boolean>,
    val lastSeedId: MutableState<String?>,
    val historyOpen: MutableState<Boolean>,
    val loadedHistoryChange: MutableState<Long>,
)

@Composable
internal fun previewForm(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    openRoutes: () -> Unit,
): PreviewForm {
    val fields = ExampleFields(
        example = rememberSaveable(stateSaver = ExpertInputSaver) { mutableStateOf(PolicySimulationInput(connectionObserved = false)) },
        editable = rememberSaveable { mutableStateOf(false) },
        editorOpen = rememberSaveable { mutableStateOf(false) },
        calculated = rememberSaveable { mutableStateOf(false) },
        advanced = rememberSaveable { mutableStateOf(false) },
        port = rememberSaveable { mutableStateOf("") },
        sourcePort = rememberSaveable { mutableStateOf("") },
    )
    val recording = RecordedSelection(
        history = rememberSaveable(stateSaver = ExpertConnectionSaver) { mutableStateOf<ExpertConnection?>(null) },
        version = rememberSaveable { mutableStateOf(if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED) },
        showRecorded = rememberSaveable { mutableStateOf(false) },
        lastSeedId = rememberSaveable { mutableStateOf<String?>(null) },
        historyOpen = remember(state.historyChange) { mutableStateOf(false) },
        loadedHistoryChange = rememberSaveable { mutableStateOf(state.historyChange) },
    )
    return PreviewForm(state, onIntent, openRoutes, fields, recording)
}

internal class PreviewForm(
    val state: ExpertUiState,
    val onIntent: (ExpertIntent) -> Unit,
    val openRoutes: () -> Unit,
    fields: ExampleFields,
    recording: RecordedSelection,
) {
    var example by fields.example
    var editable by fields.editable
    var editorOpen by fields.editorOpen
    var calculated by fields.calculated
    var advanced by fields.advanced
    var port by fields.port
    var sourcePort by fields.sourcePort
    var history by recording.history
    var version by recording.version
    var showRecorded by recording.showRecorded
    var lastSeedId by recording.lastSeedId
    var historyOpen by recording.historyOpen
    var loadedHistoryChange by recording.loadedHistoryChange

    val cleared = loadedHistoryChange != state.historyChange &&
        history?.let { recorded ->
            state.connections.none { it.identity == recorded.identity && it.id == recorded.id }
        } == true
    val currentVersion = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
    val hasInput = history != null || editable
    private val customized = example != PolicySimulationInput(connectionObserved = false) || port.isNotBlank() || sourcePort.isNotBlank()
    val canCreate = !editable || history != null || customized
    val input = example.copy(destinationPort = port.toIntOrNull(), sourcePort = sourcePort.toIntOrNull())
    val invalidNetwork = !example.connection.validSimulationNetwork()
    val invalidPort = !SimulationAddress.port(port)
    val invalidSourcePort = !SimulationAddress.port(sourcePort)
    val invalidAddress = !SimulationAddress.domain(example.domain) ||
        !validPreviewIp(example.destinationIp) ||
        !validPreviewIp(example.sourceIp)
    val valid = !invalidPort && !invalidSourcePort && !invalidAddress && !invalidNetwork

    fun load(flow: ExpertConnection) {
        history = flow.copy(inspection = null)
        example = flow.simulationInput()
        port = example.destinationPort?.toString().orEmpty()
        sourcePort = example.sourcePort?.toString().orEmpty()
        editable = false
        editorOpen = false
        calculated = false
        version = PreviewVersion.RECORDED
        showRecorded = true
    }
    fun clearHistory() {
        val recorded = history?.simulationInput()
        history = null
        calculated = false
        showRecorded = false
        version = currentVersion
        if (!editable || recorded == null) {
            example = PolicySimulationInput(connectionObserved = false)
            port = ""
            sourcePort = ""
        } else {
            val current = example.copy(destinationPort = port.toIntOrNull(), sourcePort = sourcePort.toIntOrNull())
            example = current.withoutRecordedValues(recorded)
            if (current.destinationPort != null && example.destinationPort == null) port = ""
            if (current.sourcePort != null && example.sourcePort == null) sourcePort = ""
        }
    }

    fun create() {
        history = null
        example = PolicySimulationInput(connectionObserved = false)
        port = ""
        sourcePort = ""
        editable = true
        editorOpen = true
        version = currentVersion
        showRecorded = false
        calculated = false
    }

    fun toggleEditor() {
        editable = true
        editorOpen = !editorOpen
        showRecorded = false
        version = currentVersion
        calculated = false
    }
}

@Composable
internal fun PreviewForm.SyncHistory(recordedFlow: ExpertConnection?, requestToken: Long, showRecordedPath: Boolean) {
    LaunchedEffect(state.historyChange, recordedFlow?.id, recordedFlow?.identity, requestToken, showRecordedPath) {
        if (cleared) clearHistory()
        loadedHistoryChange = state.historyChange
        recordedFlow?.let { flow ->
            val seed = "${flow.identity}:${flow.id}:$requestToken:$showRecordedPath"
            if (seed != lastSeedId) {
                load(flow)
                showRecorded = showRecordedPath
                if (!showRecordedPath) version = currentVersion
                lastSeedId = seed
            }
        }
    }
}

private fun validPreviewIp(value: String?): Boolean = SimulationAddress.literal(value)
