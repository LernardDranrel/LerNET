package app.lernet.engine.text

/** "Not yet closed" includes pending dials and records left behind by a stalled poll. */
enum class FlowStatus(val title: String) {
    PENDING("Подключение"),
    ACTIVE("Активно"),
    STALE("Данные устарели"),
    CLOSED("Завершено"),
    BLOCKED("Запрет по правилу"),
    REJECTED("Запрос отклонён"),
    FAILED("Сбой"),
    UNKNOWN("Состояние неизвестно");

    companion object {
        const val FRESH_MS = 6_000L

        fun fresh(observedAtMs: Long?, nowMs: Long): Boolean =
            observedAtMs != null && observedAtMs > 0 && nowMs >= observedAtMs && nowMs - observedAtMs <= FRESH_MS

        fun failed(state: String?, error: String?): Boolean =
            state != "blocked" && state != "rejected" && (state == "failed" || error != null)

        fun read(active: Boolean?, state: String?, error: String?, observedAtMs: Long?, nowMs: Long) = when {
            state == "blocked" -> BLOCKED
            state == "rejected" -> REJECTED
            failed(state, error) -> FAILED
            active == false -> CLOSED
            active == null || observedAtMs == null -> UNKNOWN
            !fresh(observedAtMs, nowMs) -> STALE
            state == "connecting" -> PENDING
            else -> ACTIVE
        }

        /** Only a native sample or close event extends the measured duration. */
        fun elapsedMs(startedAtMs: Long?, active: Boolean?, observedAtMs: Long?, closedAtMs: Long?, nowMs: Long): Long? {
            val start = startedAtMs?.takeIf { it > 0 } ?: return null
            val end = when (active) {
                true -> observedAtMs
                false -> closedAtMs
                null -> null
            } ?: return null
            return if (end in start..nowMs) end - start else null
        }

        fun longLived(startedAtMs: Long?, active: Boolean?, observedAtMs: Long?, nowMs: Long): Boolean =
            active == true && (elapsedMs(startedAtMs, active, observedAtMs, null, nowMs) ?: 0L) >= 30_000L
    }
}
