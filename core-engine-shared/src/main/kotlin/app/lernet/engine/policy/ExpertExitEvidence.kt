package app.lernet.engine.policy

import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyTarget

/** A channel and a standalone reference to the same folder can use different physical exits. */
private data class FolderContext(val id: String, val channel: String?)

/**
 * The native map is keyed by generated gate tags. Only its values carry library identities.
 * Never infer a selection from list size, a draft edit or the first ready member.
 */
class ExpertExitEvidence internal constructor(runtime: ExpertRuntimeState) {
    private val current = runtime.phase == ExpertSessionPhase.RUNNING &&
        runtime.tun != null &&
        runtime.appliedRevision != null &&
        runtime.appliedPolicy?.revision == runtime.appliedRevision
    private val byKey = if (current) runtime.exits.associateBy { it.key } else emptyMap()
    private val choices: Map<FolderContext, ExpertExitKey> = if (!current) {
        emptyMap()
    } else {
        buildMap {
            val native = runtime.actualFolderSelections.values.groupByContext()
            if (!runtime.capabilities.nativeHealthRecovery) {
                runtime.admittedFolderExits.groupByContext().forEach { (context, keys) ->
                    if (context !in native) keys.singleOrNull()?.let { put(context, it) }
                }
            }
            native.forEach { (context, keys) -> keys.distinct().singleOrNull()?.let { put(context, it) } }
        }
    }

    private fun Collection<ExpertExitKey>.groupByContext() = filter { it.folderId != null }
        .groupBy { FolderContext(requireNotNull(it.folderId), it.channelId) }

    fun member(folderId: String, channelId: String? = null): ExpertExitKey? =
        choices[FolderContext(folderId, channelId)]

    fun selected(key: ExpertExitKey): Boolean = key.folderId != null && member(key.folderId, key.channelId) == key

    /** First unconditional path after channel expansion and platform filtering. */
    val defaultPath: PolicyExit? = runtime.appliedProgram?.takeIf { current && it.revision == runtime.appliedRevision }
        ?.rules?.firstOrNull { it.condition.isEmpty() }?.target

    val defaultKey: ExpertExitKey? = defaultPath?.let { exit ->
        when (val target = exit.target) {
            is PolicyTarget.Profile -> ExpertExitKey(target.id, exit.channelId, exit.physicalChannelPath)
            is PolicyTarget.Folder -> member(target.id, exit.channelId)
            else -> null
        }
    }

    val defaultExit: ExpertExitState? = defaultKey?.let(byKey::get)

    /** Only an observed HTTPS response via the selected sibling covers a failed backup. */
    fun coveredBySelection(key: ExpertExitKey): Boolean {
        val chosen = member(key.folderId ?: return false, key.channelId) ?: return false
        if (key == chosen) return false
        val exit = byKey[chosen] ?: return false
        return exit.phase == ExitPhase.READY && (exit.latencyMs ?: 0L) > 0
    }

    val coveredFailures: Int = byKey.values.count { it.faulted && coveredBySelection(it.key) }
}

internal val ExpertExitState.faulted: Boolean get() = phase == ExitPhase.DEGRADED || phase == ExitPhase.FAILED

/** Only facts about the default route. A different rule may serve an individual connection. */
data class ExpertOutputReading(
    val target: PolicyTarget,
    val physical: ExpertExitKey?,
    val phase: ExitPhase?,
    val latencyMs: Long?,
    val coveredFailures: Int,
)

val ExpertRuntimeState.outputReading: ExpertOutputReading?
    get() {
        val path = evidence.defaultPath ?: return null
        val logical = path.channelPath.firstOrNull()?.let { PolicyTarget.Channel(it) } ?: path.target
        val exit = evidence.defaultExit
        return ExpertOutputReading(
            logical, exit?.key, exit?.phase,
            exit?.latencyMs?.takeIf { it > 0 && exit.phase == ExitPhase.READY && networkReason == null },
            evidence.coveredFailures,
        )
    }
