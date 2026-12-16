package app.lernet.engine.net.observation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportContentsTest {
    @Test fun appliesTheSelectionToCopiesEvidenceAndBaseline() {
        val ids = listOf("adapters", "routes", "connections", "trace-events")
        val current = NetworkSnapshot(
            platform = "fixture", startedAt = 1234L,
            sources = ids.map { ObservationSource(it, it, "") },
            routes = listOf(ObservedRoute("0.0.0.0/0", "192.0.2.1", "eth", 1, 0)),
            listeners = listOf(ObservedListener("192.0.2.10", 443, 1)),
            findings = ids.map { NetworkFinding(it, it, it, FindingKind.FACT, listOf(it)) },
            changes = ids.map { SnapshotChange(it, it, "before", "after") },
            diagnosticLog = listOf("TCP connection to a remote address"), diagnosticLogCapturedAt = 1234L
        )
        val snapshot = current.copy(baseline = current)
        val file = ReportContents(routes = false).select(snapshot)
        for (copy in listOf(file, checkNotNull(file.baseline))) {
            assertEquals(listOf("adapters"), copy.sources.map { it.id })
            assertEquals(listOf("adapters"), copy.findings.map { it.code })
            assertEquals(listOf("adapters"), copy.changes.map { it.sourceId })
            assertTrue(copy.routes.isEmpty() && copy.listeners.isEmpty() && copy.diagnosticLog.isEmpty())
            assertNull(copy.diagnosticLogCapturedAt)
        }
        val selected = ReportContents(connections = true)
        val ordinary = selected.select(snapshot)
        for (copy in listOf(ordinary, checkNotNull(ordinary.baseline))) {
            assertEquals(ids.dropLast(1), copy.sources.map { it.id })
            assertEquals(ids.dropLast(1), copy.findings.map { it.code })
            assertEquals(ids.dropLast(1), copy.changes.map { it.sourceId })
            assertTrue(copy.diagnosticLog.isEmpty())
            assertNull(copy.diagnosticLogCapturedAt)
        }
        val both = selected.copy(recording = true, log = true)
        assertEquals(snapshot, both.select(snapshot))
        val noLog = both.withRoutes(false).withRoutes(true).select(snapshot)
        assertEquals(ids, noLog.sources.map { it.id })
        assertTrue(noLog.diagnosticLog.isEmpty())
        assertNull(noLog.diagnosticLogCapturedAt)
        val noRecording = both.copy(recording = false).select(snapshot)
        assertEquals(ids.dropLast(1), noRecording.sources.map { it.id })
        assertEquals(current.diagnosticLog, noRecording.diagnosticLog)
        assertEquals(ordinary, both.withConnections(false).withConnections(true).select(snapshot))
        assertEquals(file, both.copy(routes = false, connections = false).select(snapshot))
        assertTrue(ReportContents(findings = false).select(snapshot).findings.isEmpty())
    }
}
