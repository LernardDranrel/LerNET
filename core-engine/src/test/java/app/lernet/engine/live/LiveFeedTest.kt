package app.lernet.engine.live

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LiveFeedTest {
    @Test fun clearingASelectionKeepsActiveUpdatedAndLaterRowsAndDoesNotInterruptRecording() {
        val feed = LiveFeed()
        fun closed(id: String) = sample(id).copy(status = LiveConnStatus.CLOSED)
        feed.setRecording(true)
        feed.apply(true, listOf(sample("active"), closed("clear"), closed("other"), closed("changing")))
        val approved = feed.journal.value.filterNot { it.app == "app.other" }.toSet()
        val cutoff = requireNotNull(feed.recorded.value)
        assertThat(cutoff.count).isEqualTo(4)
        feed.apply(false, listOf(closed("later"), closed("changing").copy(downlink = 55)))
        feed.clearJournal(approved)
        assertThat(feed.recordedCount.value).isEqualTo(6)
        assertThat(feed.journal.value.map { it.app }).containsExactly("app.active", "app.other", "app.changing", "app.later")
        assertThat(feed.journal.value.single { it.app == "app.changing" }.downlink).isEqualTo(55)
        feed.clearJournal(approved, cutoff)
        assertThat(feed.recordedCount.value).isEqualTo(2)
        assertThat(feed.recordedText()).doesNotContain("clear.example")
        assertThat(feed.recordedText()).contains("later.example")
        assertThat(feed.rows.value.map { it.id }).contains("clear")
        feed.apply(false, listOf(closed("next")))
        assertThat(feed.recording.value).isTrue()
        assertThat(feed.recordedCount.value).isEqualTo(3)
        feed.beginSession()
        feed.apply(true, listOf(closed("clear")))
        feed.clearJournal(approved, cutoff)
        assertThat(feed.journal.value.map { it.app }).contains("app.clear")
        assertThat(feed.recordedCount.value).isEqualTo(4)
    }

    @Test fun anInterruptedFeedKeepsIdentityWithoutReplayingTheRecordingOrLateDeltas() {
        val feed = LiveFeed()
        val row = sample("a")
        feed.beginSession()
        feed.setRecording(true)
        feed.apply(true, listOf(row))
        val id = feed.journal.value.single().id
        feed.interrupt()
        feed.apply(false, listOf(sample("late")))
        assertThat(feed.recovering.value).isTrue()
        assertThat(feed.rows.value).isEmpty()
        assertThat(feed.journal.value.single().status).isEqualTo(LiveConnStatus.UNOBSERVED)
        feed.apply(true, listOf(row.copy(downlink = 55)))
        assertThat(feed.recovering.value).isFalse()
        assertThat(feed.journal.value.single().id).isEqualTo(id)
        assertThat(feed.journal.value.single().downlink).isEqualTo(55)
        assertThat(feed.recordedCount.value).isEqualTo(1)
        feed.apply(false, listOf(row.copy(downlink = 62)))
        assertThat(feed.recordedCount.value).isEqualTo(2)
        feed.interrupt()
        feed.endSession()
        assertThat(feed.recovering.value).isFalse()
    }

    @Test fun previousGenerationKeepsItsOwnIdentityWithoutMakingAVerdictForAnUnobservedEnd() {
        val feed = LiveFeed(maxRows = 3)
        feed.beginSession()
        feed.setRecording(true)
        feed.apply(true, listOf(sample("id").copy(domain = "old.example", downlink = 0L)))
        feed.endSession()
        val first = feed.journal.value.single()
        assertThat(first.status).isEqualTo(LiveConnStatus.UNOBSERVED)
        assertThat(LiveConnFormat.unfinished(first)).isFalse()
        assertThat(feed.rows.value).isEmpty()
        feed.beginSession()
        feed.apply(true, listOf(sample("id").copy(domain = "new.example")))
        feed.apply(false, listOf(sample("id").copy(domain = "new.example", downlink = 12)))
        assertThat(feed.rows.value.single().id).isEqualTo("id")
        val captured = feed.journal.value
        assertThat(captured.map { it.id }.distinct()).hasSize(2)
        assertThat(captured.last().downlink).isEqualTo(12)
        assertThat(captured.first()).isEqualTo(first)
        assertThat(feed.recordedText()).contains("old.example")
        assertThat(feed.recordedText()).contains("new.example")
        feed.clearJournal()
        assertThat(feed.journal.value.single().domain).isEqualTo("new.example")
        assertThat(feed.recordedCount.value).isEqualTo(3)
        assertThat(feed.recordedText()).contains("old.example")
        assertThat(feed.rows.value).hasSize(1)
        feed.endSession()
        feed.clearJournal(includeRecording = true)
        assertThat(feed.journal.value).isEmpty()
        assertThat(feed.recordedCount.value).isEqualTo(0)
        assertThat(feed.recordedText()).isEmpty()
        feed.apply(false, listOf(sample("other")))
        assertThat(feed.journal.value.single().app).isEqualTo("app.other")
        assertThat(captured).hasSize(2)
    }

    @Test
    fun resetRetainsOneFinalRowPerIdEvenWithSeveralEventsInOneBatch() {
        val feed = LiveFeed()
        val start = sample("a").copy(downlink = 0)
        val end = start.copy(downlink = 42, status = LiveConnStatus.CLOSED)
        feed.apply(true, listOf(start, start.copy(uplink = 80), end))
        assertThat(feed.rows.value).containsExactly(end)
    }

    @Test
    fun resetOrdersNativeRowsByCreationAndKeepsLatest() {
        val feed = LiveFeed(maxRows = 2)
        feed.apply(
            reset = true,
            incoming = listOf(
                sample("new").copy(createdAt = 300),
                sample("old").copy(createdAt = 100),
                sample("middle").copy(createdAt = 200),
            )
        )
        assertThat(feed.rows.value.map { it.id }).containsExactly("middle", "new").inOrder()
    }

    @Test
    fun liveRowsUpdateWithoutRecordingExportStaysEmpty() {
        val feed = LiveFeed()
        feed.apply(reset = true, incoming = listOf(sample("a")))
        assertThat(feed.rows.value).hasSize(1)
        assertThat(feed.liveText()).contains("a.example")
        assertThat(feed.recordedText()).isEmpty()
    }

    @Test
    fun recordingToggleCapturesOnlyWhileOn() {
        val feed = LiveFeed()
        feed.apply(reset = false, incoming = listOf(sample("before")))
        feed.setRecording(true)
        feed.apply(reset = false, incoming = listOf(sample("on")))
        feed.setRecording(false)
        feed.apply(reset = false, incoming = listOf(sample("after")))
        assertThat(feed.recordedText()).contains("on.example")
        assertThat(feed.recordedText()).doesNotContain("before.example")
        assertThat(feed.recordedText()).doesNotContain("after.example")
        assertThat(feed.liveText()).contains("after.example")
    }

    @Test
    fun recordingRedactsUuidBeforeDisk() {
        val feed = LiveFeed()
        feed.setRecording(true)
        feed.apply(
            reset = false,
            incoming = listOf(
                sample("row").copy(app = "11111111-1111-1111-1111-111111111111"),
            ),
        )
        assertThat(feed.recordedText()).doesNotContain("11111111-1111-1111-1111-111111111111")
        assertThat(feed.liveText()).doesNotContain("11111111-1111-1111-1111-111111111111")
        assertThat(sample("plain").method).isNull()
        assertThat(sample("plain").headers).isNull()
        assertThat(sample("plain").body).isNull()
    }

    private fun sample(id: String): LiveConn =
        LiveConn(
            id = id,
            app = "app.$id",
            uid = 1000,
            destHost = "$id.example",
            destPort = 443,
            domain = null,
            outbound = "proxy",
            via = LiveVia.PROXY,
            uplink = 1,
            downlink = 2,
        )
}
