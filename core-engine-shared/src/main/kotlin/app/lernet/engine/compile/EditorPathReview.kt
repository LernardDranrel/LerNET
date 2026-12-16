package app.lernet.engine.compile

/** One save attempt. Keep only the public readings needed for the before/after display. */
class EditorPathReview(val reasons: List<String>, fields: List<FieldView>) {
    data class Difference(val id: TruthFieldId, val before: String, val after: String)

    private val previous = publicReadings(fields)

    fun changes(fields: List<FieldView>): List<Difference> = publicReadings(fields).mapNotNull { (id, value) ->
        val old = previous[id] ?: return@mapNotNull null
        if (old == value) null else Difference(id, old, value)
    }

    private fun publicReadings(fields: List<FieldView>) = buildMap {
        for (row in fields) {
            val value = row.effectiveValue
            val allowed = when (row.id) {
                TruthFieldId.RUN_MODE -> value == "VPN" || value == "Прокси"
                TruthFieldId.USER_RULES -> value.toIntOrNull()?.let { it in 0..100_000 } == true
                TruthFieldId.OTHERWISE -> value == "Через выход" || value == "Напрямую" || value == "Блокировка"
                TruthFieldId.TUN_MTU -> value.toIntOrNull()?.let { it in 1280..9000 } == true
                TruthFieldId.LOG_LEVEL -> value in setOf("trace", "debug", "info", "warn", "error", "fatal", "panic")
                else -> false
            }
            if (allowed) put(row.id, value)
        }
    }
}
