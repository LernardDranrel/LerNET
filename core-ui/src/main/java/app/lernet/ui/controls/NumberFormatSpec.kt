package app.lernet.ui.controls

/** Empty can inherit a configured value or mean that the real value is unknown. */
enum class BlankNumber { REQUIRED, DEFAULT, UNKNOWN }

class NumberFormatSpec(
    val range: IntRange,
    val initial: Int = range.first,
    val unit: String = "",
    val blank: BlankNumber = BlankNumber.REQUIRED,
)

class NumberPresentation(
    val enabled: Boolean = true,
    val trailingKeys: Boolean = false,
    val error: String? = null,
    val hint: String? = null,
    val emptyPrompt: String? = null,
)

/** The meter, keyboard and both step keys must agree, including for a paste outside Int range. */
internal class NumberDraft(
    val value: String,
    val format: NumberFormatSpec,
    val presentation: NumberPresentation,
    commitOnEdit: Boolean,
) {
    private val range = format.range
    private val number = value.toIntOrNull()
    private val bounded = (number ?: format.initial).coerceIn(range)
    private val valid = number != null && number in range
    private val inherited = format.blank != BlankNumber.REQUIRED && value.isEmpty()
    private val prompt = presentation.emptyPrompt?.takeIf { value.isEmpty() && !commitOnEdit && !inherited }

    val error = presentation.error ?: if (valid || inherited || prompt != null) {
        null
    } else {
        "Введите число от ${range.first} до ${range.last}"
    }
    val caption = error ?: prompt ?: presentation.hint
    val canDecrease = presentation.enabled && (number == null || number > range.first)
    val canIncrease = presentation.enabled && (number == null || number < range.last)
    val fraction = if (valid) {
        (bounded.toLong() - range.first).toFloat() / (range.last.toLong() - range.first).coerceAtLeast(1L)
    } else {
        null
    }
    val placeholder = when (format.blank) {
        BlankNumber.DEFAULT -> format.initial.toString()
        BlankNumber.UNKNOWN -> "Неизвестно"
        BlankNumber.REQUIRED -> null
    }
    val description = when {
        inherited && format.blank == BlankNumber.UNKNOWN -> "Неизвестно"
        inherited -> "По умолчанию ${format.initial}"
        else -> "От ${range.first} до ${range.last}" + if (format.unit.isBlank()) "" else " ${format.unit}"
    }

    fun step(direction: Int): String? {
        if (!presentation.enabled) return null
        val next = if (!valid && (!inherited || format.blank == BlankNumber.UNKNOWN)) {
            bounded
        } else {
            (bounded.toLong() + direction).coerceIn(range.first.toLong(), range.last.toLong()).toInt()
        }
        return next.toString().takeUnless { it == value }
    }
}
