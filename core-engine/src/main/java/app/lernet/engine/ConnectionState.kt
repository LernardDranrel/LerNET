package app.lernet.engine

import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveReplyWindow
import app.lernet.engine.net.HopStop
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    FAILED,
}

enum class EngineCleanup { NONE, STOPPING, UNCONFIRMED }

/** Identity of the Simple session seen by the user. An automatic restart can retain the epoch. */
data class SimpleModeOrigin(
    val epoch: Long,
    val profileId: String?,
    val outboundId: String?,
    val mode: RunMode,
    val state: ConnectionState,
    val cleanup: EngineCleanup,
    val runningSince: Long?,
    val attempt: Long? = null,
) {
    val idle: Boolean get() = state == ConnectionState.DISCONNECTED && cleanup == EngineCleanup.NONE
}

fun ConnectionSnapshot.modeSwitchOrigin(epoch: Long) = SimpleModeOrigin(
    epoch, activeProfileId, activeOutboundId, mode, state, cleanup, runningSinceEpochMs, counterGeneration,
)

/** A check or a route restart belongs to one launch on one underlying network. */
data class SimplePathOrigin(val session: SimpleModeOrigin, val network: Long, val waiting: Boolean) {
    val live: Boolean get() = session.state == ConnectionState.CONNECTED &&
        session.attempt != null &&
        session.cleanup == EngineCleanup.NONE &&
        !waiting
}

fun ConnectionSnapshot.pathOrigin(epoch: Long) =
    SimplePathOrigin(modeSwitchOrigin(epoch), networkGeneration, waitingForNetwork)

enum class HopIssue { CANCELLED, NETWORK_CHANGED, RESOLUTION_FAILED, UNAVAILABLE, UNREACHABLE }

data class FailoverBanner(
    val fromName: String,
    val toName: String,
    val groupName: String,
    val selectionWriteFailed: Boolean = false,
)

data class ConnectionSnapshot(
    val state: ConnectionState,
    val cause: ConnectionCause?,
    val mode: RunMode,
    val activeProfileId: String?,
    val activeOutboundId: String?,
    val attempt: Int,
    val banner: FailoverBanner?,
    val compiledJson: String?,
    val uplinkBps: Long = 0,
    val downlinkBps: Long = 0,
    val uplinkTotal: Long = 0,
    val downlinkTotal: Long = 0,
    val dnsOk: Boolean = false,
    val channel: ChannelHealth = ChannelHealth.UNKNOWN,
    val pipeSilentCount: Int = 0,
    val pipeTunnelCount: Int = 0,
    val hopHost: String = "",
    val hopTimedOut: Boolean = false,
    val hopChecked: Boolean = false,
    val hopRunning: Boolean = false,
    val hops: List<HopStop> = emptyList(),
    /** TCP setup time to the server over the underlying network; not ICMP RTT. */
    val serverTcpMs: Long? = null,
    /** No underlying network: the VPN is held and nothing is blamed on the config ([app.lernet.engine.policy.LinkJudge]). */
    val waitingForNetwork: Boolean = false,
    /** Mockup 10: configs tried while the folder had no working backup; null once a config works. */
    val tried: FailoverReport? = null,
    /** The connection is held without a restart: replies are jammed, or no server answers at all. */
    val hold: LinkHold? = null,
    /** Wall clock of the next planned look while [hold] is set; null when none is planned. */
    val nextCheckAtMs: Long? = null,
    val reachability: TunnelReachability = TunnelReachability.UNCHECKED,
    val cleanup: EngineCleanup = EngineCleanup.NONE,
    val runningSinceEpochMs: Long? = null,
    /** Independent of the socket delay and of passive replies, reset on a new path. */
    val tunnelLatencyMs: Long? = null,
    val tunnelMeasuredAt: Long? = null,
    val tunnelHttpStatus: Int? = null,
    val networkGeneration: Long = 0L,
    /** Host frozen for the active attempt. A later edit to a saved profile must not relabel its trace. */
    val sessionHost: String = "",
    val hopIssue: HopIssue? = null,
    val hopFinishedAt: Long? = null,
    val restoringCounters: Boolean = false,
    /** Present when the channel is inferred from individual active streams instead of an explicit verdict. */
    val liveReplies: LiveReplyWindow? = null,
    /** Core instance owning the current aggregate traffic counters, never a connection credential. */
    val counterGeneration: Long? = null,
    /** Monotonic time when a verified spare may next be started. The primary is still selected. */
    val reserveNotBeforeMs: Long? = null,
) {
    override fun toString(): String = "ConnectionSnapshot(state=$state, mode=$mode, attempt=$attempt)"

    /** Raw counters can change every frame. Only mature waits belong on the console. */
    val reportedChannel: ChannelHealth get() = when {
        state != ConnectionState.CONNECTED || waitingForNetwork || restoringCounters || cleanup != EngineCleanup.NONE ->
            ChannelHealth.UNKNOWN
        liveReplies != null && liveReplies.delayed > 0 -> ChannelHealth.PIPE_SILENT
        liveReplies != null && (channel == ChannelHealth.PIPE_SILENT || channel == ChannelHealth.TUNNEL_DEAD) ->
            ChannelHealth.UNKNOWN
        reachability == TunnelReachability.VERIFIED &&
            (channel == ChannelHealth.HOP_DOWN || channel == ChannelHealth.HOP_LOST || channel == ChannelHealth.DATA_STALLED) ->
            ChannelHealth.UNKNOWN
        else -> channel
    }

    val vpnStatus: VpnStatus get() = when (cleanup) {
        EngineCleanup.STOPPING -> VpnStatus.STOPPING
        EngineCleanup.UNCONFIRMED -> VpnStatus.STOP_FAILED
        EngineCleanup.NONE -> sessionStatus()
    }

    private fun sessionStatus(): VpnStatus = when (state) {
        ConnectionState.DISCONNECTED -> VpnStatus.OFF
        ConnectionState.CONNECTING -> VpnStatus.STARTING
        ConnectionState.RECONNECTING -> VpnStatus.RECONNECTING
        ConnectionState.FAILED -> VpnStatus.FAILED
        ConnectionState.CONNECTED -> when {
            reachability == TunnelReachability.RETRYING -> VpnStatus.RETRYING
            reportedChannel == ChannelHealth.TUNNEL_DEAD -> VpnStatus.NO_REPLY
            else -> VpnStatus.running(reachability)
        }
    }.withHold(hold, tried != null, waitingForNetwork, reserveNotBeforeMs != null)

    companion object {
        fun idle(mode: RunMode = RunMode.FULL_VPN): ConnectionSnapshot =
            ConnectionSnapshot(
                state = ConnectionState.DISCONNECTED,
                cause = null,
                mode = mode,
                activeProfileId = null,
                activeOutboundId = null,
                attempt = 0,
                banner = null,
                compiledJson = null,
            )
    }
}
