package app.lernet.review

import androidx.compose.runtime.Composable
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostCandidate
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficSample
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher

/** Fifteen minutes on one network: quiet, listener gap, overloaded snapshot, then six replies. */
@OptIn(ExperimentalCoroutinesApi::class)
class BoostWatchReplay : AutoCloseable {
    private val dispatcher = StandardTestDispatcher()
    private val scheduler = dispatcher.scheduler
    private fun now() = 1_790_000_000_000L + scheduler.currentTime
    private val runtime = BoostRuntime(CoroutineScope(dispatcher), now = ::now, dispatcher = dispatcher)
    private val network = BoostNetwork.identify("replay", "Мобильная сеть")
    private val members = listOf("de" to "Берлин", "nl" to "Амстердам")
    private val policy = FolderConnection(boost = FolderBoost(true), countries = mapOf("de" to "DE", "nl" to "NL"))
    private var sample = BoostTrafficSample(emptyList())
    private var respond = false

    init {
        val primary = BoostCandidate("de", "de", "DE", "first", null)
        val reserve = BoostCandidate("nl", "nl", "NL", "second", null)
        val plan = BoostPlan("base", emptyList(), listOf(primary, reserve), "block", true, BoostAutoPlan("proxy", emptyList()))
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> if (respond) BoostProbe.reply(22) else error("Unrequested check") },
                select = { _, _ -> error("Unrequested switch") },
                traffic = { sample }
            )
        )
        scheduler.runCurrent()
    }

    fun runQuarterHour() {
        scheduler.advanceTimeBy(300_000)
        sample = BoostTrafficSample(emptyList(), BoostFeedState.RESTORING, interruption = 1)
        scheduler.advanceTimeBy(8_000)
        sample = BoostTrafficSample(emptyList(), interruption = 1, resumedAt = now())
        scheduler.advanceTimeBy(292_000)
        sample = sample.copy(limited = true)
        scheduler.advanceTimeBy(2_000)
        sample = sample.copy(limited = false)
        scheduler.advanceTimeBy(298_000)
        sample = sample.copy(rows = List(6) { BoostTraffic("row-$it", "media.test", "proxy", now(), null, 24, 72) })
        scheduler.runCurrent()
        check(runtime.journal.observations.value.isEmpty())
    }

    val trafficMinute: Long get() = runtime.history.record.value.periods.maxOf { it.startMs }

    fun observeHosts() {
        val names = listOf("video.example", "media.example", "music.example", "news.example", "chat.example", "img.example", "mail.example")
        sample = BoostTrafficSample(
            names.mapIndexed { i, host ->
                BoostTraffic("private-$i", host, "proxy", now(), null, 24, if (i == 0) 0 else 41)
            }
        )
        scheduler.advanceTimeBy(5_001)
        check(runtime.activity.value.traffic?.unanswered == 1L)
        check(runtime.journal.observations.value.isEmpty())
    }

    /** Complete the queued inspection without advancing the observation clock or scheduling a probe. */
    fun finishInspection() = scheduler.runCurrent()

    fun lateReply() {
        sample = sample.copy(rows = sample.rows.map { it.copy(receivedBytes = 41) })
        scheduler.advanceTimeBy(1_001)
        check(runtime.activity.value.traffic?.unanswered == 0L)
        check(runtime.journal.observations.value.isEmpty())
    }

    fun waitTwoHours() {
        sample = sample.copy(rows = emptyList())
        scheduler.advanceTimeBy(7_200_000)
        scheduler.runCurrent()
        check(runtime.journal.observations.value.isEmpty())
    }

    fun fillQueue() {
        respond = true
        sample = BoostTrafficSample(
            List(258) { BoostTraffic("row-$it", "site-${it / 2}.example", "proxy", now(), null, 24, 0) }
        )
        scheduler.advanceTimeBy(5_000)
        scheduler.runCurrent()
        check(runtime.activity.value.skippedChecks == 1L)
        check(runtime.activity.value.discovered.size == 128)
    }

    fun finishQueue() {
        scheduler.advanceTimeBy(100_000)
        scheduler.runCurrent()
        check(runtime.activity.value.expiredChecks == 91L)
        check(runtime.activity.value.discovered.size == 37)
    }

    @Composable fun Dialog(settings: Boolean = false) {
        FolderConnectionDialog(
            FolderSource("Работа", members = members, initial = policy, autoSwap = true),
            session = FolderSession(
                folderId = "base",
                boostRuntime = runtime,
                boostSession = BoostSession("base", VpnStatus.ONLINE),
            ),
            initialPage = if (settings) FolderPage.BOOST else FolderPage.REPORT,
            close = { error("Lost the sheet") },
        ) { _, _ -> error("Report is read only") }
    }

    override fun close() {
        runtime.detach()
        scheduler.runCurrent()
    }
}
