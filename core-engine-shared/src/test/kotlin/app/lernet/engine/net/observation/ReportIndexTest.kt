package app.lernet.engine.net.observation

import org.junit.Assert.*
import org.junit.Test

class ReportIndexTest {
    @Test fun multiwordSearchRetainsOriginalEvidenceAndUnavailableSources() {
        val row = EvidenceRow("adapter-35", "Ethernet", mapOf("DNS" to "192.0.2.53"))
        val net = ObservationSource("adapters", "Интерфейсы", "", rows = listOf(row), capturedAt = 17)
        val partial = ObservationSource("filters", "Фильтры", "", SourceState.ACCESS_DENIED, detail = "Требуются права")
        val snapshot = NetworkSnapshot(platform = "Windows", startedAt = 11, sources = listOf(net, partial))
        val index = ReportIndex(snapshot)
        val result = index.find("192.0.2.53  dns").single()
        assertSame(row, result.row)
        assertEquals(17L, result.source!!.capturedAt)
        assertEquals(SourceState.ACCESS_DENIED, index.find("права").single().source!!.state)
        assertTrue(index.find("  ").isEmpty())
    }
}
