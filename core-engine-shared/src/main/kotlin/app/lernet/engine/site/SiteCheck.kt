package app.lernet.engine.site

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** A selected journal entry. Its timestamp and route are about the recorded flow. */
data class SiteObservation(
    val id: String,
    val address: SiteAddress,
    val route: SiteRoute,
    val exit: String?,
    val rule: String?,
    val startedAtMs: Long?,
    val upload: Long,
    val download: Long,
    /** Null when the observation ended without the closing event. */
    val open: Boolean?,
    val outboundTags: List<String> = emptyList(),
    val port: Int? = null,
    val transport: String? = null,
    val observedExit: String? = null,
) {
    /** A later journal sample can enrich one connection. IDs can be reused after a restart. */
    fun updates(previous: SiteObservation): Boolean =
        id.isNotBlank() &&
            id == previous.id &&
            address == previous.address &&
            startedAtMs != null &&
            startedAtMs > 0 &&
            startedAtMs == previous.startedAtMs &&
            port == previous.port &&
            transport.equals(previous.transport, ignoreCase = true) &&
            upload >= previous.upload &&
            download >= previous.download &&
            !(previous.open == false && open != false) &&
            this != previous
}

/** An exit is identified by its installed tag. Two tags can have the same display text. */
fun observedExitName(labels: Map<String, String>, tags: List<String>, fallback: String? = null): String? {
    var matched: String? = null
    for (tag in tags) {
        if (tag !in labels) continue
        if (matched != null && matched != tag) return null
        matched = tag
    }
    return if (matched == null) fallback else labels[matched]
}

/** Ordinary tags can be reused by the next launch. Boost candidate tags are scoped to their installed config. */
data class SiteExitNames(
    val launchedAtMs: Long,
    val mainTag: String,
    val mainName: String,
    val boostByTag: Map<String, String>,
) {
    fun apply(entry: SiteObservation): SiteObservation {
        if (entry.route != SiteRoute.VPN) return entry
        entry.observedExit?.let { return entry.copy(exit = it) }
        val fallback = mainName.takeIf {
            entry.startedAtMs?.let { it >= launchedAtMs } == true && mainTag in entry.outboundTags
        }
        // Keep the raw path only when no installed tag matched. Two distinct exits do
        // not identify a single cassette, even when the path mentioned the main tag.
        val named = observedExitName(boostByTag, entry.outboundTags, fallback ?: entry.exit)
        return if (named == entry.exit) entry else entry.copy(exit = named)
    }
}

enum class SiteCheckUnavailable {
    NO_TARGET,
    ADDRESS_WITHOUT_DOMAIN,
    LOCAL_NAME,
    NOT_CONNECTED,
    PROBE_NOT_READY,
    POLICY_UNKNOWN,
    DIRECT,
    BLOCK
}

enum class SiteCheckPhase { RUNNING, COMPLETE, STOPPED, CONTEXT_CHANGED }

data class SiteMeasurement(
    val address: SiteAddress,
    val context: SiteContext,
    val exits: List<SiteExit>,
    val readings: Map<String, SiteReading> = emptyMap(),
    val phase: SiteCheckPhase = SiteCheckPhase.RUNNING,
    val startedAtMs: Long,
    val liveStage: SiteProbeStage? = null,
)

data class SiteCheckState(
    val draft: String = "",
    val address: SiteAddress? = null,
    val invalid: Boolean = false,
    val observation: SiteObservation? = null,
    val session: SiteCheckSession? = null,
    val reserve: SiteExit? = null,
    val measured: SiteMeasurement? = null,
) {
    val enteringAddress: Boolean get() = draft.isNotBlank() && draft != address?.host

    /** Never let the repeat key address a different route from the one visible on the sockets. */
    val pastMeasurement: Boolean get() {
        val run = measured ?: return false
        val active = session ?: return true
        return run.phase == SiteCheckPhase.CONTEXT_CHANGED ||
            run.context != active.context ||
            run.exits.firstOrNull()?.id != active.primary.id ||
            run.exits.getOrNull(1)?.id != reserve?.id ||
            run.exits.any { !active.current(it.id) }
    }
    val restriction: SiteCheckUnavailable? get() {
        val target = address ?: return SiteCheckUnavailable.NO_TARGET
        if (enteringAddress) return SiteCheckUnavailable.NO_TARGET
        if (target.httpsUrl == null) {
            return if (target.isDomainName) SiteCheckUnavailable.LOCAL_NAME else SiteCheckUnavailable.ADDRESS_WITHOUT_DOMAIN
        }
        val known = observation?.route
        if (known == SiteRoute.DIRECT) return SiteCheckUnavailable.DIRECT
        if (known == SiteRoute.BLOCK) return SiteCheckUnavailable.BLOCK
        val active = session ?: return SiteCheckUnavailable.NOT_CONNECTED
        if (!active.current(active.primary.id)) return SiteCheckUnavailable.NOT_CONNECTED
        return when (val projection = active.route(target)) {
            SiteRoute.VPN -> if (active.canMeasure(target, projection)) null else SiteCheckUnavailable.PROBE_NOT_READY
            SiteRoute.DIRECT -> SiteCheckUnavailable.DIRECT
            SiteRoute.BLOCK -> SiteCheckUnavailable.BLOCK
            SiteRoute.UNKNOWN -> if (active.canMeasure(target, projection)) null else SiteCheckUnavailable.POLICY_UNKNOWN
        }
    }
}

/** Window-local check. All commands are confined to the UI scope, and cancel the single running operation. */
class SiteCheck(
    private val scope: CoroutineScope,
    observation: SiteObservation? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(
        SiteCheckState(
            observation?.address?.host.orEmpty(), observation?.address,
            observation = observation
        )
    )
    val state = mutable.asStateFlow()
    private var active: Job? = null
    private var epoch = 0L
    private var reserveChosen = false
    private var chosenId: String? = null
    private var selectedRecord = observation

    fun useSession(next: SiteCheckSession?) {
        val previous = state.value
        if (previous.session === next) return
        val compatible = previous.session?.context == next?.context && previous.session?.primary?.id == next?.primary?.id
        val preferred = if (reserveChosen) chosenId else previous.reserve?.id
        val selected = next?.reserves?.firstOrNull { it.id == preferred && next.current(it.id) }
        val measurement = previous.measured
        if (measurement?.phase == SiteCheckPhase.RUNNING && (!compatible || measurement.exits.any { next?.current(it.id) != true })) {
            cancelJob()
        }
        val updatedMeasurement = if (measurement?.phase == SiteCheckPhase.RUNNING && active == null) {
            measurement.copy(phase = SiteCheckPhase.CONTEXT_CHANGED, liveStage = null)
        } else {
            measurement
        }
        // A user who unplugged B chose one request. Preserve this across a transient loss of network.
        val reserve = if (reserveChosen) selected else selected ?: next?.reserves?.firstOrNull { next.current(it.id) }
        mutable.value = previous.copy(session = next, reserve = reserve, measured = updatedMeasurement)
    }

    fun edit(draft: String) {
        val prior = state.value
        if (prior.draft == draft) return
        cancelJob()
        mutable.value = prior.copy(
            draft = draft.take(1025), address = null,
            observation = null, invalid = false, measured = null
        )
    }

    fun applyAddress(): Boolean {
        val prior = state.value
        val address = SiteAddress.parse(prior.draft)
        if (address == null) {
            mutable.value = prior.copy(invalid = prior.draft.isNotBlank())
            return false
        }
        if (selectedRecord?.address != address) selectedRecord = null
        mutable.value = prior.copy(draft = address.host, address = address, observation = selectedRecord, invalid = false)
        return true
    }

    fun chooseObservation(entry: SiteObservation) {
        val prior = state.value
        val shown = prior.observation
        if (shown == entry) return
        val same = shown != null && entry.updates(shown) && entry.route == shown.route
        // Updating the counters in a recorded flow does not invalidate a separate HTTPS measurement.
        if (!same) cancelJob()
        selectedRecord = entry
        mutable.value = prior.copy(
            draft = entry.address.host, address = entry.address, observation = entry,
            invalid = false, measured = prior.measured.takeIf { same }
        )
    }

    fun chooseReserve(exit: SiteExit?) {
        val prior = state.value
        val session = prior.session ?: return
        if (exit != null && (exit !in session.reserves || !session.current(exit.id))) return
        reserveChosen = true
        chosenId = exit?.id
        if (prior.reserve == exit && !prior.pastMeasurement) return
        cancelJob()
        mutable.value = prior.copy(reserve = exit, measured = null)
    }

    fun useCurrentExits() {
        val prior = state.value
        if (active == null && prior.session != null && prior.pastMeasurement) mutable.value = prior.copy(measured = null)
    }

    fun start(displayed: SiteCheckState = state.value) {
        if (active != null) return
        val snapshot = state.value
        // A release from the previous frame must not authorize requests for different sockets.
        if (snapshot != displayed || snapshot.session !== displayed.session) return
        val session = snapshot.session ?: return
        val address = snapshot.address ?: return
        if (snapshot.pastMeasurement || snapshot.restriction != null) return
        val exits = listOfNotNull(session.primary, snapshot.reserve)
        if (exits.any { !session.current(it.id) }) return
        val turn = ++epoch
        val measurement = SiteMeasurement(address, session.context, exits, startedAtMs = now())
        mutable.value = snapshot.copy(measured = measurement)
        // Even a backend that replies synchronously must see the job assigned before it can finish.
        val job = scope.launch(start = CoroutineStart.LAZY) { read(turn, session, measurement) }
        active = job
        job.start()
    }

    fun stop() {
        val measurement = state.value.measured ?: return
        if (measurement.phase != SiteCheckPhase.RUNNING) return
        cancelJob()
        mutable.value = state.value.copy(measured = measurement.copy(phase = SiteCheckPhase.STOPPED, liveStage = null))
    }

    private suspend fun read(turn: Long, session: SiteCheckSession, initial: SiteMeasurement) {
        var measured = initial
        try {
            for (exit in measured.exits) {
                val reading = try {
                    readExit(turn, session, exit, measured)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    SiteReading(SiteProbeOutcome.ERROR)
                }
                if (turn != epoch) return
                if (reading.outcome == SiteProbeOutcome.UNAVAILABLE || measured.exits.any { !session.current(it.id) }) {
                    mutable.value = state.value.copy(measured = measured.copy(phase = SiteCheckPhase.CONTEXT_CHANGED))
                    return
                }
                measured = measured.copy(readings = measured.readings + (exit.id to reading))
                mutable.value = state.value.copy(measured = measured)
            }
            if (turn == epoch) mutable.value = state.value.copy(measured = measured.copy(phase = SiteCheckPhase.COMPLETE))
        } finally {
            if (turn == epoch) {
                active = null
                // A cancelled backend can finish independently of the Stop button.
                // Do not leave a flashing RUNNING stage with no job behind it.
                if (state.value.measured?.phase == SiteCheckPhase.RUNNING) {
                    mutable.value = state.value.copy(measured = measured.copy(phase = SiteCheckPhase.STOPPED, liveStage = null))
                }
            }
        }
    }

    private suspend fun readExit(
        turn: Long,
        session: SiteCheckSession,
        exit: SiteExit,
        measurement: SiteMeasurement
    ): SiteReading = coroutineScope {
        val progress = MutableStateFlow<SiteProbeStage?>(null)
        val listener = launch {
            progress.filterNotNull().collect { stage ->
                if (turn == epoch) mutable.value = state.value.copy(measured = measurement.copy(liveStage = stage))
            }
        }
        try {
            session.measure(exit.id, measurement.address) { progress.value = it }
        } finally {
            listener.cancel()
        }
    }

    private fun cancelJob() {
        ++epoch
        active?.cancel()
        active = null
    }
}
