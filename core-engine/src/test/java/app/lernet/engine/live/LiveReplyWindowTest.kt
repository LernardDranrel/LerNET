package app.lernet.engine.live

import app.lernet.engine.policy.TunnelProbeSchedule.Companion.SILENCE_MS
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LiveReplyWindowTest {
    private val request = LiveConn(
        "a", "fixture", null, "example.test", 443, null, "proxy",
        LiveVia.PROXY, uplink = 30, downlink = 0, createdAt = 1234
    )

    @Test fun onlyAnOpenStreamWithAFullObservedWaitCanBecomeLate() {
        val window = LiveReplyTracker()
        val rows = listOf(
            request, request.copy(id = "b", downlink = 1),
            request.copy(id = "c", transport = "UDP"), request.copy(id = "d", status = LiveConnStatus.UNFINISHED)
        )
        val t = 900_000L
        assertThat(window.observe(rows, t)).isEqualTo(LiveReplyWindow(3, 2, 0))
        assertThat(window.observe(rows, t + SILENCE_MS - 1).delayed).isEqualTo(0)
        assertThat(window.reading(t + SILENCE_MS).delayed).isEqualTo(1)
        assertThat(window.observe(listOf(request.copy(downlink = 1)), t + SILENCE_MS + 1))
            .isEqualTo(LiveReplyWindow(1, 0, 0))
        assertThat(window.observe(emptyList(), t + 90_000)).isEqualTo(LiveReplyWindow(0, 0, 0))
    }

    @Test fun aRestoredBaselineNeedsFreshActivityAndAnIdMayBeReused() {
        val window = LiveReplyTracker()
        window.observe(listOf(request), 0)
        window.rebase()
        assertThat(window.observe(listOf(request), 90_000).delayed).isEqualTo(0)
        val new = request.copy(uplink = 80)
        assertThat(window.observe(listOf(new), 90_010).delayed).isEqualTo(0)
        assertThat(window.reading(90_010 + SILENCE_MS).delayed).isEqualTo(1)
        assertThat(window.observe(listOf(new.copy(createdAt = 7000)), 120_000).delayed).isEqualTo(0)
        window.clear()
        window.observe(listOf(new), 121_000, baseline = true)
        assertThat(window.reading(160_000).delayed).isEqualTo(0)
        assertThat(window.observe(listOf(request), 160_001).delayed).isEqualTo(0)
        assertThat(window.reading(160_001 + SILENCE_MS).delayed).isEqualTo(1)
    }
}
