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
            value, { next ->
                val structured = next.trim().let {
                    ':' in it ||
                        '=' in it ||
                        it.count { ch -> ch == '.' } == 3 &&
                        it.all { ch -> ch in "0123456789." }
                }
                val paste = if (structured &&
                    next.length > 1 &&
                    (
                        next.length > value.length + 1 ||
                            next.length < value.length - 1 ||
                            "://" in next &&
                            "://" !in value
                        )
                ) {
                    SimulationAddress.pasted(next)
                } else {
                    null
                }
                when {
                    paste != null -> {
                        onPaste(paste)
                        note = when {
                            paste.domain != null && paste.destinationIp != null -> "Домен и IP подставлены"
                            paste.destinationPort != null -> "Адрес и порт подставлены"
                            else -> "Адрес подставлен"
                        }
                    }
                    next.length > 255 || next.any { it.isISOControl() || it in "@?#/=\\" } -> {
                        note = "Вставь один адрес без реквизитов"
                    }
                    else -> {
                        note = null
                        onChange(next)
                    }
                }
            }, Modifier.fillMaxWidth().testTag("simulation_domain"), label = { Text(label) },
            singleLine = true, enabled = enabled, isError = invalid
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
