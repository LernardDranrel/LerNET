package app.lernet.review

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostCandidate
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficSample
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher

/** A subscription can replace the selected server while a report from this minute is still open. */
class BoostVersionReplay : AutoCloseable {
    private val dispatcher = StandardTestDispatcher()
    private var now = 1_790_000_000_000L
    private val runtime = BoostRuntime(CoroutineScope(dispatcher), now = { now }, dispatcher = dispatcher)
    private val network = BoostNetwork.identify("test", "Кабель")
    private val members = listOf("de" to "Берлин", "nl" to "Амстердам")
    private val status = mutableStateOf(VpnStatus.ONLINE)
    private val saved = SavedBoostExits.from(members, { it.first }) {
        NormalizedOutbound("new", "proxy", "socks", """{"type":"socks","server":"new.example","server_port":80}""")
    }
    private val policy = FolderConnection(boost = FolderBoost(true), countries = mapOf("de" to "DE", "nl" to "NL"))

    init {
        attach("first-private-version", 3)
    }

    private fun attach(revision: String, count: Int) {
        val primary = BoostCandidate("de", "de", "DE", revision, null)
        val reserve = BoostCandidate("nl", "nl", "NL", "reserve", null)
        val plan = BoostPlan("base", emptyList(), listOf(primary, reserve), "block", true, BoostAutoPlan("proxy", emptyList()))
        val sample = BoostTrafficSample(List(count) {
            BoostTraffic("$now-$it", "media.test", "proxy", now, null, 24, 72)
        })
        runtime.attach(revision, plan, BoostAccess({ true }, { true }, { network },
            probe = { _, _ -> error("Unrequested check") }, select = { _, _ -> error("Unrequested switch") },
            traffic = { sample }))
        dispatcher.scheduler.runCurrent()
        runtime.journal.record(BoostObservation("base", "automatic", "https://media.test/", "de", network, now,
            BoostOutcome.REPLY, if (count == 3) 93 else 26, revision, automaticDomain = "media.test"))
    }

    val trafficMinute: Long get() = runtime.history.record.value.periods.maxOf { it.startMs }

    fun replace() {
        now += 10_000
        attach("second-private-version", 6)
    }

    // The dashboard has acknowledged Stop. The observer has not published its final reset yet.
    fun stopBeforeFinalEvent() {
        status.value = VpnStatus.OFF
    }

    @Composable fun Dialog() {
        FolderConnectionDialog(
            FolderSource("Работа", members = members, initial = policy, autoSwap = true),
            session = FolderSession(
                folderId = "base",
                boostRuntime = runtime,
                boostSession = BoostSession("base", status.value, savedExits = saved),
            ),
            initialPage = FolderPage.BOOST,
            close = { error("Lost the sheet") },
        ) { _, _ -> error("Report is read only") }
    }

    override fun close() {
        runtime.detach()
        dispatcher.scheduler.runCurrent()
    }
}

/** A now disconnected folder. The service answered through the previous value of the first cassette only. */
fun recordPastChecks(runtime: BoostRuntime, folder: String, retired: String, retained: String, retainedJson: String) {
    val liveHash = MessageDigest.getInstance("SHA-256").digest(retainedJson.toByteArray()).joinToString("") {
        (it.toInt() and 255).toString(16).padStart(2, '0')
    }
    val network = BoostNetwork.identify("test", "Кабель")
    val now = runtime.nowMs()
    repeat(5) { number ->
        runtime.journal.record(BoostObservation(folder, "automatic", "https://media.test/", retired, network,
            now - number * 1000 - 750, BoostOutcome.REPLY, 38, "a-different-outbound", automaticDomain = "media.test"))
        runtime.journal.record(BoostObservation(folder, "automatic", "https://media.test/", retained, network,
            now - number * 1000 - 500, if (number < 3) BoostOutcome.REPLY else BoostOutcome.TIMEOUT,
            if (number < 3) 26 else null, liveHash, automaticDomain = "media.test"))
    }
}
