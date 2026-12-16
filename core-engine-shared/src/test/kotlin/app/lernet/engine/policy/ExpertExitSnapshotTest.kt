package app.lernet.engine.policy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertExitSnapshotTest {
    private val known = listOf("sleeping", "old", "gone", "selected", "previous").associateWith { ExpertExitKey(it) }

    private fun read(raw: String) = ExpertExitSnapshot.read(
        Json.parseToJsonElement(raw) as JsonObject, known, listOf("sleeping"),
    ) { "Translated $it" }

    @Test fun retainOnlyCurrentExitsDrainingSocketsAndSelectedHistory() {
        val snapshot = read(
            """{
                "exits":[{"tag":"old","phase":"stopping","active_flows":4,"draining_flows":3},{"tag":"foreign"},true],
                "flows":[{"selected_outbound":"selected","outbound":"gone"},{"outbound":"previous"}]
            }"""
        )
        assertEquals(setOf("sleeping", "old", "selected", "previous"), snapshot.retainedTags)
        val state = snapshot.states.single()
        assertEquals(known.getValue("old"), state.key)
        assertEquals(ExitPhase.DRAINING, state.phase)
        assertEquals(4, state.activeFlows)
        assertEquals(3, state.drainingFlows)
    }

    @Test fun aReadyProtocolDoesNotCertifyHttpsOrTurnInvalidNumbersIntoMeasurements() {
        val state = read(
            """{"exits":[{"tag":"old","phase":"ready","latency_ms":"7","last_check_ms":0,
                "active_flows":-1,"pending_flows":"2","draining_flows":1}]}"""
        ).states.single()
        assertTrue(state.reason.orEmpty().contains("HTTPS"))
        assertNull(state.latencyMs)
        assertNull(state.lastCheckMs)
        assertEquals(0, state.activeFlows)
        assertEquals(0, state.drainingFlows)
        assertEquals(0, state.pendingFlows)
        val healthy = read("""{"exits":[{"tag":"old","phase":"ready","health":"healthy"}]}""").states.single()
        assertNull(healthy.reason)
        val degraded = read("""{"exits":[{"tag":"old","phase":"ready","health":"degraded","reason":"timeout"}]}""").states.single()
        assertEquals(ExitPhase.DEGRADED, degraded.phase)
        assertEquals("Translated timeout", degraded.reason)
    }

    @Test fun enforceBothLimitsEvenIfAllRowsWouldBeIgnored() {
        for ((key, size) in mapOf("exits" to 10_001, "flows" to 501)) {
            val input = JsonObject(mapOf(key to JsonArray(List(size) { JsonPrimitive(false) })))
            assertThrows(IllegalArgumentException::class.java) {
                ExpertExitSnapshot.read(input, known, emptyList()) { it }
            }
        }
    }
}
