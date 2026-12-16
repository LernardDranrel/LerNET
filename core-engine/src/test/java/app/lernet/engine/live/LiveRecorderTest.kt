package app.lernet.engine.live

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LiveRecorderTest {
    @Test fun anOldConfirmationCannotDeleteARepeatedLineAfterTheRingWrappedOrWasCleared() {
        val recorder = LiveRecorder(maxLines = 3)
        val repeated = sample("same")
        recorder.setRecording(true)
        recorder.apply(false, List(3) { repeated })
        val early = requireNotNull(recorder.window())
        assertThat(early.count).isEqualTo(3)
        recorder.apply(false, listOf(repeated))
        recorder.clear(early)
        assertThat(recorder.size()).isEqualTo(1)
        recorder.clear(early)
        assertThat(recorder.size()).isEqualTo(1)
        val late = requireNotNull(recorder.window())
        recorder.apply(true, listOf(sample("replacement"), repeated))
        recorder.clear(late)
        assertThat(recorder.size()).isEqualTo(2)
        assertThat(recorder.exportText()).contains("replacement.example")
        val unrelated = LiveRecorder()
        unrelated.setRecording(true)
        unrelated.apply(false, listOf(repeated))
        unrelated.clear(late)
        assertThat(unrelated.size()).isEqualTo(1)
    }

    @Test
    fun offDoesNotWriteAndOnCapturesExport() {
        val rec = LiveRecorder()
        rec.apply(reset = false, rows = listOf(sample("a")))
        assertThat(rec.exportText()).isEmpty()
        rec.setRecording(true)
        rec.apply(reset = false, rows = listOf(sample("b")))
        assertThat(rec.exportText()).contains("b.example")
        rec.setRecording(false)
        rec.apply(reset = false, rows = listOf(sample("c")))
        assertThat(rec.exportText()).contains("b.example")
        assertThat(rec.exportText()).doesNotContain("c.example")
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
