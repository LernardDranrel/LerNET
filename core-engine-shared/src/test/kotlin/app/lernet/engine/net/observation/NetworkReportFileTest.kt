package app.lernet.engine.net.observation

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkReportFileTest {
    private val source = ObservationSource(
        "dns", "Серверы DNS", "Выбранный интерфейс",
        rows = listOf(EvidenceRow("ad", "Wi-Fi", mapOf("Name" to "точка \"🌎\" [ ] { } \\", "DNS" to "192.0.2.1")))
    )
    private fun snapshot() = NetworkSnapshot(platform = "Android", startedAt = 1234L, sources = listOf(source))
    private fun encoded(snapshot: NetworkSnapshot): ByteArray = ByteArrayOutputStream().also {
        NetworkReportFile.write(snapshot, it)
    }.toByteArray()

    // Fixtures for reader failures must not go through the public writer.
    private fun raw(snapshot: NetworkSnapshot) =
        Json.encodeToString(NetworkSnapshot.serializer(), snapshot).toByteArray()

    @Test fun neverProducesAnUnreadableFileOrTouchesTheOutputOnInvalidShape() {
        val data = snapshot()
        val invalid = listOf(
            data.copy(sources = listOf(source, source)) to NetworkReportFile.Problem.FORMAT,
            data.copy(baseline = data.copy(platform = "Windows")) to NetworkReportFile.Problem.FORMAT,
            data.copy(schemaVersion = 2) to NetworkReportFile.Problem.VERSION,
            data.copy(sources = List(257) { source.copy(id = "s$it") }) to NetworkReportFile.Problem.SIZE,
            data.copy(sources = listOf(source.copy(rows = List(50_001) { source.rows.first() }))) to NetworkReportFile.Problem.SIZE,
        )
        for ((copy, expected) in invalid) {
            val sink = ByteArrayOutputStream()
            val error = runCatching { NetworkReportFile.write(copy, sink) }.exceptionOrNull()
            assertEquals(expected, (error as? NetworkReportFile.Invalid)?.problem)
            assertEquals(0, sink.size())
        }
    }

    @Test fun anOversizedExportNeverLeavesATruncatedDocument() {
        val large = snapshot().copy(diagnosticLog = List(2048) { "я".repeat(4096) })
        var written = 0L
        val sink = object : OutputStream() {
            override fun write(b: Int) {
                written++
            }
            override fun write(b: ByteArray, off: Int, len: Int) {
                written += len
            }
        }
        val error = runCatching { NetworkReportFile.write(large, sink) }.exceptionOrNull()
        assertEquals(NetworkReportFile.Problem.SIZE, (error as? NetworkReportFile.Invalid)?.problem)
        assertEquals(0, written)
    }

    @Test fun aLargeButCompactSnapshotCanStillBeReadWithoutLosingRows() {
        val row = EvidenceRow("x", "Сеть", mapOf("a" to "z".repeat(170)))
        val data = snapshot().copy(sources = listOf(source.copy(rows = List(41_000) { row })))
        val bytes = encoded(data)
        assertTrue(bytes.size < 16 * 1024 * 1024)
        assertEquals(data, NetworkReportFile.read(bytes.inputStream()))
    }

    @Test fun closeAndReplacementPreventAnOldFileFromReopening() = runBlocking {
        val reader = ReportFileReader(this)
        reader.open { throw IOException("private-fixture") }
        val error = withTimeout(3_000) { reader.state.first { it is ReportFileState.Failed } }
        assertEquals(ReportFileState.Failed(NetworkReportFile.Problem.READ), error)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        reader.open {
            entered.countDown()
            try {
                release.await(3, TimeUnit.SECONDS)
            } catch (_: InterruptedException) { }
            encoded(snapshot()).inputStream()
        }
        withContext(Dispatchers.IO) { assertTrue(entered.await(2, TimeUnit.SECONDS)) }
        val other = snapshot().copy(id = "fresh")
        reader.open { encoded(other).inputStream() }
        release.countDown()
        assertEquals(ReportFileState.Open(other), withTimeout(3_000) { reader.state.first { it is ReportFileState.Open } })
        reader.close()
        assertEquals(ReportFileState.Closed, reader.state.value)
    }

    @Test fun twoCapturesRoundTripAsOneFileWithoutLosingTimesOrNonLatinNames() {
        val first = snapshot()
        val second = first.copy(id = "s2", finishedAt = 2345L, baseline = first)
        val bytes = encoded(second)
        assertEquals(second, NetworkReportFile.read(bytes.inputStream()))
        assertEquals(second, NetworkReportFile.read((byteArrayOf(-17, -69, -65) + bytes).inputStream()))
        val older = """{"platform":"Windows 10.0","startedAt":1,"sources":[{"id":"dns","title":"DNS","explanation":""}]}"""
        assertEquals("Windows 10.0", NetworkReportFile.read(older.byteInputStream()).platform)
    }

    @Test fun invalidShapesAndNestedHistoryAreRejectedWithoutEchoingTheInput() {
        val data = snapshot()
        val bad = listOf(
            data.copy(baseline = data.copy(baseline = data)), data.copy(platform = "???"),
            data.copy(sources = listOf(source, source)), data.copy(sources = emptyList())
        )
        for (copy in bad) {
            assertEquals(NetworkReportFile.Problem.FORMAT, failure(raw(copy)))
        }
        assertEquals(NetworkReportFile.Problem.VERSION, failure(raw(data.copy(schemaVersion = 2))))
        val untrusted = listOf(
            "private-fixture", "[".repeat(6_000), "{\"baseline\":".repeat(4_000),
            String(encoded(data)) + " {}", "{\"outbounds\":[],\"private-fixture\":false}"
        )
        for (text in untrusted) assertEquals(NetworkReportFile.Problem.FORMAT, failure(text.toByteArray()))
    }

    @Test fun anOversizedSingleValueCannotSkipTheInputSizeLimit() {
        val text = "{\"platform\":\"" + "a".repeat(16 * 1024 * 1024) + "\"}"
        assertEquals(NetworkReportFile.Problem.SIZE, failure(text.toByteArray()))
    }

    @Test fun compactReportsOmitProgramListsNativeContextAndDerivedEvidenceOnBothSides() {
        val extra = listOf(
            "installed-apps", "processes", "services", "ipsec", "wfp", "lernet-context", "events", "trace-events",
            "future-source"
        )
        val sources = extra.map { ObservationSource(it, it, "fixture-secret-$it") }
        val sensitive = snapshot().copy(
            userContext = "fixture-secret-sid", sources = sources + source,
            findings = extra.map { NetworkFinding(it, it, "fixture-secret", FindingKind.FACT, listOf("dns", it)) },
            changes = extra.map { SnapshotChange(it, "fixture-secret", "", "") },
            diagnosticLog = listOf("fixture-secret")
        )
        val pair = sensitive.copy(baseline = sensitive)
        val compact = ReportContents().select(pair)
        assertFalse(String(encoded(compact)).contains("fixture-secret"))
        assertEquals(listOf("dns"), compact.baseline!!.sources.map { it.id })
        val single = ReportContents(connections = true, comparison = false, recording = true).select(pair)
        assertNull(single.baseline)
        assertTrue(single.changes.isEmpty())
        assertEquals(pair.sources, single.sources)
        assertTrue(single.diagnosticLog.isEmpty())
        val justConnections = String(encoded(ReportContents(connections = true).select(pair)))
        assertFalse(justConnections.contains("trace-events"))
        assertTrue(justConnections.contains("fixture-secret-processes"))
        assertEquals(sensitive.sources.size - 1, NetworkReportFile.forComparison(sensitive).sources.size)
    }

    private fun failure(bytes: ByteArray): NetworkReportFile.Problem {
        val issue = runCatching { NetworkReportFile.read(bytes.inputStream()) }.exceptionOrNull()
        assertTrue(issue.toString(), issue is NetworkReportFile.Invalid)
        assertFalse(issue!!.message.orEmpty().contains("private-fixture"))
        return (issue as NetworkReportFile.Invalid).problem
    }
}
