package app.lernet.ui.expert

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.R
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyStage

internal enum class SimulationInputSource(val label: Int) {
    HISTORY(R.string.expert_simulation_history),
    MODIFIED(R.string.expert_simulation_modified),
    NEW(R.string.expert_simulation_new),
}

private fun ExpertConnectionObservation.recordedInput() = PolicySimulationInput(
    domain = domain, destinationIp = destinationIp, sourceIp = sourceIp,
    processName = processName, packageName = packageNames.singleOrNull(),
    network = network, protocol = sniffedProtocol, destinationPort = destinationPort,
    sourcePort = sourcePort, geoCountry = geoCountry,
    connection = physicalNetwork ?: ConnectionNetworkFacts(), connectionObserved = physicalNetwork != null,
)

/** This state can survive rotation through ExpertFormMemory. It is never serialized into the Android Bundle. */
internal class SimulationSession(
    initialConnection: ExpertConnectionObservation?,
    historicalPath: Boolean,
    historyChange: Long,
) {
    val fields = SimulationFields()
    var requested by mutableStateOf<PolicyStage?>(null)
    var inputSource by mutableStateOf(SimulationInputSource.HISTORY)
        private set
    var editorOpen by mutableStateOf(false)
        private set
    var history by mutableStateOf(initialConnection?.copy(inspection = null))
        private set
    var showHistoryPath by mutableStateOf(historicalPath)
    private var loadedHistoryChange by mutableLongStateOf(historyChange)
    private var loadedInitial: String? = null
    val hasInput get() = history != null || inputSource != SimulationInputSource.HISTORY

    fun load(connection: ExpertConnectionObservation) {
        history = connection.copy(inspection = null)
        editorOpen = false
        showHistoryPath = false
        inputSource = SimulationInputSource.HISTORY
        fields.fill(connection.recordedInput())
    }

    fun edit() {
        if (inputSource == SimulationInputSource.HISTORY) history?.let { load(it) }
        inputSource = if (history == null) SimulationInputSource.NEW else SimulationInputSource.MODIFIED
        editorOpen = !editorOpen
        showHistoryPath = false
    }

    fun create() {
        inputSource = SimulationInputSource.NEW
        history = null
        editorOpen = true
        showHistoryPath = false
        fields.fill(PolicySimulationInput(connectionObserved = false))
    }

    fun toggleHistoryPath() {
        showHistoryPath = !showHistoryPath
        if (showHistoryPath) editorOpen = false
    }

    fun removed(runtime: ExpertRuntimeState) = loadedHistoryChange != runtime.historyChange &&
        history?.let { row -> runtime.connections.none { it.identity == row.identity && it.id == row.id } } == true

    private fun purge() {
        val recorded = history?.recordedInput()
        history = null
        showHistoryPath = false
        if (inputSource == SimulationInputSource.HISTORY || recorded == null) {
            fields.fill(PolicySimulationInput(connectionObserved = false))
        } else {
            fields.removeRecorded(recorded)
            inputSource = SimulationInputSource.NEW
        }
    }

    fun refresh(
        runtime: ExpertRuntimeState,
        initialConnection: ExpertConnectionObservation?,
        historicalPath: Boolean,
        requestId: Long,
    ): Boolean {
        val cleared = removed(runtime)
        if (cleared) purge()
        loadedHistoryChange = runtime.historyChange
        val row = initialConnection ?: return cleared
        val key = "${row.identity}:${row.id}:$historicalPath:$requestId"
        if (loadedInitial == key) return cleared
        loadedInitial = key
        load(row)
        showHistoryPath = historicalPath
        return true
    }
}
