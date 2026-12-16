package app.lernet.ui.expert

import app.lernet.engine.policy.ExpertConnectionObservation
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExpertActivityTest {
    @Test
    fun aStoppedFeedCannotTurnAFiveSecondRequestIntoALongConnection() {
        val row = ExpertConnectionObservation(
            "id", "Запрос", "example.org", "tcp", decision = "В туннель",
            active = true, startedAtMs = 1_000L, observedAtMs = 6_000L
        )
        assertThat(filterExpertConnections(listOf(row), "", ExpertActivityFilter.LONG, 60_000L)).isEmpty()
        assertThat(filterExpertConnections(listOf(row), "", ExpertActivityFilter.ALL, 60_000L)).containsExactly(row)
    }

    @Test
    fun stateFilterUsesNullableNativeFactsAndSearchDoesNotGuessFromDecisionText() {
        val active = ExpertConnectionObservation("a", "Telegram", "example.org", "tcp", decision = "blocked-owner", active = true)
        val closed = active.copy(id = "c", active = false)
        val unknown = active.copy(id = "u", application = null, active = null)
        val all = listOf(active, closed, unknown)
        assertThat(filterExpertConnections(all, "tele", ExpertActivityFilter.ACTIVE)).containsExactly(active)
        assertThat(filterExpertConnections(all, "EXAMPLE", ExpertActivityFilter.CLOSED)).containsExactly(closed)
        // UI v3: «Длительные» replaced the old «Неизвестно» chip, the same set as Windows.
        val long = active.copy(id = "l", startedAtMs = 1_000L, observedAtMs = 60_000L)
        assertThat(filterExpertConnections(all + long, "", ExpertActivityFilter.LONG, nowMs = 60_000)).containsExactly(long)
        assertThat(filterExpertConnections(all + long, "", ExpertActivityFilter.ALL, nowMs = 60_000)).contains(unknown)
        assertThat(filterExpertConnections(all, "blocked", ExpertActivityFilter.ALL)).isEmpty()
        val failure = closed.copy(id = "f", errorReason = "timeout")
        val denied = closed.copy(id = "b", state = "blocked")
        val dropped = closed.copy(id = "d", state = "failed")
        assertThat(filterExpertConnections(all + listOf(failure, denied, dropped), "", ExpertActivityFilter.FAILED))
            .containsExactly(failure, dropped)
    }
}
