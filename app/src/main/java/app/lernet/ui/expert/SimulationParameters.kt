package app.lernet.ui.expert

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.SimulationAddress
import app.lernet.ui.controls.BlankNumber
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.HostOptions
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.NumberPresentation
import app.lernet.ui.controls.SimulationAddressField
import app.lernet.ui.controls.SimulationNetworkEditor
import app.lernet.ui.controls.label
import app.lernet.ui.routes.AppSelectionField

@Composable
internal fun SimulationFields.Parameters(policy: NetworkPolicy, inputLocked: Boolean) {
    if (!inputLocked) {
        SimulationNetworkEditor(connectionFacts, policy, networkObserved) {
            connectionFacts = it ?: ConnectionNetworkFacts()
            networkObserved = it != null
        }
    }
    SimulationAddressField(
        domain, { domain = it }, !inputLocked,
        stringResource(R.string.expert_simulation_domain)
    ) { destination ->
        domain = destination.domain.orEmpty()
        address = destination.destinationIp.orEmpty()
        port = destination.destinationPort?.toString().orEmpty()
    }
    NetworkHostField(
        stringResource(R.string.expert_simulation_ip),
        address,
        { address = it },
        options = HostOptions(numericOnly = true),
        enabled = !inputLocked,
    )
    SimulationField(packageName, { packageName = it }, R.string.expert_simulation_package, inputLocked)
    SimulationField(processName, { processName = it }, R.string.expert_simulation_process, inputLocked)
    if (!inputLocked) {
        AppSelectionField(listOfNotNull(packageName.takeIf { it.isNotBlank() }), single = true) {
            packageName = it.singleOrNull().orEmpty()
        }
        DestinationCountry(country.ifBlank { null }) { country = it.orEmpty() }
    } else {
        val countryTitle = country.ifBlank { stringResource(R.string.expert_value_unknown) }
        Text(stringResource(R.string.expert_simulation_country) + ": " + countryTitle)
    }
    NetworkHostField(
        stringResource(R.string.expert_simulation_source_ip),
        sourceIp,
        { sourceIp = it },
        options = HostOptions(numericOnly = true),
        enabled = !inputLocked,
    )
    InstrumentNumberField(
        stringResource(R.string.expert_simulation_source_port),
        sourcePort,
        { sourcePort = it },
        NumberFormatSpec(1..65535, blank = BlankNumber.UNKNOWN),
        presentation = NumberPresentation(enabled = !inputLocked),
    )
    SimulationChoice(
        protocol, { protocol = it }, R.string.expert_simulation_protocol,
        listOf(null, "tls", "http", "quic", "dns", "ssh", "bittorrent"), inputLocked
    )
    ExpertHint(R.string.expert_simulation_country_hint)
    InstrumentNumberField(
        stringResource(R.string.expert_simulation_port),
        port,
        { port = it },
        NumberFormatSpec(1..65535, blank = BlankNumber.UNKNOWN),
        presentation = NumberPresentation(enabled = !inputLocked),
    )
    SimulationChoice(
        network,
        { network = it },
        R.string.expert_flow_transport_label,
        listOf(null, "tcp", "udp", "icmp"),
        inputLocked
    )
}

@Composable
private fun SimulationField(value: String, onChange: (String) -> Unit, label: Int, busy: Boolean) {
    InstrumentField(
        value,
        onChange,
        modifier = Modifier.fillMaxWidth(),
        input = FieldInput(enabled = !busy, singleLine = true),
        content = FieldContent(label = { Text(stringResource(label)) }),
    )
}

@Composable
private fun SimulationChoice(
    value: String?,
    onChange: (String?) -> Unit,
    label: Int,
    choices: List<String?>,
    disabled: Boolean,
) {
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (choices + value).distinct().forEach { option ->
            InstrumentChoice(
                value == option, { onChange(option) }, enabled = !disabled,
                label = { Text(option?.uppercase() ?: stringResource(R.string.expert_simulation_unknown)) }
            )
        }
    }
}

internal fun numericIpOrEmpty(raw: String): Boolean = SimulationAddress.literal(raw)
