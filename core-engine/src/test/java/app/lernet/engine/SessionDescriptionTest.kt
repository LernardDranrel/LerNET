package app.lernet.engine

import app.lernet.engine.policy.PolicyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SessionDescriptionTest {
    @Test fun describingAStartOrItsSnapshotNeverPrintsTheEngineInput() {
        val input = """{"password":"PRIVATE-PASSWORD"}"""
        val requested = PolicyEvent.StartRequested("profile", "outbound", RunMode.PROXY, input)
        val state = ConnectionSnapshot.idle().copy(compiledJson = requested.compiledJson)
        assertEquals(input, state.compiledJson)
        assertFalse(requested.toString().contains("PRIVATE"))
        assertFalse(state.toString().contains("PRIVATE"))
    }
}
