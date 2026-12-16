package app.lernet.ui.controls

import app.lernet.engine.text.JournalWords

/** Match raw fields, never a translated substring or a profile currently using the same tag. */
class JournalRelation private constructor(private val field: Field, private val raw: String) {
    private enum class Field(val label: String) {
        ADDRESS("Адрес"),
        UID("UID"),
        PROGRAM("Программа"),
        RULE("Правило"),
        EXIT("Имя выхода"),
    }
    internal val tag get() = field.name.lowercase()
    internal val label get() = field.label
    internal val value get() = if (field == Field.RULE) JournalWords.kernel(raw) else raw
    fun matches(fields: List<JournalRelation>): Boolean = fields.any {
        field == it.field && raw.equals(it.raw, ignoreCase = field == Field.ADDRESS || field == Field.PROGRAM)
    }

    companion object {
        fun fields(
            address: String?,
            rule: String?,
            exitName: String?,
            uid: Int? = null,
            process: String? = null
        ): List<JournalRelation> = buildList {
            fun field(key: Field, value: String?) {
                if (!value.isNullOrBlank()) add(JournalRelation(key, value))
            }
            field(Field.ADDRESS, address)
            field(Field.UID, uid?.takeIf { it >= 0 }?.toString())
            field(Field.PROGRAM, process)
            field(Field.RULE, rule)
            field(Field.EXIT, exitName)
        }
    }
}
