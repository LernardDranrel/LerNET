package app.lernet.ui.expert

import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicySimulationInput
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SimulationSessionTest {
    private val row = ExpertConnectionObservation(
        "123", "Тест", "record.example", "tcp", decision = "В туннель",
        domain = "record.example", destinationIp = "192.0.2.9", destinationPort = 443, sourcePort = 1234,
        packageNames = listOf("private.example"), physicalNetwork = ConnectionNetworkFacts(transport = "wifi", ssid = "Work"),
    )
    private val runtime = ExpertRuntimeState(saved = NetworkPolicy(), connections = listOf(row))
    private val purged = runtime.copy(historyChange = 1, connections = emptyList())

    @Test fun purgingAnEditedRowKeepsIncompleteUserInputButNoRecordedIdentifiers() {
        val session = SimulationSession(row, historicalPath = true, historyChange = 0)
        session.refresh(runtime, row, true, 1)
        session.edit()
        session.fields.domain = "manual.example"
        session.fields.port = "7x"
        session.fields.sourcePort = "3200"
        assertThat(session.refresh(purged, row, true, 1)).isTrue()
        assertThat(session.history).isNull()
        assertThat(session.inputSource).isEqualTo(SimulationInputSource.NEW)
        assertThat(session.fields.port).isEqualTo("7x")
        assertThat(session.fields.validPorts).isFalse()
        assertThat(session.fields.input()).isEqualTo(
            PolicySimulationInput(domain = "manual.example", sourcePort = 3200, connectionObserved = false)
        )
        assertThat(session.refresh(purged, row, true, 1)).isFalse()
        assertThat(session.fields.address).isEmpty()
    }

    @Test fun purgingAnUneditedRecordClosesThePathAndDoesNotInventAManualExample() {
        val session = SimulationSession(row, historicalPath = true, historyChange = 0)
        session.refresh(runtime, row, true, 2)
        assertThat(session.showHistoryPath).isTrue()
        assertThat(session.fields.input().connection.ssid).isEqualTo("Work")
        session.refresh(purged, row, true, 2)
        assertThat(session.hasInput).isFalse()
        assertThat(session.showHistoryPath).isFalse()
        assertThat(session.fields.input()).isEqualTo(PolicySimulationInput(connectionObserved = false))
    }
}
