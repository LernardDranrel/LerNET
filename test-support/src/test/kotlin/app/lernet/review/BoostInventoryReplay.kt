package app.lernet.review

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostCandidate
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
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

/** A real fingerprint allows UI tests to distinguish a changed outbound from a renamed profile. */
fun savedCandidate(id: String, outbound: NormalizedOutbound): BoostCandidate {
    val bytes = MessageDigest.getInstance("SHA-256").digest(outbound.singBoxJson.toByteArray())
    val hash = bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    return BoostCandidate(id, id, null, hash, null)
}

/** One folder in which two of the five saved cassettes can actually participate. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BoostInventoryReplay : AutoCloseable {
    private val clock = StandardTestDispatcher()
    private val runtime = BoostRuntime(CoroutineScope(clock), now = { 10_000L + clock.scheduler.currentTime }, dispatcher = clock)
    private val policy = FolderConnection(boost = FolderBoost(enabled = true))
    private val labels = linkedMapOf(
        "de" to "Берлин", "nl" to "Амстердам", "empty" to "Лиссабон", "via" to "Через Берлин", "local" to "Прямой",
    )
    private val saved = linkedMapOf(
        "de" to exit(3121),
        "nl" to exit(3122),
        "via" to exit(3199, ",\"detour\":\"secret-other-hop\""),
        "local" to NormalizedOutbound("direct", "private-direct", "direct", """{"type":"direct"}"""),
    )
    private val network = BoostNetwork.identify("fixture", "Кабель")
    private val library = mutableStateOf(snapshot())
    private var source = activeSource()

    init {
        val candidates = listOf("de", "nl").map { id ->
            savedCandidate(id, saved.getValue(id))
        }
        val plan = BoostPlan("base", emptyList(), candidates, "block", true, BoostAutoPlan("main", emptyList()), labels.keys)
        val access = BoostAccess(
            { true }, { true }, { network },
            probe = { _, _ -> error("Unrequested check") },
            select = { _, _ -> error("Unrequested switch") },
            pauseReason = { source.pauseReason(plan) },
        )
        runtime.attach("lease", plan, access)
        clock.scheduler.runCurrent()
    }

    private fun snapshot() = SavedBoostExits.from(saved.toList(), { it.first }, { it.second })

    private fun activeSource() = BoostSource("base", policy.boost, saved.map { BoostMember(it.key, it.value) })

    private fun exit(port: Int, extra: String = "") = NormalizedOutbound(
        "out-$port", "private-proxy", "socks",
        """{"type":"socks","server":"private.example","server_port":$port$extra}""",
    )

    fun addReserve() = update("empty", 3123)

    fun replacePrimary() = update("de", 3124)

    private fun update(id: String, port: Int) {
        saved[id] = exit(port)
        source = activeSource()
        library.value = snapshot()
        clock.scheduler.advanceTimeBy(3_000)
        clock.scheduler.runCurrent()
    }

    @Composable
    fun Dialog() {
        FolderConnectionDialog(
            FolderSource("Работа", members = labels.toList(), initial = policy, autoSwap = true),
            session = FolderSession(
                folderId = "base",
                boostRuntime = runtime,
                boostSession = BoostSession("base", VpnStatus.ONLINE, savedExits = library.value),
            ),
            initialPage = FolderPage.BOOST,
            applyNow = { _, _ -> error("No reconnection was approved") },
            close = { error("Lost the sheet") },
            save = { _, _ -> error("Unrequested save") },
        )
    }

    override fun close() {
        runtime.detach()
        clock.scheduler.runCurrent()
    }
}
