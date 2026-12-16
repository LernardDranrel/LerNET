package app.lernet.engine.expert

import app.lernet.config.net.AppTraffic
import app.lernet.engine.policy.TunIdentity
import java.util.concurrent.atomic.AtomicReference

/**
 * One per start. A VpnService callback may be queued before stop but delivered after a
 * successful replacement. It can only mark its own lease. A missing TUN is not an ACK.
 */
internal class ExpertServiceLoss {
    private enum class State { CLEAR, PENDING, REPORTED }

    val handover = AppTraffic.Handover()
    private val state = AtomicReference(State.CLEAR)
    val failed: Boolean get() = state.get() != State.CLEAR
    val reported: Boolean get() = state.get() == State.REPORTED

    fun mark() {
        state.compareAndSet(State.CLEAR, State.PENDING)
        handover.interrupt()
    }

    fun claim(identity: TunIdentity?, active: ExpertServiceLoss, stopping: Boolean): TunIdentity? {
        if (identity == null || this !== active || stopping) return null
        return identity.takeIf { state.compareAndSet(State.PENDING, State.REPORTED) }
    }
}
