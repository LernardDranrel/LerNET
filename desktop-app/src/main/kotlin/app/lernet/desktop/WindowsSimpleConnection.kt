package app.lernet.desktop

import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.SessionTrail
import kotlinx.coroutines.launch

/** The applied Simple launch, rather than a later selection or edited profile. Never serialize this object. */
internal class WindowsSimpleConnection(
    val launch: WindowsLaunchSnapshot,
    val profileId: String,
    val mode: RunMode,
    val desiredSnapshot: StoredState,
    val intentGeneration: Long,
    val nativeAttempt: Long,
    val boost: BoostPlan? = null,
    val boostPause: BoostPause? = null,
) {
    val launchedAtMs = System.currentTimeMillis()
    val profile = desiredSnapshot.profiles.firstOrNull { it.id == profileId }

    // Bind names to the immutable launch, just like its per-run selector tags.
    val names = desiredSnapshot.libraryLabels().profiles
    val meterName = SessionTrail.ExitName.of(names[profileId])
    val boostNames = boost?.candidates.orEmpty().mapNotNull { item ->
        names[item.profileId]?.let { item.tag to it }
    }.toMap()
    val healthHost = HealthEndpoint.saved(desiredSnapshot.healthUrl)?.host
}

internal class WindowsSimpleRestoreLease private constructor(
    val connection: WindowsSimpleConnection,
    private val reservationGeneration: Long,
) {
    fun permitsRestore(generation: Long, saved: StoredState, ownedProcessAlive: Boolean): Boolean =
        generation == reservationGeneration && saved == connection.desiredSnapshot && !ownedProcessAlive

    companion object {
        fun capture(
            connection: WindowsSimpleConnection?,
            running: WindowsLaunchSnapshot?,
            desired: Boolean,
            generation: Long,
            reservationGeneration: Long,
            saved: StoredState
        ): WindowsSimpleRestoreLease? =
            connection?.takeIf {
                desired &&
                    running === it.launch &&
                    generation == it.intentGeneration &&
                    saved == it.desiredSnapshot &&
                    saved.selectedProfileId == it.profileId
            }?.let { WindowsSimpleRestoreLease(it, reservationGeneration) }
    }
}
