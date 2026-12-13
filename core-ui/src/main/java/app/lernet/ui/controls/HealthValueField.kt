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
import androidx.compose.ui.input.key.*
import androidx.compose.material3.MaterialTheme

@Composable
fun HealthValueField(label: String, value: String, maximum: Int, seconds: Boolean, enabled: Boolean, change: (String) -> Unit) {
    val limit = maximum.toBigDecimal()
    val number = value.replace(',', '.').toBigDecimalOrNull()
    val issue = if (number == null || number < BigDecimal.ONE || number > limit) "Введите число от 1 до " + maximum else null
    val progress = ((number?.toFloat() ?: 1f) - 1f).coerceIn(0f, maximum - 1f) / (maximum - 1).coerceAtLeast(1)
    val mask = remember(seconds) { if (seconds) Regex("[0-9]{0,2}([.,][0-9]{0,3})?") else Regex("[0-9]{0,2}") }
    fun step(direction: Int) {
        if (!enabled) return
        val next = when {
            number == null || number < BigDecimal.ONE -> BigDecimal.ONE
            number > limit -> limit
            else -> (number + direction.toBigDecimal()).coerceIn(BigDecimal.ONE, limit)
        }
        change(next.stripTrailingZeros().toPlainString())
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        InstrumentIconKey({ step(-1) }, Modifier.semantics { contentDescription = "Уменьшить — $label" },
            enabled = enabled && (number == null || number > BigDecimal.ONE)) { KeyIcon(KeyGlyph.Remove) }
        InstrumentField(value, { if (mask.matches(it)) change(it) }, Modifier.weight(1f)
            .semantics { contentDescription = label }.onPreviewKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) false
                else when (event.key) {
                    Key.DirectionUp -> { step(1); true }
                    Key.DirectionDown -> { step(-1); true }
                    else -> false
                }
            },
            singleLine = true, enabled = enabled, isError = issue != null, fraction = progress, validationMessage = issue,
            keyboardOptions = KeyboardOptions(keyboardType = if (seconds) KeyboardType.Decimal else KeyboardType.Number))
        InstrumentIconKey({ step(1) }, Modifier.semantics { contentDescription = "Увеличить — $label" },
            enabled = enabled && (number == null || number < limit)) { KeyIcon(KeyGlyph.Add) }
        }
        if (issue != null) Text(issue, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
    }
}
