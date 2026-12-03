package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal

@Composable
fun HealthValueField(label: String, value: String, maximum: Int, seconds: Boolean, enabled: Boolean, change: (String) -> Unit) {
    val limit = maximum.toBigDecimal()
    val number = value.replace(',', '.').toBigDecimalOrNull()
    val mask = remember(seconds) { if (seconds) Regex("[0-9]{0,2}([.,][0-9]{0,3})?") else Regex("[0-9]{0,2}") }
    fun step(direction: Int) {
        val next = ((number ?: BigDecimal.ONE) + direction.toBigDecimal()).coerceIn(BigDecimal.ONE, limit)
        change(next.stripTrailingZeros().toPlainString())
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        InstrumentIconKey({ step(-1) }, Modifier.semantics { contentDescription = "Уменьшить — $label" },
            enabled = enabled && (number == null || number > BigDecimal.ONE)) { KeyIcon(KeyGlyph.Remove) }
        InstrumentField(value, { if (mask.matches(it)) change(it) }, Modifier.weight(1f), label = { Text(label) },
            singleLine = true, readOnly = !enabled, isError = number == null || number < BigDecimal.ONE || number > limit,
            keyboardOptions = KeyboardOptions(keyboardType = if (seconds) KeyboardType.Decimal else KeyboardType.Number))
        InstrumentIconKey({ step(1) }, Modifier.semantics { contentDescription = "Увеличить — $label" },
            enabled = enabled && (number == null || number < limit)) { KeyIcon(KeyGlyph.Add) }
    }
}
