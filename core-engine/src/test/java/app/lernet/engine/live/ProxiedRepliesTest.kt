package app.lernet.engine.live

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProxiedRepliesTest {
    @Test fun anOverloadedPhoneDoesNotRegenerateRepliesOnEveryUnchangedFrame() {
        val replies = ProxiedReplies()
        val rows = List(5_000) { row("id-$it", LiveVia.PROXY, 10) }
        assertThat(replies.observe(true, rows)).isTrue()
        val sent = replies.uplinkTotal
        val received = replies.total
        assertThat(replies.observe(true, rows.asReversed())).isFalse()
        assertThat(replies.observe(false, listOf(rows.last()))).isFalse()
        assertThat(replies.uplinkTotal).isEqualTo(sent)
        assertThat(replies.total).isEqualTo(received)
        assertThat(replies.observe(true, listOf(rows.first().copy(uplink = 101, downlink = 11), rows.last()))).isTrue()
        assertThat(replies.uplinkTotal).isEqualTo(sent + 1L)
        assertThat(replies.total).isEqualTo(received + 1L)
    }

    @Test fun reopenedSubscriptionBaselinesCountersWithoutProvingLiveness() {
        val replies = ProxiedReplies()
        val open = row("open", LiveVia.PROXY, 100)
        val recovered = open.copy(downlink = 1_000, uplink = 700)
        replies.observe(true, listOf(open))
        assertThat(replies.observe(true, listOf(recovered, recovered.copy(id = "after")), baseline = true)).isFalse()
        assertThat(replies.total).isEqualTo(1)
        assertThat(replies.uplinkTotal).isEqualTo(100)
        assertThat(replies.observe(false, listOf(recovered.copy(id = "after")))).isFalse()
        assertThat(replies.observe(false, listOf(recovered.copy(id = "after", downlink = 1_001, uplink = 701)))).isTrue()
        assertThat(replies.total).isEqualTo(2)
        assertThat(replies.uplinkTotal).isEqualTo(101)
    }

    @Test fun aNewGenerationHasAnIndependentBaseline() {
        val replies = ProxiedReplies()
        replies.observe(true, listOf(row("same", LiveVia.PROXY, 4_000)))
        replies.newSession()
        assertThat(replies.total).isEqualTo(0)
        assertThat(replies.uplinkTotal).isEqualTo(0)
        assertThat(replies.observe(true, listOf(row("same", LiveVia.PROXY, 1)))).isTrue()
        assertThat(replies.total).isEqualTo(1)
        assertThat(replies.uplinkTotal).isEqualTo(100)
    }

    private fun row(id: String, via: LiveVia, down: Long, status: LiveConnStatus = LiveConnStatus.OPEN) = LiveConn(
        id = id, app = "app", uid = null, destHost = "h", destPort = 443, domain = null,
        outbound = if (via == LiveVia.DIRECT) "direct" else "proxy", via = via,
        uplink = 100, downlink = down, status = status,
    )

    @Test
    fun onlyRepliesThroughTheExitCount() {
        val replies = ProxiedReplies()
        assertThat(replies.observe(false, listOf(row("d1", LiveVia.DIRECT, 5_000)))).isFalse()
        assertThat(replies.observe(false, listOf(row("d1", LiveVia.DIRECT, 9_000)))).isFalse()
        assertThat(replies.total).isEqualTo(0)
        assertThat(replies.observe(false, listOf(row("p1", LiveVia.PROXY, 0)))).isFalse()
        assertThat(replies.observe(false, listOf(row("p1", LiveVia.PROXY, 1_200)))).isTrue()
        assertThat(replies.observe(false, listOf(row("p1", LiveVia.PROXY, 1_200)))).isFalse()
        assertThat(replies.total).isEqualTo(1)
    }

    @Test
    fun closedRowsAreForgottenAndResetKeepsOnlyLiveOnes() {
        val replies = ProxiedReplies()
        replies.observe(false, listOf(row("p1", LiveVia.PROXY, 10), row("p2", LiveVia.PROXY, 10)))
        replies.observe(false, listOf(row("p1", LiveVia.PROXY, 10, LiveConnStatus.CLOSED)))
        // p2 unchanged after a reset snapshot: no new reply.
        assertThat(replies.observe(true, listOf(row("p2", LiveVia.PROXY, 10)))).isFalse()
        assertThat(replies.total).isEqualTo(2)
    }

    @Test
    fun uplinkTotalCountsOnlyProxiedBytesSent() {
        val replies = ProxiedReplies()
        fun up(id: String, via: LiveVia, sent: Long) = row(id, via, 0).copy(uplink = sent)
        replies.observe(false, listOf(up("p1", LiveVia.PROXY, 100), up("d1", LiveVia.DIRECT, 9_000)))
        assertThat(replies.uplinkTotal).isEqualTo(100)
        replies.observe(false, listOf(up("p1", LiveVia.PROXY, 400)))
        assertThat(replies.uplinkTotal).isEqualTo(400)
        // A standby check is not the config's traffic.
        replies.observe(false, listOf(up("s1", LiveVia.OTHER, 5_000)))
        assertThat(replies.uplinkTotal).isEqualTo(400)
        replies.clear()
        replies.observe(false, listOf(up("p1", LiveVia.PROXY, 450)))
        assertThat(replies.uplinkTotal).isEqualTo(850)
    }
}
