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
    val open: Boolean,
    val outboundTags: List<String> = emptyList(),
    val port: Int? = null,
    val transport: String? = null,
)

/** Ordinary tags can be reused by the next launch. Boost candidate tags are scoped to their installed config. */
data class SiteExitNames(
    val launchedAtMs: Long,
    val mainTag: String,
    val mainName: String,
    val boostByTag: Map<String, String>,
) {
    fun apply(entry: SiteObservation): SiteObservation {
        if (entry.route != SiteRoute.VPN) return entry
        val taggedNames = entry.outboundTags.mapNotNull(boostByTag::get).distinct()
        val named = if (taggedNames.isEmpty()) mainName.takeIf {
            entry.startedAtMs?.let { it >= launchedAtMs } == true && mainTag in entry.outboundTags
        } else taggedNames.singleOrNull()
        return named?.let { entry.copy(exit = it) } ?: entry
    }
}

enum class SiteCheckUnavailable { NO_TARGET, ADDRESS_WITHOUT_DOMAIN, LOCAL_NAME, NOT_CONNECTED, PROBE_NOT_READY, POLICY_UNKNOWN, DIRECT, BLOCK }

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
    val enteringAddress: Boolean get() = address != null && draft != address.host
    val restriction: SiteCheckUnavailable? get() {
        val target = address ?: return SiteCheckUnavailable.NO_TARGET
        if (enteringAddress) return SiteCheckUnavailable.NO_TARGET
        if (target.httpsUrl == null) return if (target.isDomainName) SiteCheckUnavailable.LOCAL_NAME else SiteCheckUnavailable.ADDRESS_WITHOUT_DOMAIN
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
    private val mutable = MutableStateFlow(SiteCheckState(observation?.address?.host.orEmpty(), observation?.address,
        observation = observation))
    val state = mutable.asStateFlow()
    private var active: Job? = null
    private var epoch = 0L
    private var reserveChosen = false

    fun useSession(next: SiteCheckSession?) {
        val previous = state.value
        if (previous.session === next) return
        val compatible = previous.session?.context == next?.context
        val selected = next?.reserves?.firstOrNull { it.id == previous.reserve?.id && next.current(it.id) }
        val measurement = previous.measured
        if (measurement?.phase == SiteCheckPhase.RUNNING && (!compatible || measurement.exits.any { next?.current(it.id) != true })) {
            cancelJob()
        }
        val updatedMeasurement = if (measurement?.phase == SiteCheckPhase.RUNNING && active == null) {
            measurement.copy(phase = SiteCheckPhase.CONTEXT_CHANGED, liveStage = null)
        } else {
            measurement
        }
        val reserve = selected ?: next?.reserves?.firstOrNull { next.current(it.id) }
            .takeUnless { compatible && reserveChosen }
        if (!compatible) reserveChosen = false
        mutable.value = previous.copy(session = next, reserve = reserve, measured = updatedMeasurement)
    }

    fun edit(draft: String) {
        val prior = state.value
        if (prior.draft == draft) return
        cancelJob()
        mutable.value = prior.copy(draft = draft.take(1025), address = prior.address.takeIf { draft.isNotBlank() },
            observation = null, invalid = false, measured = null)
    }

    fun applyAddress(): Boolean {
        val prior = state.value
        val address = SiteAddress.parse(prior.draft)
        if (address == null) {
            mutable.value = prior.copy(invalid = prior.draft.isNotBlank())
            return false
        }
        mutable.value = prior.copy(draft = address.host, address = address, invalid = false)
        return true
    }

    fun chooseObservation(entry: SiteObservation) {
        cancelJob()
        mutable.value = state.value.copy(draft = entry.address.host, address = entry.address, observation = entry,
            invalid = false, measured = null)
    }

    fun chooseReserve(exit: SiteExit?) {
        val prior = state.value
        val session = prior.session ?: return
        if (exit != null && (exit !in session.reserves || !session.current(exit.id))) return
        reserveChosen = true
        if (prior.reserve == exit) return
        cancelJob()
        mutable.value = prior.copy(reserve = exit, measured = null)
    }

    fun start() {
        if (active != null) return
        val snapshot = state.value
        val session = snapshot.session ?: return
        val address = snapshot.address ?: return
        if (snapshot.restriction != null) return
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

    private suspend fun readExit(turn: Long, session: SiteCheckSession, exit: SiteExit, measurement: SiteMeasurement): SiteReading = coroutineScope {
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
