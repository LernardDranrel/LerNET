package app.lernet.engine.policy

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

enum class EdgeLink { INACTIVE, CHECKING, LOST, HEALTHY }

private const val LOSS_DELAY_MS = 12_000L
private const val RECOVERY_MS = 4_000L

fun ExpertTunnelHealth.edgeLink(networkLost: Boolean): EdgeLink = when {
    networkLost || this == ExpertTunnelHealth.ERROR -> EdgeLink.LOST
    this == ExpertTunnelHealth.HEALTHY -> EdgeLink.HEALTHY
    this == ExpertTunnelHealth.PENDING -> EdgeLink.CHECKING
    else -> EdgeLink.INACTIVE
}

val VpnStatus.edgeLink: EdgeLink get() = when (this) {
    VpnStatus.ONLINE -> EdgeLink.HEALTHY
    VpnStatus.OFF, VpnStatus.STOPPING, VpnStatus.STOP_FAILED -> EdgeLink.INACTIVE
    VpnStatus.STARTING, VpnStatus.CHECKING -> EdgeLink.CHECKING
    else -> EdgeLink.LOST
}

data class EdgeLight(val brightness: Float, val recovering: Boolean = false) {
    val visible get() = brightness > 0f
    companion object {
        val Hidden = EdgeLight(0f)
        val Alert = EdgeLight(1f)
    }
}

private sealed interface EdgePhase {
    data object Hidden : EdgePhase
    data object Lit : EdgePhase
    data class Recovery(val since: Long) : EdgePhase
}

/** Callers supply a monotonic clock. Changes to appearance never restart a network deadline. */
@OptIn(ExperimentalCoroutinesApi::class)
fun edgeLights(
    links: Flow<EdgeLink>,
    reducedMotion: Flow<Boolean>,
    nowMs: () -> Long
): Flow<EdgeLight> = edgePhases(links, nowMs).combine(reducedMotion.distinctUntilChanged()) { phase, reduced -> phase to reduced }
    .transformLatest { (phase, reduced) ->
        when (phase) {
            EdgePhase.Hidden -> emit(EdgeLight.Hidden)
            EdgePhase.Lit -> emit(EdgeLight.Alert)
            is EdgePhase.Recovery -> recover(phase, reduced, nowMs)
        }
    }.distinctUntilChanged()

@OptIn(ExperimentalCoroutinesApi::class)
private fun edgePhases(links: Flow<EdgeLink>, nowMs: () -> Long): Flow<EdgePhase> = flow {
    var lit = false
    emitAll(
        links.distinctUntilChanged().transformLatest<EdgeLink, EdgePhase> { link ->
            when (link) {
                EdgeLink.LOST -> {
                    if (!lit) delay(LOSS_DELAY_MS)
                    lit = true
                    emit(EdgePhase.Lit)
                }
                EdgeLink.HEALTHY -> {
                    if (lit) {
                        emit(EdgePhase.Recovery(nowMs()))
                        delay(RECOVERY_MS)
                    }
                    lit = false
                    emit(EdgePhase.Hidden)
                }
                EdgeLink.INACTIVE -> {
                    lit = false
                    emit(EdgePhase.Hidden)
                }
                EdgeLink.CHECKING -> emit(if (lit) EdgePhase.Lit else EdgePhase.Hidden)
            }
        }.onStart { emit(EdgePhase.Hidden) }
    )
}

private suspend fun FlowCollector<EdgeLight>.recover(phase: EdgePhase.Recovery, reduced: Boolean, nowMs: () -> Long) {
    do {
        val elapsed = (nowMs() - phase.since).coerceIn(0L, RECOVERY_MS)
        if (elapsed == RECOVERY_MS) {
            emit(EdgeLight.Hidden)
            return
        }
        val t = elapsed.toFloat() / RECOVERY_MS
        val intensity = if (reduced) .7f else (1f - t * t * (3f - 2f * t)).coerceAtLeast(.02f)
        emit(EdgeLight(intensity, recovering = true))
        if (!reduced) delay(minOf(32L, RECOVERY_MS - elapsed))
    } while (!reduced)
}
