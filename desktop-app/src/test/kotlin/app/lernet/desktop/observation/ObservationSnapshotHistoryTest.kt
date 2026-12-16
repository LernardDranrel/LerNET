package app.lernet.desktop.observation

import app.lernet.engine.net.observation.ChangeKind
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SnapshotChange
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ObservationSnapshotHistoryTest {
    @Test fun pinningTheCurrentFrameNeverDuplicatesItAndUnpinningRestoresTheLastPair() {
        val start = ObservationSnapshotHistory().refreshed(snapshot(1)).toggleBaseline()
        assertNull(start.exportReport(emptyList())!!.baseline)
        val pair = start.refreshed(snapshot(2)).refreshed(snapshot(3)).toggleBaseline()
        assertEquals(snapshot(2), pair.comparisonBaseline)
        assertEquals(snapshot(2), pair.exportReport(emptyList())!!.baseline)
        assertNull(pair.exportReport(emptyList())!!.diagnosticLogCapturedAt)
    }

    @Test fun selectedFileCanBeReplacedAndTheResultHasNoPartialSiblings() {
        val dir = Files.createTempDirectory("observation-report-test")
        try {
            val path = dir.resolve("snapshot.json")
            Files.writeString(path, "old")
            val dns = ObservationSource("dns", "DNS", "", capturedAt = 1)
            val report = snapshot(4).copy(
                sources = listOf(dns), baseline = snapshot(1).copy(sources = listOf(dns)),
                changes = listOf(
                    SnapshotChange("dns", "Проверка", "192.0.2.1", "192.0.2.2", ChangeKind.VALUE, listOf("ServerAddresses"))
                )
            )
            assertThrows(NetworkReportFile.Invalid::class.java) {
                writeObservationReport(path, NetworkReportFile.prepare(report.copy(schemaVersion = 2)))
            }
            assertEquals("old", Files.readString(path))
            writeObservationReport(path, NetworkReportFile.prepare(report))
            assertEquals(
                report,
                Json.decodeFromString(NetworkSnapshot.serializer(), Files.readString(path))
            )
            assertEquals(listOf(path), Files.list(dir).use { it.toList() })
            Files.delete(path)
        } finally {
            Files.deleteIfExists(dir)
        }
    }

    @Test fun pinnedBaselineAndLogAreExportedTogetherWithoutNestedHistory() {
        val first = snapshot(1)
        val history = ObservationSnapshotHistory().refreshed(first).pinBaseline().refreshed(snapshot(2)).refreshed(snapshot(3))
        assertEquals(first, history.comparisonBaseline)
        assertEquals(snapshot(2), history.previous)
        val report = history.exportReport(listOf("password=fixture-secret"))!!
        assertEquals(first, report.baseline)
        assertNull(report.baseline!!.baseline)
        assertFalse(report.diagnosticLog.single().contains("fixture-secret"))
        val json = Json
        val encoded = json.encodeToString(NetworkSnapshot.serializer(), report)
        assertEquals(report, json.decodeFromString(NetworkSnapshot.serializer(), encoded))
    }
    private fun snapshot(time: Long) = NetworkSnapshot(id = "$time", platform = "Windows", startedAt = time)
    private fun recording(time: Long) = ObservationSource("trace-events", "Запись", "События", capturedAt = time)

    @Test fun refreshDoesNotDiscardSeparateRecordingOrCompareItAsSettings() {
        val first = snapshot(1)
        val next = snapshot(2)
        val events = recording(3)
        val history = ObservationSnapshotHistory().refreshed(first).recorded(events).refreshed(next)
        assertEquals(first, history.previous)
        assertEquals(next, history.current)
        assertEquals(listOf(events), history.report!!.sources)
        assertTrue(history.current!!.sources.isEmpty())
    }

    @Test fun recordFinishingBeforeFirstSnapshotIsRetained() {
        val events = recording(1)
        val history = ObservationSnapshotHistory().recorded(events)
        assertNull(history.report)
        assertEquals(listOf(events), history.refreshed(snapshot(2)).report!!.sources)
    }

    @Test fun newRecordingRemovesPreviousResultsWithoutChangingPassiveBaseline() {
        val first = snapshot(1)
        val history = ObservationSnapshotHistory().refreshed(first).recorded(recording(2)).clearRecording()
        assertEquals(first, history.current)
        assertEquals(first, history.report)
        assertNull(history.recording)
    }
}
