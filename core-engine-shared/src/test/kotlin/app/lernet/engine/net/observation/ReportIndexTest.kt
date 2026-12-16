package app.lernet.engine.net.observation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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

    @Test fun findsExactlyTheWordsShownInTheSourceAndTheFinding() {
        val evidence = EvidenceRow("rule", "Резерв", mapOf("Адрес" to "198.51.100.12"))
        val finding = NetworkFinding(
            "inactive", "Канал", "Кабель", FindingKind.POTENTIAL_CONFLICT, listOf("links"),
            reason = "Нет сигнала", impact = "Сайт недоступен", nextSteps = listOf("Проверить розетку"), relatedItems = listOf(evidence)
        )
        val denied = ObservationSource("links", "Адаптеры", "", SourceState.ACCESS_DENIED)
        val index = ReportIndex(NetworkSnapshot(platform = "Windows", startedAt = 50, findings = listOf(finding), sources = listOf(denied)))
        assertSame(finding, index.find("розетку  НЕТ   сигнала").single().finding)
        assertSame(finding, index.find("198.51.100.12 сайт").single().finding)
        assertSame(denied, index.find("доступ запрещён").single().source)
        assertTrue(index.find("нет запрещён").isEmpty())
    }
}
