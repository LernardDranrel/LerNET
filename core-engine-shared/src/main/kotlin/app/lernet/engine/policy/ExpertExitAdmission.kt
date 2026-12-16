package app.lernet.engine.policy

import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class AdmissionEpoch(val session: Long, val network: Long)

/** One deadline covers candidate selection, recovery and admission of the first user flow. */
internal class ExpertExitAdmission(
    private val runtime: ExpertExitRuntime,
    private val mutex: Mutex,
    private val report: ExpertRuntimeReport,
    private val health: ExpertExitHealth,
    private val settings: () -> PolicyExitSettings,
    private val inventory: () -> PolicyInventory,
    private val publish: () -> Unit,
) {
    suspend fun requestExit(exit: PolicyExit, flowId: String, protected: Boolean = true): ExpertExitResolution {
        require(flowId.isNotBlank())
        val stamp = mutex.withLock {
            if (report.value.phase != ExpertSessionPhase.RUNNING) {
                return ExpertExitResolution.Blocked("Общий TUN не работает.")
            }
            runtime.stamp()
        }
        val claim = FlowClaim(flowId)
        val budget = mutex.withLock { runtime.lifecyclePolicy(exit.budgetKey()).firstFlowTimeoutMs }
        return try {
            val result = withTimeoutOrNull(budget) { resolveExit(exit, claim, protected, stamp) }
            mutex.withLock {
                // A former rule's permissive fallback must never authorize a direct path in its successor.
                val valid = runtime.current(stamp)
                if (result == null || !valid) runtime.abandon(claim)
                when {
                    !valid -> ExpertExitResolution.Blocked("Пока ожидали выход, изменилась сеть или схема. Повторите соединение.")
                    result == null -> timedOut(exit.target, protected)
                    else -> result
                }
            }
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                mutex.withLock { runtime.abandon(claim) }
            }
            throw failure
        }
    }

    private fun PolicyExit.budgetKey(): ExpertExitKey = when (val choice = target) {
        is PolicyTarget.Profile -> ExpertExitKey(choice.id, channelId, physicalChannelPath)
        is PolicyTarget.Folder -> ExpertExitKey("", channelId, physicalChannelPath, choice.id)
        PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel ->
            ExpertExitKey("", channelId, physicalChannelPath)
    }

    private fun timedOut(target: PolicyTarget, protected: Boolean): ExpertExitResolution = when (target) {
        is PolicyTarget.Profile -> unavailable(target.fallback, protected)
        is PolicyTarget.Folder -> unavailable(target.fallback, protected)
        PolicyTarget.Direct -> if (protected) {
            ExpertExitResolution.Blocked("Защищённая ветка не может выйти напрямую.")
        } else {
            ExpertExitResolution.Direct
        }
        PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel ->
            ExpertExitResolution.Blocked("Время ожидания первого соединения истекло. Прямой путь не открыт.")
    }

    private suspend fun resolveExit(
        exit: PolicyExit,
        claim: FlowClaim,
        protected: Boolean,
        stamp: AdmissionEpoch,
    ): ExpertExitResolution = when (val target = exit.target) {
        PolicyTarget.Direct -> if (protected) {
            ExpertExitResolution.Blocked("Защищённая ветка не может выйти напрямую.")
        } else {
            ExpertExitResolution.Direct
        }
        PolicyTarget.Block -> ExpertExitResolution.Blocked("Ветка запрещает выход с устройства.")
        PolicyTarget.CurrentExit, is PolicyTarget.Channel -> ExpertExitResolution.Blocked("Цель не была разрешена компилятором.")
        is PolicyTarget.Profile -> {
            val key = ExpertExitKey(target.id, exit.channelId, exit.physicalChannelPath)
            if (runtime.ensureReady(key, claim, stamp)) ExpertExitResolution.Ready(key) else unavailable(target.fallback, protected)
        }
        is PolicyTarget.Folder -> {
            val key = resolveFolder(target.id, exit.channelId, exit.physicalChannelPath, claim, stamp)
            if (key != null) ExpertExitResolution.Ready(key) else unavailable(target.fallback, protected)
        }
    }

    private suspend fun resolveFolder(
        folderId: String,
        channelId: String?,
        channelPath: List<String>,
        claim: FlowClaim,
        stamp: AdmissionEpoch,
    ): ExpertExitKey? {
        val folder = ExpertFolderKey(folderId, channelId, channelPath)
        val policy = mutex.withLock { if (runtime.current(stamp)) settings().folder(folderId) else null } ?: return null
        val selected = selectFolderMember(folder, policy, stamp)
        if (selected == null) {
            mutex.withLock {
                if (runtime.current(stamp)) report.reason(ExpertReasonLevel.WARNING, "Папка $folderId: доступный выход не подтверждён.")
            }
            return null
        }
        val key = folder.exit(selected)
        if (!runtime.ensureReady(key, claim, stamp)) return null
        return mutex.withLock {
            if (!runtime.current(stamp)) return@withLock null
            health.select(folder, selected)
            publish()
            key
        }
    }

    private suspend fun selectFolderMember(
        folder: ExpertFolderKey,
        policy: FolderPolicy,
        stamp: AdmissionEpoch,
    ): String? {
        val checked = mutableSetOf<String>()
        val recovered = mutableSetOf<String>()
        while (true) {
            // Recover a failed transport once before moving the folder. A warm wake alone does not reset a dead pool.
            val retry = mutex.withLock {
                if (!runtime.current(stamp)) return null
                health.recovering(folder)?.takeIf(recovered::add)
            }
            if (retry != null) {
                checked += retry
                runtime.wakeExplicit(folder.exit(retry), stamp = stamp)
            }
            val decision = mutex.withLock {
                if (runtime.current(stamp)) {
                    health.choose(folder, policy, inventory().folderMembers[folder.folderId].orEmpty())
                } else {
                    FolderExitDecision.Unavailable
                }
            }
            when (decision) {
                is FolderExitDecision.Selected -> return decision.profileId
                is FolderExitDecision.CheckRequired -> {
                    val candidates = decision.profileIds.filter(checked::add)
                    if (candidates.isEmpty()) return null
                    checkFolderCandidates(policy, candidates, folder, stamp)
                }
                FolderExitDecision.Unavailable -> return null
            }
        }
    }

    private suspend fun checkFolderCandidates(
        policy: FolderPolicy,
        candidates: List<String>,
        folder: ExpertFolderKey,
        stamp: AdmissionEpoch,
    ) {
        val ordered = if (policy.selection == FolderSelection.PREFERRED) {
            candidates.sortedBy { if (it == policy.preferredProfileId) 0 else 1 }
        } else {
            candidates
        }
        val preferred = if (policy.selection == FolderSelection.PREFERRED) policy.preferredProfileId ?: ordered.first() else null
        for (group in ordered.chunked(MAX_PARALLEL_CANDIDATES)) {
            if (!mutex.withLock { runtime.current(stamp) }) return
            if (checkGroup(group, folder, stamp, preferred)) return
        }
    }

    private suspend fun checkGroup(
        group: List<String>,
        folder: ExpertFolderKey,
        stamp: AdmissionEpoch,
        preferred: String?,
    ): Boolean = coroutineScope {
        val results = Channel<Pair<String, Boolean>>(group.size)
        val jobs = group.map { profileId ->
            launch {
                val key = folder.exit(profileId)
                val healthy = runtime.wakeExplicit(key, stamp = stamp) &&
                    runtime.probe(key, health.schedule().candidateTimeoutMs, stamp).healthy
                results.trySend(profileId to healthy)
            }
        }
        try {
            hasHealthyCandidate(results, group.size, preferred)
        } finally {
            jobs.forEach { it.cancel() }
            results.close()
        }
    }

    private suspend fun hasHealthyCandidate(results: Channel<Pair<String, Boolean>>, count: Int, preferred: String?): Boolean {
        var found = false
        repeat(count) {
            // Once one reply is in, a stalled neighbor must not use the whole connection budget.
            val result = if (found) {
                withTimeoutOrNull(CANDIDATE_SETTLE_MS) { results.receive() } ?: return true
            } else {
                results.receive()
            }
            if (result.second) {
                if (result.first == preferred) return true
                found = true
            }
        }
        return found
    }

    private fun unavailable(fallback: UnavailableFallback, protected: Boolean): ExpertExitResolution = if (protected) {
        ExpertExitResolution.Blocked("Защищённая ветка закрыта: доступного туннеля нет, прямой путь запрещён.")
    } else {
        when (fallback) {
            UnavailableFallback.BLOCK -> ExpertExitResolution.Blocked("Доступного выхода нет. Ветка закрыта, прямой путь запрещён.")
            UnavailableFallback.DIRECT -> ExpertExitResolution.Direct
        }
    }

    companion object {
        private const val MAX_PARALLEL_CANDIDATES = 4
        private const val CANDIDATE_SETTLE_MS = 500L
    }
}
