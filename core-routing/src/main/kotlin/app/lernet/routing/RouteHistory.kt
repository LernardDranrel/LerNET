package app.lernet.routing

enum class RouteStep { UNDO, REDO }

data class RouteSteps(val undo: Int = 0, val redo: Int = 0) {
    val available get() = undo > 0 || redo > 0
}

/**
 * One owner's immutable draft snapshots, in memory only. An edit that starts from another
 * revision cannot make an earlier owner's rules reachable through Undo.
 */
class RouteHistory<T : Any>(private val limit: Int = 24) {
    init {
        require(limit > 0)
    }
    private val versions = ArrayList<T>()
    private var cursor = -1

    fun steps(current: T): RouteSteps = if (current != versions.getOrNull(cursor)) {
        RouteSteps()
    } else {
        RouteSteps(cursor, versions.lastIndex - cursor)
    }

    fun record(before: T, after: T) {
        if (before == after) return
        if (before != versions.getOrNull(cursor)) {
            clear()
            versions.add(before)
            cursor = 0
        }
        while (versions.lastIndex > cursor) versions.removeAt(versions.lastIndex)
        versions.add(after)
        if (versions.size > limit + 1) versions.removeAt(0)
        cursor = versions.lastIndex
    }

    /** Automatic board coordinates captured at save time are part of the last edit. */
    fun amend(before: T, current: T) {
        if (versions.getOrNull(cursor) == before) {
            versions[cursor] = current
        } else {
            clear()
        }
    }

    fun move(current: T, step: RouteStep): T? {
        if (current != versions.getOrNull(cursor)) {
            clear()
            return null
        }
        val index = if (step == RouteStep.UNDO) cursor - 1 else cursor + 1
        val next = versions.getOrNull(index) ?: return null
        cursor = index
        return next
    }

    fun clear() {
        versions.clear()
        cursor = -1
    }
}
