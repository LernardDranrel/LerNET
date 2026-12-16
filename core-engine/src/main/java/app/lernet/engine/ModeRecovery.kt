package app.lernet.engine

import app.lernet.engine.ConnectionController.Companion.ACTIVE_PROBE_TIMEOUT_MS
import app.lernet.engine.ConnectionController.Companion.REASON_RESUME
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.RestoredBoost
import app.lernet.engine.boost.prepareRestoredBoost
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.policy.PolicyEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The caller can cancel at any suspension point, including while a successful result is queued. */
internal class ModeRecovery(
    private val owner: ConnectionController,
    private val point: SimpleModeRestorePoint,
    private val stillDesired: () -> Boolean,
) {
    private var restorationEpoch: Long? = null

    suspend fun run(timeoutMs: Long): Boolean {
        var restored = false
        try {
            restored = withTimeoutOrNull(timeoutMs) {
                // A queued old Stop must finish before the restored engine can start.
                owner.native.stopJob?.join()
                startIfCurrent() && verifyRestored()
            } == true
            return restored
        } finally {
            if (!restored && restorationEpoch != null) cancelRestore()
        }
    }

    private fun requested() = stillDesired() && owner.intentEpoch == point.controllerEpoch

    private suspend fun startIfCurrent() = owner.mutex.withLock {
        if (!requested() || owner.machineState.snapshot.state != ConnectionState.DISCONNECTED) return@withLock false
        val session = point.session
        val restored = restoreBoost(session.compiledJson, session.boost, session.boostPause)
        if (!requested()) return@withLock false

        val epoch = owner.intents.next()
        restorationEpoch = epoch
        owner.intents.restoreGate = { owner.intentEpoch == epoch && stillDesired() }
        val config = session.copy(compiledJson = restored.json, boost = restored.plan, boostPause = restored.pause)
        owner.installSession(config, point.endpoint, LocalListeners.userProxy(session.compiledJson), point.activeRevision)
        owner.dispatchLocked(
            PolicyEvent.StartRequested(point.profileId, point.outboundId, point.mode, restored.json, reason = REASON_RESUME),
        )
        true
    }

    private fun ownsRestore() = stillDesired() && owner.intentEpoch == restorationEpoch

    private suspend fun verifyRestored(): Boolean {
        while (ownsRestore()) {
            val current = owner.snapshot.value
            when (current.state) {
                ConnectionState.CONNECTED -> return point.matches(current) && healthy() && ownsRestore()
                ConnectionState.FAILED, ConnectionState.DISCONNECTED -> return false
                else -> delay(25)
            }
        }
        return false
    }

    private suspend fun healthy(): Boolean {
        val session = point.session
        return owner.engine.probeOutbound(session.proxyTag ?: "proxy", session.healthUrl, ACTIVE_PROBE_TIMEOUT_MS).isSuccess
    }

    private suspend fun cancelRestore() = withContext(NonCancellable) {
        owner.mutex.withLock {
            if (owner.intentEpoch == restorationEpoch) {
                owner.intents.next()
                owner.dispatchLocked(PolicyEvent.UserDisconnect)
            }
        }
    }
}

internal suspend fun restoreBoost(json: String, plan: BoostPlan?, pause: BoostPause?): RestoredBoost =
    if (plan?.automatic == null) {
        prepareRestoredBoost(json, plan, pause)
    } else {
        withContext(Dispatchers.IO) { prepareRestoredBoost(json, plan, pause) }
    }
