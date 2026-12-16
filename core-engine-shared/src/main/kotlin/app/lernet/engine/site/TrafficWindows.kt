package app.lernet.engine.site

/** Adjacent intervals of *starts*. Never attribute lifetime byte counters to a wall-clock interval. */
class TrafficWindows(entries: List<TrafficEntry>, val minutes: Int) {
    init {
        require(minutes in DURATIONS)
    }
    private val width = minutes * 60_000L
    private val timed = entries.filter { (it.startedAtMs ?: 0L) in 1L..253_402_300_799_999L }
    val undated = entries.size - timed.size
    val latest = timed.maxOfOrNull { it.startedAtMs!! }
    private val groups = timed.groupBy { offset(it.startedAtMs!!) }
        .mapValues { TrafficGroup("", it.value) }

    fun offset(atMs: Long): Long {
        val anchor = latest ?: return 0L
        return (anchor - atMs.coerceIn(1L, anchor)) / width
    }

    /** Empty spans cost no memory. A long break should not require hundreds of taps to cross. */
    fun older(step: Long) = groups.keys.filter { it > step }.minOrNull()
    fun newer(step: Long) = groups.keys.filter { it < step }.maxOrNull()

    fun at(step: Long): Window {
        val anchor = requireNotNull(latest)
        require(step in 0L..(anchor / width + PAGE_SIZE + 1))
        val end = anchor - step * width
        return Window(step, end - width, end, groups[step] ?: empty)
    }

    fun page(step: Long): List<Window> {
        val first = step - step % PAGE_SIZE
        return (PAGE_SIZE - 1 downTo 0).map { at(first + it) }
    }

    fun compare(step: Long, by: BreakdownBy): List<Change> {
        val earlier = at(step + 1).group.groups(by).associateBy { it.label }
        val later = at(step).group.groups(by).associateBy { it.label }
        return (earlier.keys + later.keys).map { label ->
            Change(label, earlier[label] ?: empty, later[label] ?: empty)
        }.sortedWith(
            compareByDescending<Change> { it.later.failures + it.later.silent }
                .thenByDescending { it.later.entries.size }.thenByDescending { it.earlier.entries.size }.thenBy { it.label }
        )
    }

    data class Window(val step: Long, val afterMs: Long, val untilMs: Long, val group: TrafficGroup)
    data class Change(val label: String, val earlier: TrafficGroup, val later: TrafficGroup)

    companion object {
        const val PAGE_SIZE = 12
        val DURATIONS = listOf(1, 5, 30)
        private val empty = TrafficGroup("", emptyList())
    }
}
