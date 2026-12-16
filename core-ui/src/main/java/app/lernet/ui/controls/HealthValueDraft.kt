package app.lernet.ui.controls

import java.math.BigDecimal
import java.math.RoundingMode

/** Partial input is valid while typing. A step repairs a bad value before changing it. */
internal class HealthValueDraft(value: String, maximum: Int, seconds: Boolean) {
    private val limit = maximum.toBigDecimal()
    private val mask = if (seconds) DECIMAL else INTEGER
    private val number = value.takeIf(mask::matches)?.replace(',', '.')?.toBigDecimalOrNull()
    val issue = when {
        number == null || number < BigDecimal.ONE || number > limit -> "Введите число от 1 до $maximum"
        seconds && ExpertLifecycleValues.milliseconds(value, maximum * 1_000L) == null ->
            "После запятой укажите от одной до трёх цифр"
        else -> null
    }
    val progress = ((number?.toFloat() ?: 1f) - 1f).coerceIn(0f, maximum - 1f) / (maximum - 1).coerceAtLeast(1)
    val canDecrease = number == null || number > BigDecimal.ONE
    val canIncrease = number == null || number < limit

    fun accept(text: String): String? = text.trim().takeIf(mask::matches)

    fun step(direction: Int): String {
        val next = when {
            number == null || number < BigDecimal.ONE -> BigDecimal.ONE
            number > limit -> limit
            issue != null -> number.setScale(3, RoundingMode.HALF_UP).coerceIn(BigDecimal.ONE, limit)
            else -> (number + direction.toBigDecimal()).coerceIn(BigDecimal.ONE, limit)
        }
        return next.stripTrailingZeros().toPlainString()
    }

    private companion object {
        val DECIMAL = Regex("[0-9]{0,6}([.,][0-9]{0,6})?")
        val INTEGER = Regex("[0-9]{0,6}")
    }
}
