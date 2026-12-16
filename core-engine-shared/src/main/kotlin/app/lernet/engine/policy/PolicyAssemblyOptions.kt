package app.lernet.engine.policy

import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults

/** Host inputs for one compilation. Policy revision and platform are always explicit. */
class PolicyAssemblyOptions(
    val folderSelections: Map<String, String> = emptyMap(),
    val defaults: EngineDefaults = EngineDefaults(),
    val ruleSetDirectory: String = "",
    val underlayInterface: String? = null,
    val unavailableProfileIds: Set<String> = emptySet(),
    val probeSchedule: ExpertProbeSchedule? = null,
    val probeUrl: String = ConfigAssembler.ANDROID_PROBE_URL,
)

internal class AssemblyProblem(message: String) : IllegalArgumentException(message)
