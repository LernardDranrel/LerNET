package app.lernet.engine.live

import app.lernet.config.redact.SecretRedactor

class LiveRecorder(
    private val maxLines: Int = DEFAULT_MAX_LINES,
) {
    private val lock = Any()
    var recording: Boolean = false
        private set
    private val lines = ArrayDeque<String>()

    /** A cut in this recorder, without a copy of the lines. A saturated ring still advances its cursor. */
    @ConsistentCopyVisibility
    data class Window internal constructor(val count: Int, internal val through: Long, internal val source: Any)
    private val source = Any()
    private var appended = 0L

    fun setRecording(on: Boolean) {
        synchronized(lock) { recording = on }
    }

    fun apply(reset: Boolean, rows: List<LiveConn>) {
        synchronized(lock) {
            if (!recording) return
            if (reset) {
                lines.clear()
            }
            rows.forEach { row ->
                lines.addLast(SecretRedactor.redact(LiveConnFormat.line(row)))
                appended++
                while (lines.size > maxLines) {
                    lines.removeFirst()
                }
            }
        }
    }

    fun exportText(): String = synchronized(lock) { lines.joinToString(separator = "\n") }

    fun size(): Int = synchronized(lock) { lines.size }

    fun clear() = synchronized(lock) { lines.clear() }

    fun window(): Window? = synchronized(lock) {
        if (lines.isEmpty()) null else Window(lines.size, appended, source)
    }

    /** Preserve later lines, including identical repetitions and rows added while confirmation is open. */
    fun clear(window: Window) = synchronized(lock) {
        if (window.source !== source || window.through !in 0L..appended) return@synchronized
        val later = appended - window.through
        while (lines.size > later) lines.removeFirst()
    }

    companion object {
        const val DEFAULT_MAX_LINES = 2_000
    }
}
