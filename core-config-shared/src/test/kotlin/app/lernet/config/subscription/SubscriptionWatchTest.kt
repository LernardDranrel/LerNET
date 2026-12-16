package app.lernet.config.subscription

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Test

class SubscriptionWatchTest {
    private val url = "https://sub.example.test/PRIVATE"
    private val access = LocalProxyAccess(34523, "app", "secret")

    @After fun reset() = AppTraffic.set(AppTraffic.Route.Direct)

    @Test fun startupRestorationWaitsForTheListenerAndDoesNotTriggerDirectReadsOnDisconnect(): Unit = runBlocking {
        val passes = Channel<AppTraffic.Binding>(Channel.UNLIMITED)
        val worker = launch(start = CoroutineStart.UNDISPATCHED) {
            SubscriptionWatch.run(restoringAtLaunch = true, onFailure = { throw it }) { passes.send(it) }
        }
        try {
            yield()
            assertThat(passes.tryReceive().isFailure).isTrue()
            AppTraffic.set(AppTraffic.Route.Through(access))
            val first = withTimeout(3_000) { passes.receive() }
            assertThat(first.current).isTrue()
            AppTraffic.set(AppTraffic.Route.Through(access))
            yield()
            assertThat(passes.tryReceive().isFailure).isTrue()
            AppTraffic.set(AppTraffic.Route.Closed)
            yield()
            AppTraffic.set(AppTraffic.Route.Direct)
            yield()
            assertThat(passes.tryReceive().isFailure).isTrue()
            AppTraffic.set(AppTraffic.Route.Through(access))
            val second = withTimeout(3_000) { passes.receive() }
            assertThat(first.current).isFalse()
            assertThat(second.current).isTrue()
        } finally {
            worker.cancelAndJoin()
            passes.close()
        }
    }

    @Test fun ordinaryLaunchWorksAndAReadFailureCannotStopTheLoop(): Unit = runBlocking {
        val passes = Channel<AppTraffic.Binding>(Channel.UNLIMITED)
        var failures = 0
        val worker = launch(start = CoroutineStart.UNDISPATCHED) {
            SubscriptionWatch.run(restoringAtLaunch = false, onFailure = { failures++ }) {
                if (it.route == AppTraffic.Route.Direct) error("simulated device error")
                passes.send(it)
            }
        }
        try {
            assertThat(failures).isEqualTo(1)
            AppTraffic.set(AppTraffic.Route.Through(access))
            assertThat(withTimeout(3_000) { passes.receive() }.current).isTrue()
            assertThat(failures).isEqualTo(1)
        } finally {
            worker.cancelAndJoin()
            passes.close()
        }
    }

    @Test fun closedOrReplacedPathsNeverConsumeTheIntervalOrSelectANewRoute(): Unit = runBlocking {
        val file = Files.createTempDirectory("lernet-schedule").resolve("subscriptions.json")
        val book = SubscriptionBook(file)
        val calls = mutableListOf<AppTraffic.Binding>()
        val importer = ImportCoordinator { _, path ->
            calls += path
            RemoteTextFetcher.Result.Err("unavailable")
        }
        val updater = SubscriptionUpdater(importer, book, now = { 200_000_000L })
        book.schedule(url, 1, nowMs = 1L)
        AppTraffic.set(AppTraffic.Route.Closed)
        assertThat(updater.begin(url, emptyList(), scheduled = true)).isNull()
        val before = book.waitForConnection(url, true)
        AppTraffic.set(AppTraffic.Route.Direct)
        assertThat(updater.begin(url, emptyList(), scheduled = true)).isNull()
        AppTraffic.set(AppTraffic.Route.Through(access))
        val expected = AppTraffic.bind()
        val started = requireNotNull(updater.begin(url, emptyList(), scheduled = true, path = expected))
        started.use {
            AppTraffic.set(AppTraffic.Route.Direct)
            assertThat(it.prepare()).isInstanceOf(SubscriptionUpdater.Prepared.Failed::class.java)
            assertThat(it.canCommit(emptyList())).isFalse()
        }
        assertThat(updater.begin(url, emptyList(), scheduled = true, path = expected)).isNull()
        assertThat(calls).isEmpty()
        assertThat(SubscriptionBook(file).entry(url)).isEqualTo(before)
        AppTraffic.set(AppTraffic.Route.Through(access))
        requireNotNull(updater.begin(url, emptyList(), scheduled = true)).use {
            assertThat(it.prepare()).isInstanceOf(SubscriptionUpdater.Prepared.Failed::class.java)
            assertThat(it.canCommit(emptyList())).isTrue()
        }
        assertThat(calls).containsExactly(AppTraffic.bind())
    }
}
