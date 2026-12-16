package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.ui.controls.ExpertLifecycleValues.milliseconds
import app.lernet.ui.controls.ExpertLifecycleValues.seconds

/** The submit key and the rendered values read the exact same draft, even mid-keystroke. */
class ExitTimingDraft(private val original: ExitLifecyclePolicy) {
    var cold by mutableStateOf(original.coldStart)
    var idle by mutableStateOf(seconds(original.idleTimeoutMs))
    var first by mutableStateOf(seconds(original.firstFlowTimeoutMs))
    var start by mutableStateOf(seconds(original.startupTimeoutMs))
    var pending by mutableStateOf(original.maxPendingFlows.toString())
    var expanded by mutableStateOf(false)

    val modified get() = cold != original.coldStart ||
        idle != seconds(original.idleTimeoutMs) ||
        first != seconds(original.firstFlowTimeoutMs) ||
        start != seconds(original.startupTimeoutMs) ||
        pending != original.maxPendingFlows.toString()

    private val pendingLimit get() = pending.toIntOrNull()?.takeIf { it in 1..1_000 }
    private val firstLimit get() = milliseconds(first, 45_000)
    private val startLimit get() = milliseconds(start, 45_000)
    val invalidQueue get() = firstLimit == null || startLimit == null || pendingLimit == null

    fun value(): ExitLifecyclePolicy? {
        val sleep = if (cold) milliseconds(idle, 86_400_000) else original.idleTimeoutMs
        val wait = firstLimit
        val boot = startLimit
        val size = pendingLimit
        if (sleep == null || wait == null || boot == null || size == null) return null
        return original.copy(
            coldStart = cold, idleTimeoutMs = sleep, firstFlowTimeoutMs = wait,
            startupTimeoutMs = boot, maxPendingFlows = size
        )
    }

    fun resetQueue() {
        val defaults = ExitLifecyclePolicy()
        first = seconds(defaults.firstFlowTimeoutMs)
        start = seconds(defaults.startupTimeoutMs)
        pending = defaults.maxPendingFlows.toString()
    }
}

@Composable
fun rememberExitTiming(initial: ExitLifecyclePolicy, owner: String = ""): ExitTimingDraft {
    val saver = remember(initial) {
        listSaver<ExitTimingDraft, String>(
            save = { listOf(it.cold.toString(), it.idle, it.first, it.start, it.pending, it.expanded.toString()) },
            restore = { saved ->
                ExitTimingDraft(initial).apply {
                    cold = saved[0].toBoolean()
                    idle = saved[1]
                    first = saved[2]
                    start = saved[3]
                    pending = saved[4]
                    expanded = saved[5].toBoolean()
                }
            },
        )
    }
    return rememberSaveable(owner, initial, saver = saver) { ExitTimingDraft(initial) }
}
