package app.lernet.desktop

import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.policy.FolderMeasurements
import app.lernet.engine.policy.HandshakeKey
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Identity of the installed process and its physical network. The selected cassette may already
 * describe the next launch. Take [lock] before crossing the session/library boundary.
 */
internal class DesktopSession(
    val lock: Any,
    val shelf: DesktopShelf,
    val tunnel: WindowsBoxProcess,
    val checks: WindowsLinkChecks,
) {
    val state = shelf.state

    @Volatile var desired = false
    val expertReserved = MutableStateFlow(false)
    val generation = AtomicLong()

    @Volatile var active: WindowsSimpleConnection? = null

    @Volatile var open = true

    /** When the physical network last changed; a fresh network gets a few seconds to settle. */
    @Volatile var networkChangedAt: Long? = null

    @Volatile var currentLink: String? = null
    val proof = AtomicLong()

    @Volatile var boostNetwork: BoostNetwork? = null

    /** What background checks learned about folder backups; valid for the current network only. */
    val measurements = FolderMeasurements()

    fun wants(ticket: Long) = desired && !expertReserved.value && generation.get() == ticket

    fun ownsLaunch(sample: WindowsSimpleConnection): Boolean =
        open && active === sample && wants(sample.intentGeneration) && tunnel.captureRunningLaunch() === sample.launch

    fun ownsPath(sample: WindowsSimpleConnection, network: Long): Boolean =
        open &&
            wants(sample.intentGeneration) &&
            active === sample &&
            measurements.generation == network &&
            !state.value.waitingForNetwork &&
            tunnel.state.value.status == TunnelStatus.RUNNING &&
            tunnel.state.value.attemptId == sample.nativeAttempt

    fun running(): WindowsSimpleConnection? {
        if (state.value.changingConnection || tunnel.state.value.status != TunnelStatus.RUNNING) return null
        return synchronized(lock) {
            val connection = active ?: return@synchronized null
            connection.takeIf { desired && tunnel.captureRunningLaunch() === connection.launch }
        }
    }

    /** A delayed reply may arrive after a Wi-Fi handover. Re-read before committing it. */
    fun stillOnLink(): Boolean {
        if (state.value.waitingForNetwork) return false
        val expected = currentLink ?: return true
        return runCatching { checks.networkSignature() == expected }.getOrDefault(false)
    }

    fun activeOrRecovering(snapshot: TunnelSnapshot) = desired ||
        snapshot.status in
        setOf(TunnelStatus.STARTING, TunnelStatus.RUNNING, TunnelStatus.RECONNECTING)

    fun choiceCurrent(choice: WindowsSelection): Boolean {
        val current = tunnel.state.value
        return !expertReserved.value && choice.current(state.value.saved, generation.get(), current, activeOrRecovering(current))
    }

    fun beginCheck(profile: StoredProfile) =
        profile.selectedOutbound?.let { measurements.begin(profile.id, it) }

    fun boostPauseReason(plan: BoostPlan): String? {
        val source = shelf.boostSource ?: return BoostSource.OFF
        return source.pauseReason(plan)
    }

    private fun activeProfileKey(): HandshakeKey? {
        val installed = active?.takeIf {
            it.intentGeneration == generation.get() &&
                it.nativeAttempt == tunnel.state.value.attemptId &&
                tunnel.state.value.status == TunnelStatus.RUNNING
        }
        if (installed != null) return installed.profile?.handshakeKey()
        val saved = state.value.saved
        return saved.profiles.firstOrNull { it.id == saved.selectedProfileId }?.handshakeKey()
    }

    fun takeActiveBudget(): Boolean =
        activeProfileKey()?.let { checks.handshakeBudget.tryTake(it, checks.elapsedMs()) } ?: true

    fun activeBudgetWait(): Long =
        activeProfileKey()?.let { checks.handshakeBudget.waitMs(it, checks.elapsedMs()) } ?: 0L

    fun effectiveMode(profile: StoredProfile? = null): RunMode = DesktopRunMode.effective(
        profile?.modeOverride ?: state.value.saved.mode, WindowsElevation.isElevated,
    )

    internal fun runningMode(): RunMode? = synchronized(lock) {
        active?.takeIf {
            desired &&
                (
                    it.intentGeneration == generation.get() ||
                        state.value.recoveryPending
                    )
        }?.mode
    }

    /** Prefer the immutable launch while it owns the tunnel. Editing a cassette may only change the next attempt. */
    internal fun traceHost(saved: StoredState, runningId: String?): String {
        if (runningId == null) return saved.traceHost(null)
        val launch = synchronized(lock) {
            active?.takeIf { it.profileId == runningId && tunnel.captureRunningLaunch() === it.launch }
        }
        return (launch?.desiredSnapshot ?: saved).traceHost(runningId)
    }

    internal fun runningHealthUrl(): String? = synchronized(lock) {
        active?.takeIf {
            desired &&
                it.intentGeneration == generation.get() &&
                tunnel.captureRunningLaunch() === it.launch
        }?.desiredSnapshot?.healthUrl
    }

    fun runningProfileId(): String? = running()?.profileId

    /** Report only a running VPN whose profile/settings still match the applied launch. */
    fun connectedVpnProfileId(): String? = synchronized(lock) {
        val connection = active ?: return@synchronized null
        connection.profileId.takeIf {
            connection.mode == RunMode.FULL_VPN &&
                desired &&
                tunnel.captureRunningLaunch() === connection.launch &&
                generation.get() == connection.intentGeneration &&
                state.value.saved == connection.desiredSnapshot
        }
    }
}
