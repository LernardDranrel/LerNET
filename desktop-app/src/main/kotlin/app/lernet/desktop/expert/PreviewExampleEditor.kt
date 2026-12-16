package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lernet.engine.text.PathCheckWords
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.ui.controls.BlankNumber
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.HostOptions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.SimulationAddressField
import app.lernet.ui.controls.SimulationNetworkEditor
import app.lernet.ui.controls.label

@Composable
internal fun PreviewRun.ExampleEditor() {
    with(form) {
        if (editorOpen && editable) {
            SimulationNetworkEditor(example.connection, policy, example.connectionObserved) {
                example = example.copy(connection = it ?: ConnectionNetworkFacts(), connectionObserved = it != null)
            }
            SimulationAddressField(
                example.domain.orEmpty(),
                { example = example.copy(domain = it.known()) }, editable, PathCheckWords.DOMAIN
            ) { destination ->
                example = example.copy(domain = destination.domain, destinationIp = destination.destinationIp)
                port = destination.destinationPort?.toString().orEmpty()
                if (port.isNotEmpty()) advanced = true
            }
            NetworkHostField(
                "IP назначения, если известен",
                example.destinationIp.orEmpty(),
                { example = example.copy(destinationIp = it.known()) },
                options = HostOptions(numericOnly = true),
            )
            InstrumentField(
                (example.processPath ?: example.processName).orEmpty(),
                {
                    example = example.withWindowsProcess(it)
                },
                Modifier.fillMaxWidth().testTag("simulation_process"),
                input = FieldInput(enabled = editable, singleLine = true),
                content = FieldContent(label = { Text("Имя или полный путь программы") }),
            )
            ExpertSelect(
                "Транспорт", listOf(null to "Неизвестен", "tcp" to "TCP", "udp" to "UDP", "icmp" to "ICMP"),
                example.network, tag = "simulation_transport"
            ) { example = example.copy(network = it) }
            InstrumentAuxKey(
                onClick = { advanced = !advanced },
                modifier = Modifier.testTag("simulation_advanced")
            ) { Text(if (advanced) "Скрыть дополнительные данные" else "Дополнительные данные") }
            if (advanced) AdvancedFields()
        }
    }
}

@Composable
private fun PreviewForm.AdvancedFields() {
    InstrumentNumberField(
        PathCheckWords.PORT,
        port,
        { port = it },
        NumberFormatSpec(1..65535, blank = BlankNumber.UNKNOWN),
    )
    val protocols = listOf(
        null to "Неизвестен", "tls" to "TLS", "http" to "HTTP", "quic" to "QUIC", "dns" to "DNS",
        "ssh" to "SSH", "bittorrent" to "BitTorrent"
    )
    ExpertSelect(
        PathCheckWords.PROTOCOL,
        protocols +
            listOfNotNull(
                example.protocol?.takeIf { value ->
                    protocols.none { it.first == value }
                }?.let { it to it }
            ),
        example.protocol, tag = "simulation_protocol"
    ) { example = example.copy(protocol = it) }
    DestinationCountry(example.geoCountry) {
        example = example.copy(geoCountry = it)
    }
    NetworkHostField(
        "IP источника, если известен",
        example.sourceIp.orEmpty(),
        { example = example.copy(sourceIp = it.known()) },
        options = HostOptions(numericOnly = true),
    )
    InstrumentNumberField(
        PathCheckWords.SOURCE_PORT,
        sourcePort,
        { sourcePort = it },
        NumberFormatSpec(1..65535, blank = BlankNumber.UNKNOWN),
    )
}

private fun String.known(): String? = trim().takeIf(String::isNotBlank)
