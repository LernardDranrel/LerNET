package app.lernet.ui.controls

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.SimulationAddress
import kotlin.math.abs
import kotlinx.coroutines.delay

@Composable
fun SimulationAddressField(
    value: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    label: String,
    onPaste: (PolicySimulationInput) -> Unit,
) {
    var note by remember(enabled) { mutableStateOf<String?>(null) }
    LaunchedEffect(note) {
        if (note != null) {
            delay(4_000)
            note = null
        }
    }
    val invalid = !SimulationAddress.domain(value)
    Column(Modifier.fillMaxWidth()) {
        InstrumentField(
            value,
            { next ->
                val paste = pastedAddress(value, next)
                when {
                    paste != null -> {
                        onPaste(paste)
                        note = paste.description()
                    }
                    next.length > 255 || next.any { it.isISOControl() || it in "@?#/=\\" } -> {
                        note = "Вставь один адрес без реквизитов"
                    }
                    else -> {
                        note = null
                        onChange(next)
                    }
                }
            },
            Modifier.fillMaxWidth().testTag("simulation_domain"),
            input = FieldInput(enabled = enabled, singleLine = true),
            content = FieldContent(label = { Text(label) }),
            feedback = FieldFeedback(isError = invalid),
        )
        if (invalid) {
            Text(
                "Укажи одно имя сайта. Для IP есть отдельное поле.", color = LightGuide.problem,
                style = MaterialTheme.typography.bodySmall
            )
        } else if (enabled && note != null) {
            Text(
                note.orEmpty(), color = LightGuide.accent,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun PolicySimulationInput.description() = when {
    domain != null && destinationIp != null -> "Домен и IP подставлены"
    destinationPort != null -> "Адрес и порт подставлены"
    else -> "Адрес подставлен"
}

internal fun pastedAddress(previous: String, next: String): PolicySimulationInput? {
    val input = next.trim()
    val ipv4 = input.count { it == '.' } == 3 && input.all { it in "0123456789." }
    val structured = ipv4 || ':' in input || '=' in input
    val replaced = abs(next.length - previous.length) > 1 || ("://" in next && "://" !in previous)
    return if (structured && next.length > 1 && replaced) SimulationAddress.pasted(next) else null
}
