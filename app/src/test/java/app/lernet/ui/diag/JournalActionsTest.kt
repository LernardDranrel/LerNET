package app.lernet.ui.diag

import android.app.Application
import androidx.lifecycle.ViewModelStore
import app.lernet.engine.ConnectionController
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveVia
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class JournalActionsTest {
    @Test fun onlyAnExplicitReportIncludesTheRecordingAndClearingNeverDeletesNewTraffic() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val feed = controller.liveFeed
        val vm = DiagViewModel(controller)
        val owner = ViewModelStore().apply { put("journal", vm) }
        val events = LinkedBlockingQueue<DiagEvent>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { vm.events.collect { events.add(it) } }
        fun capture(intent: DiagIntent): String {
            vm.onIntent(intent)
            val deadline = System.nanoTime() + 6_000_000_000L
            while (events.isEmpty()) {
                check(System.nanoTime() < deadline)
                ShadowLooper.idleMainLooper()
                Thread.sleep(8)
            }
            return (events.remove() as DiagEvent.Copied).text
        }
        try {
            val first = LiveConn(
                "1", "app.mail", 999, "192.0.2.2", 443, "mail.example", "proxy",
                LiveVia.PROXY, 4, 12, status = LiveConnStatus.CLOSED, headers = "PrivateMarker", body = "SecretMarker"
            )
            val other = first.copy(id = "2", domain = "other.example")
            vm.onIntent(DiagIntent.SetRecording(true))
            feed.apply(true, listOf(first, other))
            val old = feed.journal.value
            val window = requireNotNull(feed.recorded.value)
            val selection = capture(DiagIntent.CopyRequests(old.take(1), full = false))
            assertThat(selection).contains("mail.example")
            assertThat(selection).doesNotContain("other.example")
            assertThat(selection).doesNotContain("Технический журнал")
            val log = capture(DiagIntent.CopyTechnical(listOf("DNS token=hidden")))
            assertThat(log).contains("DNS")
            assertThat(log).doesNotContain("hidden")
            assertThat(log).doesNotContain(".example")
            val all = capture(DiagIntent.CopyRequests(old, full = true))
            assertThat(all).contains("Живая запись")
            assertThat(all).contains("other.example")
            assertThat(all).doesNotContain("PrivateMarker")
            assertThat(all).doesNotContain("SecretMarker")
            feed.apply(false, listOf(other.copy(id = "3", domain = "later.example")))
            vm.onIntent(DiagIntent.ClearRequests(old.take(1).toSet(), window))
            assertThat(feed.recordedCount.value).isEqualTo(1)
            assertThat(feed.recordedText()).contains("later.example")
            assertThat(feed.journal.value.map { it.domain }).containsExactly("other.example", "later.example")
            assertThat(feed.recording.value).isTrue()
        } finally {
            owner.clear()
            scope.cancel()
        }
    }
}
