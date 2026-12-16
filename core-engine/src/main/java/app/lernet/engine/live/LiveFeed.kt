package app.lernet.engine.live

import app.lernet.config.redact.SecretRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class LiveFeed(
    private val maxRows: Int = DEFAULT_MAX_ROWS,
) {
    private val recorder = LiveRecorder()
    private val _rows = MutableStateFlow<List<LiveConn>>(emptyList())
    private val _journal = MutableStateFlow<List<LiveConn>>(emptyList())
    private var generation = 0L
    private val _recovering = MutableStateFlow(false)
    val recovering: StateFlow<Boolean> = _recovering.asStateFlow()
    private val _recording = MutableStateFlow(false)
    private val _recordedCount = MutableStateFlow(0)
    private val _recorded = MutableStateFlow<LiveRecorder.Window?>(null)

    val rows: StateFlow<List<LiveConn>> = _rows.asStateFlow()

    /** A separate, bounded view. Old records must never be used by the current health checks. */
    val journal: StateFlow<List<LiveConn>> = _journal.asStateFlow()
    val recording: StateFlow<Boolean> = _recording.asStateFlow()
    val recordedCount: StateFlow<Int> = _recordedCount.asStateFlow()
    val recorded: StateFlow<LiveRecorder.Window?> = _recorded.asStateFlow()

    @Synchronized fun beginSession() {
        endSession()
        generation++
    }

    @Synchronized fun endSession() {
        _recovering.value = false
        retireOpenRows()
    }

    /** Keep the same id namespace if a subscription is reopened without restarting the core. */
    @Synchronized fun interrupt() {
        _recovering.value = true
        retireOpenRows()
    }

    private fun retireOpenRows() {
        _rows.value = emptyList()
        _journal.value = _journal.value.map { it.unobserved() }
    }

    @Synchronized fun clearJournal(includeRecording: Boolean = false) =
        clearJournal(_journal.value.toSet(), if (includeRecording) recorder.window() else null)

    @Synchronized fun clearJournal(requests: Set<LiveConn>, recording: LiveRecorder.Window? = null) {
        _journal.value = _journal.value.filter { it.status == LiveConnStatus.OPEN || it !in requests }
        if (recording != null) {
            recorder.clear(recording)
            publishRecording()
        }
    }

    private fun publishRecording() {
        val window = recorder.window()
        _recorded.value = window
        _recordedCount.value = window?.count ?: 0
    }

    private fun LiveConn.unobserved() =
        if (status == LiveConnStatus.OPEN) copy(status = LiveConnStatus.UNOBSERVED) else this

    @Synchronized fun apply(reset: Boolean, incoming: List<LiveConn>) {
        val resuming = _recovering.value
        if (resuming && !reset) return
        _recovering.value = false
        // A reset may contain NEW and UPDATE/CLOSED for one id in the same batch.
        // Keep only its final observation, including the first frame of the journal.
        val next = merge(if (reset) emptyList() else _rows.value, incoming)
        val chronological = if (next.isNotEmpty() && next.all { it.createdAt > 0L }) {
            next.sortedBy { it.createdAt }
        } else {
            next
        }
        _rows.value = chronological.takeLast(maxRows)
        // The native reset replaces the live snapshot, not an explicit user recording.
        // IDs can be reused by the next core. Namespace them only in the user-facing feed.
        val previous = if (reset) _journal.value.map { it.unobserved() } else _journal.value
        val updates = incoming.map { it.copy(id = "$generation:${it.id}") }
        val captured = merge(previous, updates)
        _journal.value = if (captured.all { it.createdAt > 0L }) {
            captured.sortedBy { it.createdAt }.takeLast(maxRows)
        } else {
            captured.takeLast(maxRows)
        }
        // A reset on recovery describes the current baseline, not new user activity.
        if (!resuming) recorder.apply(false, incoming)
        publishRecording()
    }

    fun setRecording(on: Boolean) {
        recorder.setRecording(on)
        _recording.value = on
    }

    fun recordedText(): String = recorder.exportText()

    fun liveText(): String = _journal.value.joinToString(separator = "\n") {
        SecretRedactor.redact(LiveConnFormat.line(it))
    }

    private fun merge(current: List<LiveConn>, incoming: List<LiveConn>): List<LiveConn> {
        if (incoming.isEmpty()) return current
        val byId = current.associateBy { it.id }.toMutableMap()
        incoming.forEach { byId[it.id] = it }
        return byId.values.toList()
    }

    companion object {
        const val DEFAULT_MAX_ROWS = 80
    }
}
