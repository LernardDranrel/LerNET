package app.lernet.desktop

import app.lernet.engine.policy.HandshakeKey
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.update

internal class DesktopProbeTickets(liveSession: DesktopSession) {
    private val shelf = liveSession.shelf
    private val mutable = shelf.mutable
    private val probeTickets = shelf.probeTickets
    private val checks = liveSession.checks
    private val probeSequence = AtomicLong()

    fun reserve(profile: StoredProfile, endToEnd: Boolean): Long {
        val ticket = probeSequence.incrementAndGet()
        probeTickets[profile.id] = ticket
        mutable.update {
            it.copy(
                probes = it.probes + (
                    profile.id to ProbeResult(
                        message = "Ждёт очереди", checking = true,
                        tunnelMessage = ProbeResult.WAITING, serverProtocol = EndpointProbe.protocol(profile),
                        latencyIsEndToEnd = endToEnd,
                        directCheckUnavailable = !EndpointProbe.isTcp(profile),
                    )
                    )
            )
        }
        return ticket
    }

    fun requested(id: String, ticket: Long) = probeTickets[id] == ticket

    fun show(id: String, ticket: Long, probe: ProbeResult) = mutable.update { ui ->
        if (probeTickets[id] != ticket) ui else ui.copy(probes = ui.probes + (id to probe))
    }

    /**
     * Wait for a slot on the original server, checking the launch on each tick.
     * A missing key never authorizes switching to a different server's budget.
     */
    fun awaitBudget(
        profileId: String,
        ticket: Long,
        key: HandshakeKey?,
        current: () -> Boolean
    ): Boolean {
        fun show(waitMs: Long?) = mutable.update { ui ->
            val probe = ui.probes[profileId]
            if (probe != null &&
                probeTickets[profileId] == ticket
            ) {
                ui.copy(probes = ui.probes + (profileId to probe.copy(budgetWaitMs = waitMs)))
            } else {
                ui
            }
        }
        var taken = false
        while (!taken) {
            if (probeTickets[profileId] != ticket || !current()) return false
            val now = checks.elapsedMs()
            taken = key == null || checks.handshakeBudget.tryTake(key, now)
            if (!taken) {
                if (probeTickets[profileId] != ticket) return false
                val wait = checks.handshakeBudget.waitMs(checkNotNull(key), now)
                show(wait)
                try {
                    Thread.sleep(wait.coerceIn(200L, 1_000L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        }
        show(null)
        return true
    }
}

internal fun StoredProfile.handshakeKey(): HandshakeKey? =
    selectedOutbound?.singBoxJson?.let(HandshakeKey::fromOutboundJson)

internal fun StoredProfile.sameEndpoint(other: StoredProfile) =
    selectedOutbound == other.selectedOutbound && dnsJson == other.dnsJson && dnsPolicy == other.dnsPolicy
