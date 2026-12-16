package app.lernet.engine.policy

import app.lernet.config.redact.SecretRedactor
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy

internal data class ExpertFolderKey(val folderId: String, val channelId: String?, val channelPath: List<String>) {
    fun exit(id: String) = ExpertExitKey(id, channelId, channelPath, folderId)
    fun displayKey(): String = if (channelPath.isEmpty()) folderId else (listOf(folderId) + channelPath).joinToString("/")
}

/**
 * Per-generation measurements and folder ranking. The runtime alone performs the physical commands.
 * Mutate these readings only while holding its mutex.
 */
internal class ExpertExitHealth(
    private val timing: ExpertRuntimeTiming,
    private val report: ExpertRuntimeReport,
    private val policy: () -> NetworkPolicy,
) {
    private val clockMs = timing.clockMs
    private val nativeRecovery: Boolean get() = report.value.capabilities.nativeHealthRecovery

    // Last reply is a fact presented to the user. Selection can keep the earlier
    // healthy sample until the failure threshold and always runs on monotonic time.
    private data class ExitReading(
        val ranking: ExitHealthSample,
        val checkedAtEpochMs: Long,
        val latencyMs: Long?,
    )
    private val samples = mutableMapOf<ExpertExitKey, ExitReading>()
    private val failureCounts = mutableMapOf<ExpertExitKey, Int>()
    private val probeDue = mutableMapOf<ExpertExitKey, Long>()
    private val recoveryDue = mutableMapOf<ExpertExitKey, Long>()
    private val exitReasons = mutableMapOf<ExpertExitKey, String>()
    private val folderSelections = mutableMapOf<ExpertFolderKey, String>()
    private val recoveringFolders = mutableSetOf<ExpertFolderKey>()
    private val stability = mutableMapOf<ExpertExitKey, ExitStability>()
    private val nativeExits = linkedMapOf<ExpertExitKey, ExpertExitState>()

    val native: Map<ExpertExitKey, ExpertExitState> get() = nativeExits
    fun schedule(): ExpertProbeSchedule = timing.probeSchedule ?: ExpertProbeSchedule.fromHealth(policy().health)
    private fun probeInterval(): Long = timing.probeInterval(schedule())

    fun choose(folder: ExpertFolderKey, settings: FolderPolicy, members: List<String>): FolderExitDecision =
        FolderExitSelection.select(
            settings, members, members.mapNotNull { samples[folder.exit(it)]?.ranking }, clockMs(),
            folderSelections[folder], folder in recoveringFolders,
        ) { id -> stability[folder.exit(id)]?.history.orEmpty() }

    fun recovering(folder: ExpertFolderKey) = folderSelections[folder]?.takeIf { folder in recoveringFolders }

    fun select(folder: ExpertFolderKey, profile: String) {
        folderSelections[folder] = profile
        recoveringFolders.remove(folder)
    }

    fun selections() = folderSelections.entries.associate { (key, profileId) -> key.displayKey() to profileId }
    fun admitted() = folderSelections.entries.mapTo(linkedSetOf()) { (key, id) -> key.exit(id) }

    fun state(key: ExpertExitKey, snapshot: ExitLifecycleSnapshot) = ExpertExitState(
        key, snapshot.phase, samples[key]?.latencyMs, exitReasons[key], snapshot.activeFlows,
        snapshot.pendingFlows, samples[key]?.checkedAtEpochMs,
    )

    fun forget(key: ExpertExitKey) {
        nativeExits.remove(key)
        exitReasons.remove(key)
        forgetReading(key)
    }

    private fun forgetReading(key: ExpertExitKey) {
        probeDue.remove(key)
        samples.remove(key)
        failureCounts.remove(key)
        recoveryDue.remove(key)
    }

    fun networkChanged() {
        resetReadings()
        nativeExits.replaceAll { _, state -> state.copy(latencyMs = null, lastCheckMs = null) }
        probeDue.keys.forEach { probeDue[it] = clockMs() }
    }

    fun reset(preserveSchedule: Boolean) {
        resetReadings()
        folderSelections.clear()
        exitReasons.clear()
        if (preserveSchedule) {
            // Keep resources warm but require new evidence under the new policy.
            nativeExits.replaceAll { _, exit ->
                exit.copy(
                    latencyMs = null, lastCheckMs = null, reason = null,
                    activeFlows = 0, pendingFlows = 0, drainingFlows = 0
                )
            }
            probeDue.keys.forEach { probeDue[it] = clockMs() }
        } else {
            nativeExits.clear()
            probeDue.clear()
        }
    }

    private fun resetReadings() {
        samples.clear()
        stability.clear()
        failureCounts.clear()
        recoveryDue.clear()
        recoveringFolders.clear()
    }

    fun due(now: Long): List<ExpertExitKey> = probeDue.filterValues { it <= now }.keys.toList()

    fun reschedule(key: ExpertExitKey) {
        probeDue[key] = clockMs() + probeInterval()
    }

    fun pendingSleep(key: ExpertExitKey) {
        probeDue.remove(key)
    }

    fun finishSleep(key: ExpertExitKey, failure: Exception?) {
        nativeExits[key]?.let {
            if (failure == null) {
                recordNative(it.copy(phase = ExitPhase.SLEEPING, latencyMs = null, lastCheckMs = null, reason = null))
            } else {
                // A failed command alone is not evidence that the transport failed.
                nativeExits[key] = it.copy(reason = safeExpertMessage(failure))
                probeDue[key] = clockMs()
            }
        }
        samples.remove(key)
    }

    fun ready(key: ExpertExitKey) {
        nativeExits[key]?.let { nativeExits[key] = it.copy(phase = ExitPhase.READY, reason = null) }
    }

    fun wakeResult(key: ExpertExitKey, issue: String?) {
        if (issue == null) exitReasons.remove(key) else exitReasons[key] = issue
    }

    fun recordNative(native: ExpertExitState) {
        val degraded = native.phase == ExitPhase.READY &&
            failureCounts.getOrDefault(native.key, 0) >= schedule().failedChecksBeforeRecovery
        val localReading = if (!nativeRecovery &&
            native.phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED)
        ) {
            samples[native.key]
        } else {
            null
        }
        nativeExits[native.key] = native.copy(
            phase = if (degraded) ExitPhase.DEGRADED else native.phase,
            reason = if (degraded) exitReasons[native.key] else native.reason?.let(SecretRedactor::redact),
            latencyMs = if (localReading != null) {
                localReading.latencyMs
            } else if (degraded) {
                null
            } else {
                native.latencyMs
            },
            lastCheckMs = localReading?.checkedAtEpochMs ?: native.lastCheckMs,
        )
        if (native.phase in setOf(ExitPhase.READY, ExitPhase.DEGRADED)) {
            if (native.key !in probeDue) probeDue[native.key] = clockMs() + probeInterval()
        } else {
            forgetReading(native.key)
        }
    }

    fun needsRecovery(key: ExpertExitKey): Boolean = nativeExits[key]?.phase == ExitPhase.DEGRADED ||
        failureCounts.getOrDefault(key, 0) >= schedule().failedChecksBeforeRecovery

    fun canRetry(key: ExpertExitKey, now: Long) = now >= recoveryDue.getOrDefault(key, 0)

    /** Returns the next recovery deadline only when Kotlin should start recovery now. */
    fun update(key: ExpertExitKey, result: ExpertProbeResult, now: Long, lifecycle: ExitLifecycle?): Long? {
        val phase = nativeExits[key]?.phase ?: lifecycle?.phase
        if (phase != null && phase !in setOf(ExitPhase.READY, ExitPhase.DEGRADED)) return null
        val recoveryThreshold = schedule().failedChecksBeforeRecovery
        val failed = if (result.healthy) 0 else failureCounts.getOrDefault(key, 0) + 1
        failureCounts[key] = failed
        val cooldown = policy().folderPolicies.firstOrNull { it.folderId == key.folderId }?.cooldownMs ?: DEFAULT_COOLDOWN_MS
        val degraded = failed >= recoveryThreshold
        record(key, result, now, degraded, cooldown)
        lifecycle?.health(result.healthy || !degraded, now)
        val recheck = if (!nativeRecovery && degraded) timing.nextRecheckMs(cooldown) else null
        probeDue[key] = now + (recheck ?: probeInterval())
        refreshRecovery(key, result, failed, recoveryThreshold)
        return if (recheck != null && canRetry(key, now)) now + recheck else null
    }

    fun startedRecovery(key: ExpertExitKey, retryAt: Long) {
        recoveryDue[key] = retryAt
    }

    private fun record(key: ExpertExitKey, result: ExpertProbeResult, now: Long, degraded: Boolean, cooldown: Long) {
        if (key.folderId != null) {
            stability.getOrPut(key, ::ExitStability).record(ExitHealthSample(key.profileId, now, result.httpsLatencyMs))
        }
        val previous = samples[key]?.ranking
        val rank = if (result.healthy || degraded || previous == null) {
            ExitHealthSample(
                key.profileId, now, result.httpsLatencyMs,
                if (degraded) now + cooldown else 0,
            )
        } else {
            previous
        }
        val checkedAt = timing.wallClockMs()
        samples[key] = ExitReading(rank, checkedAt, result.httpsLatencyMs)
        nativeExits[key]?.let { status ->
            nativeExits[key] = status.copy(
                phase = if (result.healthy && status.phase == ExitPhase.DEGRADED) {
                    ExitPhase.READY
                } else if (degraded) {
                    ExitPhase.DEGRADED
                } else {
                    status.phase
                },
                latencyMs = result.httpsLatencyMs,
                lastCheckMs = if (nativeRecovery) status.lastCheckMs else checkedAt,
                reason = result.reason?.let(SecretRedactor::redact),
            )
        }
    }

    private fun refreshRecovery(key: ExpertExitKey, result: ExpertProbeResult, failed: Int, threshold: Int) {
        val folder = key.folderId?.let { ExpertFolderKey(it, key.channelId, key.channelPath) }
            ?.takeIf { folderSelections[it] == key.profileId }
        if (result.healthy) {
            exitReasons.remove(key)
            recoveryDue.remove(key)
            folder?.let(recoveringFolders::remove)
        } else {
            exitReasons[key] = result.reason?.let(SecretRedactor::redact) ?: "HTTPS через выход не получил ответ."
        }
        if (failed == threshold) {
            folder?.let(recoveringFolders::add)
            report.reason(
                ExpertReasonLevel.WARNING,
                "Выход ${key.profileId}: $failed проверки подряд не прошли. Следующий поток получит восстановление.",
            )
        }
    }

    companion object {
        private const val DEFAULT_COOLDOWN_MS = 30_000L
    }
}
