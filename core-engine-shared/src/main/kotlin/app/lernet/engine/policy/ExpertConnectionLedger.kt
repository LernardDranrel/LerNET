package app.lernet.engine.policy

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.SecretRedactor
import app.lernet.routing.policy.NetworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One tunnel owns a bounded history. A late clear or poll must never resurrect another tunnel's rows. */
internal class ExpertConnectionLedger(
    private val mutex: Mutex,
    private val backend: ExpertRuntimeBackend,
    private val report: ExpertRuntimeReport,
    private val exits: ExpertExitRuntime,
    private val timing: ExpertRuntimeTiming,
) {
    private var nativeConnectionDroppedCount = 0L
    private var localConnectionDroppedCount = 0L
    private val clearedConnectionIds = linkedSetOf<Pair<TunIdentity?, String>>()
    private val historyMutex = Mutex()

    fun started(identity: TunIdentity, policy: NetworkPolicy): ExpertRuntimeState {
        nativeConnectionDroppedCount = 0
        localConnectionDroppedCount = 0
        clearedConnectionIds.clear()
        val state = report.value
        return state.copy(
            connections = emptyList(),
            policyHistory = ExpertPolicyHistory.Empty.acknowledged(identity, policy),
            connectionHistoryLimit = MAX_CONNECTIONS,
            historyClearing = false, historyClearIssue = null,
            historyChange = state.historyChange + 1,
            connectionHistoryTruncated = false,
            connectionDroppedCount = 0,
        )
    }

    private data class HistorySelection(
        val generation: Long,
        val owner: TunIdentity?,
        val revision: Long?,
        val keys: Set<Pair<TunIdentity?, String>>,
    )

    suspend fun clear(expected: ExpertEditorVersion?) {
        if (!historyMutex.tryLock()) return
        try {
            val selection = mutex.withLock { prepareClear(expected) } ?: return
            // Never hold the controller mutex over I/O. Stop, Apply and fresh polls may finish first.
            var acknowledged = false
            try {
                acknowledged = clearNative(selection)
            } finally {
                withContext(NonCancellable) {
                    mutex.withLock { finishClear(selection, acknowledged) }
                }
            }
        } finally {
            historyMutex.unlock()
        }
    }

    private fun prepareClear(expected: ExpertEditorVersion?): HistorySelection? {
        val state = report.value
        expected?.requireSameHistory(state)
        if (state.tun != null && state.appliedRevision == null) {
            report.value = state.copy(historyClearIssue = "Перед очисткой истории нажмите «Остановить».")
            return null
        }
        val keys = state.connections.asSequence()
            .filter { state.tun == null || it.identity != state.tun || it.active == false }
            .map { it.identity to it.id }.toSet()
        if (keys.isEmpty()) {
            // There may be an acknowledged revision and no rows after Stop,
            // or the last completed row aged out while the dialog was open.
            report.value = state.copy(
                historyClearIssue = null,
                policyHistory = state.policyHistory.afterClear(state.appliedPolicy, state.connections),
            )
            return null
        }
        report.value = state.copy(historyClearing = true, historyClearIssue = null)
        return HistorySelection(report.generation, state.tun, state.appliedRevision, keys)
    }

    private suspend fun clearNative(selection: HistorySelection): Boolean {
        val owner = selection.owner ?: return true
        val ids = selection.keys.filter { it.first == owner }.mapTo(linkedSetOf()) { it.second }
        if (ids.isEmpty()) return true
        return try {
            backend.clearClosed(owner, requireNotNull(selection.revision), ids)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed or lost acknowledgement is retryable. Never show a native error body.
            false
        }
    }

    private fun finishClear(selection: HistorySelection, acknowledged: Boolean) {
        val state = report.value.copy(historyClearing = false)
        if (selection.generation != report.generation || selection.owner != state.tun) {
            report.value = state
            return
        }
        if (!acknowledged) {
            val message = "Ядро не подтвердило очистку истории. Записи остались в списке. Повторите ещё раз."
            report.value = state.copy(historyClearIssue = message)
            report.reason(ExpertReasonLevel.WARNING, message)
            return
        }
        // Keep a bounded memory of cleared IDs, even when a fresh empty poll is
        // followed by a delayed older poll. Native IDs never repeat within a TUN.
        if (state.tun != null) {
            clearedConnectionIds.addAll(selection.keys.filter { it.first == state.tun })
            while (clearedConnectionIds.size > 2 * MAX_CONNECTIONS) clearedConnectionIds.remove(clearedConnectionIds.first())
        }
        val retained = state.connections.filterNot { (it.identity to it.id) in selection.keys }
        report.value = state.copy(
            connections = retained, historyClearIssue = null, historyChange = state.historyChange + 1,
            policyHistory = state.policyHistory.afterClear(state.appliedPolicy, retained),
        )
        report.reason(ExpertReasonLevel.INFO, "Завершённые соединения удалены из истории.")
    }

    /** Build the whole read under the controller lock. A partial poll cannot drive a rate,
     * make a live row disappear, or publish hundreds of intermediate UI states. */
    fun merge(
        updates: List<ExpertConnectionObservation>,
        history: ExpertBackendEvent.ObservationHistory? = null,
    ) {
        val state = report.value
        val tun = state.tun
        val limit = history?.limit?.coerceIn(1, MAX_CONNECTIONS) ?: state.connectionHistoryLimit
        val visible = history?.visibleFlowIds
        val batch = Batch(tun, updates, state.connections, visible)
        val rows = batch.merge(clearedConnectionIds)
        if (batch.opened > 0) note("open", batch.opened)
        val droppedBefore = droppedCount()
        if (history != null) {
            nativeConnectionDroppedCount = maxOf(nativeConnectionDroppedCount, history.droppedCount)
            batch.observeEdges(rows, exits, timing.clockMs())
        }
        val retained = retain(rows, tun, limit)
        val dropped = droppedCount()
        if (dropped > droppedBefore) note("truncated", dropped)
        report.value = state.copy(
            connections = retained,
            connectionHistoryLimit = limit,
            connectionDroppedCount = dropped,
            connectionHistoryTruncated = dropped > 0,
        )
    }

    private fun note(outcome: String, count: Number) {
        report.note(DiagEvent.FLOW_KEEP, DiagKind.EDGE, "outcome" to outcome, "code" to count.toString())
    }

    private fun droppedCount() = maxOf(localConnectionDroppedCount, nativeConnectionDroppedCount)

    private fun retain(
        rows: List<ExpertConnectionObservation>,
        tun: TunIdentity?,
        limit: Int,
    ): List<ExpertConnectionObservation> {
        if (rows.size <= limit) return rows
        localConnectionDroppedCount += rows.size - limit
        // Keep active flows even when a large burst of closed records arrives.
        val keep = rows.asSequence().filter { it.identity == tun && it.active == true }
            .take(limit).map { it.id }.toSet()
        var other = limit - keep.size
        return rows.filter { it.identity == tun && it.id in keep || other-- > 0 }
    }

    private class Batch(
        private val tun: TunIdentity?,
        private val updates: List<ExpertConnectionObservation>,
        current: List<ExpertConnectionObservation>,
        private val visible: Set<String>?,
    ) {
        private val counts = updates.groupingBy { it.id }.eachCount()
        private val previous = current.associateBy { it.identity to it.id }
        var opened = 0
            private set

        fun merge(cleared: Set<Pair<TunIdentity?, String>>): List<ExpertConnectionObservation> {
            val rows = LinkedHashMap<Pair<TunIdentity?, String>, ExpertConnectionObservation>()
            for (incoming in updates.asReversed()) {
                val key = tun to incoming.id
                val old = previous[key]
                if (key in cleared || !isVisible(incoming) || !canReplace(old, incoming)) continue
                if (old == null) opened++
                rows[key] = sanitized(old, incoming)
            }
            for ((key, old) in previous) {
                rows.getOrPut(key) { retainPrevious(old) }
            }
            return rows.values.toList()
        }

        private fun isVisible(incoming: ExpertConnectionObservation): Boolean {
            if (incoming.id.isBlank() || counts[incoming.id] != 1) return false
            if (incoming.identity != null && incoming.identity != tun) return false
            return visible == null || incoming.id in visible
        }

        private fun canReplace(old: ExpertConnectionObservation?, incoming: ExpertConnectionObservation): Boolean = when {
            old == null -> true
            old.startedAtMs != null && incoming.startedAtMs != null && old.startedAtMs != incoming.startedAtMs -> false
            old.active == false && incoming.active != false -> false
            old.lastUpdateAtMs != null && incoming.lastUpdateAtMs != null && incoming.lastUpdateAtMs < old.lastUpdateAtMs -> false
            else -> true
        }

        private fun sanitized(
            old: ExpertConnectionObservation?,
            incoming: ExpertConnectionObservation,
        ): ExpertConnectionObservation {
            // Closed rows dominate a quiet snapshot. Keep the time of the last real
            // observation and reuse the sanitized row if its final facts did not change.
            if (old != null &&
                old.active == false &&
                incoming.active == false &&
                incoming.copy(identity = tun, observedAtMs = old.observedAtMs) == old
            ) {
                return old
            }
            return incoming.copy(
                application = incoming.application?.let(SecretRedactor::redact),
                destination = SecretRedactor.redact(incoming.destination),
                decision = SecretRedactor.redact(incoming.decision),
                domain = incoming.domain?.let(SecretRedactor::redact),
                processName = incoming.processName?.let(SecretRedactor::redact),
                errorReason = incoming.errorReason?.let(SecretRedactor::redact),
                packageNames = incoming.packageNames.map(SecretRedactor::redact),
                uploadedBytes = incoming.uploadedBytes.coerceAtLeast(0),
                downloadedBytes = incoming.downloadedBytes.coerceAtLeast(0),
                identity = tun,
            )
        }

        private fun retainPrevious(old: ExpertConnectionObservation): ExpertConnectionObservation {
            if (old.identity != tun || old.active != true || visible == null) return old
            return if (old.id !in visible || (counts[old.id] ?: 0) > 1) old.copy(active = null) else old
        }

        fun observeEdges(rows: List<ExpertConnectionObservation>, exits: ExpertExitRuntime, now: Long) {
            // Match edges once after validation. Native occupancy stays authoritative after eviction.
            for (flow in rows) {
                val old = previous[flow.identity to flow.id]
                if (old?.active == true && (flow.active == false || flow.exit != old.exit)) {
                    old.exit?.let { exits.closed(it, flow.id, now) }
                }
                if (flow.active == true && (old?.active != true || flow.exit != old.exit)) {
                    flow.exit?.let { exits.traffic(it, flow.id, now) }
                }
            }
        }
    }

    companion object {
        const val MAX_CONNECTIONS = 500
    }
}
