package app.lernet.engine

import app.lernet.engine.policy.MachineState
import app.lernet.engine.policy.PolicyCommand
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.TunnelReachability

/**
 * Combine a policy decision with observations the reducer does not own.
 * Called from StateFlow.update, so every retained observation comes from its latest value.
 */
internal class ConnectionTransition(
    private val event: PolicyEvent,
    private val next: MachineState,
    commands: List<PolicyCommand>,
    previousReplies: Long,
) {
    private val state = next.snapshot
    private val stops = commands.any { it is PolicyCommand.StopEngine }
    private val replacesEngine = stops || commands.any { it is PolicyCommand.StartEngine }
    private val checkingAgain = commands.any { it is PolicyCommand.ProbeGroup }
    private val changedNetwork = event == PolicyEvent.NetworkChanged
    private val connected = state.state == ConnectionState.CONNECTED
    private val active = connected || state.state == ConnectionState.CONNECTING || state.state == ConnectionState.RECONNECTING
    private val verified = state.reachability == TunnelReachability.VERIFIED
    private val verifiedByTraffic = event is PolicyEvent.EngineStatus &&
        event.proxiedReplies != null &&
        event.proxiedReplies > previousReplies &&
        verified

    val clearsProposal = !next.checking || checkingAgain
    val clearsEvidence = event == PolicyEvent.TunnelVerified ||
        changedNetwork ||
        state.state == ConnectionState.DISCONNECTED ||
        state.state == ConnectionState.FAILED

    fun retryStop(previous: ConnectionSnapshot): Boolean =
        event == PolicyEvent.UserDisconnect && previous.cleanup == EngineCleanup.UNCONFIRMED && !stops

    private fun retainTunnel(previous: ConnectionSnapshot): Boolean =
        !changedNetwork && connected && state.activeOutboundId == previous.activeOutboundId && verified

    fun project(
        previous: ConnectionSnapshot,
        countersReady: Boolean,
        ticket: Long?,
        network: Long,
        online: Boolean,
        evidence: ConnectionEvidence,
        now: () -> Long,
    ): ConnectionSnapshot {
        val retain = retainTunnel(previous)
        val recovering = previous.restoringCounters && countersReady && event !is PolicyEvent.EngineStatus && !replacesEngine
        return state.copy(
            restoringCounters = recovering,
            counterGeneration = ticket.takeIf { countersReady && connected },
            uplinkBps = if (recovering) 0 else state.uplinkBps,
            downlinkBps = if (recovering) 0 else state.downlinkBps,
            runningSinceEpochMs = runningSince(previous, now),
            cleanup = if (stops || retryStop(previous)) EngineCleanup.STOPPING else previous.cleanup,
            waitingForNetwork = active && !online,
            tried = previous.tried.takeIf { retainAttempts(previous) },
            networkGeneration = network,
            reserveNotBeforeMs = previous.reserveNotBeforeMs.takeUnless { clearsProposal },
            tunnelMeasuredAt = previous.tunnelMeasuredAt.takeIf { retain },
            tunnelLatencyMs = previous.tunnelLatencyMs.takeIf { retain },
            tunnelHttpStatus = previous.tunnelHttpStatus.takeIf { retain },
            serverTcpMs = previous.serverTcpMs.takeIf { retainDial(previous) },
            channel = evidence.channel,
            sessionHost = if (active) previous.sessionHost else "",
            hopIssue = previous.hopIssue,
            hopFinishedAt = previous.hopFinishedAt,
            hops = previous.hops,
            hopHost = previous.hopHost,
            hopTimedOut = previous.hopTimedOut,
            hopChecked = previous.hopChecked,
            hopRunning = previous.hopRunning,
            pipeSilentCount = evidence.shownReplies?.unanswered ?: 0,
            pipeTunnelCount = evidence.shownReplies?.active ?: 0,
            liveReplies = evidence.shownReplies,
        )
    }

    private fun runningSince(previous: ConnectionSnapshot, now: () -> Long): Long? {
        if (!connected) return null
        return previous.runningSinceEpochMs?.takeIf {
            previous.state == ConnectionState.CONNECTED && state.activeProfileId == previous.activeProfileId
        } ?: now()
    }

    // A restart on the same dead profile is not evidence that the tunnel has recovered.
    private fun retainAttempts(previous: ConnectionSnapshot): Boolean =
        state.state != ConnectionState.DISCONNECTED &&
            event != PolicyEvent.TunnelVerified &&
            !verifiedByTraffic &&
            !changedNetwork &&
            state.activeProfileId == previous.activeProfileId

    private fun retainDial(previous: ConnectionSnapshot): Boolean =
        !changedNetwork &&
            state.activeProfileId == previous.activeProfileId &&
            state.state != ConnectionState.DISCONNECTED &&
            state.state != ConnectionState.FAILED
}
