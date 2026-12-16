package app.lernet.ui.expert

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.SimulationAddress
import app.lernet.ui.controls.validSimulationNetwork
import app.lernet.ui.controls.withoutRecordedValues

/** Keep the original text for incomplete ports. The compiler only receives parsed values. */
internal class SimulationFields {
    var domain by mutableStateOf("")
    var address by mutableStateOf("")
    var packageName by mutableStateOf("")
    var processName by mutableStateOf("")
    var country by mutableStateOf("")
    var port by mutableStateOf("")
    var network by mutableStateOf<String?>(null)
    var connectionFacts by mutableStateOf(ConnectionNetworkFacts())
    var networkObserved by mutableStateOf(false)
    var protocol by mutableStateOf<String?>(null)
    var sourceIp by mutableStateOf("")
    var sourcePort by mutableStateOf("")

    val validNetwork get() = connectionFacts.validSimulationNetwork()
    val validAddresses get() = SimulationAddress.domain(domain) && numericIpOrEmpty(address) && numericIpOrEmpty(sourceIp)
    val validPorts get() = SimulationAddress.port(port) && SimulationAddress.port(sourcePort)
    val valid get() = validNetwork && validAddresses && validPorts

    fun input() = PolicySimulationInput(
        domain = domain.trim().ifBlank { null }, destinationIp = address.trim().ifBlank { null },
        sourceIp = sourceIp.trim().ifBlank { null }, processName = processName.trim().ifBlank { null },
        packageName = packageName.trim().ifBlank { null }, network = network, protocol = protocol,
        destinationPort = port.toIntOrNull(), sourcePort = sourcePort.toIntOrNull(), geoCountry = country.trim().ifBlank { null },
        connection = connectionFacts, connectionObserved = networkObserved
    )

    fun fill(value: PolicySimulationInput) {
        domain = value.domain.orEmpty()
        address = value.destinationIp.orEmpty()
        packageName = value.packageName.orEmpty()
        processName = value.processName.orEmpty()
        country = value.geoCountry.orEmpty()
        port = value.destinationPort?.toString().orEmpty()
        network = value.network
        connectionFacts = value.connection
        networkObserved = value.connectionObserved
        protocol = value.protocol
        sourceIp = value.sourceIp.orEmpty()
        sourcePort = value.sourcePort?.toString().orEmpty()
    }

    /** Clearing the journal erases captured values, including network metadata, while keeping manual edits. */
    fun removeRecorded(recorded: PolicySimulationInput) {
        val input = input()
        val typedPort = port
        val typedSource = sourcePort
        fill(input.withoutRecordedValues(recorded))
        if (input.destinationPort == null) port = typedPort
        if (input.sourcePort == null) sourcePort = typedSource
    }
}
