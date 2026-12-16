package app.lernet.ui.controls

import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.PultStatus

class ExpertConsoleState(
    val status: PultStatus,
    val health: ExpertTunnelHealth,
    val checked: Boolean,
    val enabled: Boolean,
    val runningSinceEpochMs: Long?,
    val statusText: String = ExpertPult.headline(status),
    val statusHint: String? = null,
)
