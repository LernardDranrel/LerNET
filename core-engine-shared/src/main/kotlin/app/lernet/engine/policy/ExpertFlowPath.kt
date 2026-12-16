package app.lernet.engine.policy

/** Decision for a recorded connection. A selector tag alone is not a physical exit. */
enum class ExpertFlowPath(val title: String) {
    DIRECT("Напрямую"),
    FALLBACK("Напрямую по разрешённому резервному пути"),
    BLOCK("Заблокировано"),
    EXIT("Через настроенный выход"),
    OTHER("Через другой выход"),
    UNKNOWN("Решение не передано ядром");

    companion object {
        fun read(state: String?, tag: String?, member: ExpertExitKey?, reason: String? = null): ExpertFlowPath = when {
            state == "blocked" || state == "rejected" || tag == "block" || tag == "reject" -> BLOCK
            tag == "direct" && reason == "direct_fallback" -> FALLBACK
            tag == "direct" -> DIRECT
            tag.isNullOrBlank() -> UNKNOWN
            member != null -> EXIT
            else -> OTHER
        }
    }
}
