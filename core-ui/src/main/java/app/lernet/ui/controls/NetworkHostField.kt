package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import app.lernet.routing.policy.PolicyDestinationAddress
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.PolicyDnsSettings

/** Once typing begins the entry method stays put, including while an octet is incomplete. */
@Composable
fun NetworkHostField(label: String, value: String, set: (String) -> Unit, error: String? = null,
    numericOnly: Boolean = false, onSubmit: (() -> Unit)? = null) {
    val validIpv4 = PolicyDnsSettings.validIpv4(value)
    var dial by rememberSaveable { mutableStateOf(validIpv4) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val showDial = dial && value.all { it in '0'..'9' || it == '.' }
    LaunchedEffect(showDial, dial) { if (dial && !showDial) dial = false }
    val issue = remember(value, error, numericOnly) {
        when {
            numericOnly && value.isBlank() -> null
            numericOnly -> if (app.lernet.engine.net.observation.NetworkRouteSelection.isNumericAddress(value.trim())) null
                else "Нужен IPv4 или IPv6 без порта. Имена сайтов здесь не проверяются."
            value.isBlank() -> error ?: "Укажите имя узла или IP"
            PolicyDestinationAddress.normalize(value.trim()) != null -> error
            value.contains("://") || '/' in value -> "Нужен только адрес узла, без протокола и пути"
            value.count { it == ':' } == 1 -> "Порт задаётся в отдельном поле"
            value.all { it.isDigit() || it == '.' } -> "IPv4 состоит из четырёх чисел от 0 до 255"
            else -> "Проверьте имя узла или IP. Пробелы внутри адреса недопустимы."
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val labelRoom = if (label.length > 12) 337.dp else 226.dp
            val stack = maxWidth < labelRoom * androidx.compose.ui.platform.LocalDensity.current.fontScale
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (stack) Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!stack) Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
                    val slot = if (stack) Modifier.weight(1f) else Modifier
                    InstrumentChoice(!showDial, { dial = false }, { Text("Адрес") }, modifier = slot.testTag("host_text"))
                    InstrumentChoice(showDial, {
                        if (!showDial && !validIpv4 && value.isNotBlank()) pending = "" else dial = true
                    }, { Text("IPv4") }, modifier = slot.testTag("host_dial"))
                }
            }
        }
        if (showDial) DnsIpv4Field(value, set, true, label = null, fieldError = issue)
        else InstrumentField(value, set, Modifier.fillMaxWidth().testTag("host_address")
            .semantics { contentDescription = label }.onPreviewKeyEvent {
            if (onSubmit != null && issue == null && value.isNotBlank() && it.type == KeyEventType.KeyDown &&
                (it.key == Key.Enter || it.key == Key.NumPadEnter)) { onSubmit(); true } else false
        }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri,
                imeAction = if (onSubmit != null) ImeAction.Done else ImeAction.Default),
            keyboardActions = if (onSubmit == null) KeyboardActions.Default else KeyboardActions(onDone = {
                if (issue == null && value.isNotBlank()) onSubmit()
            }),
            placeholder = { Text(if (numericOnly) "IPv4 или IPv6" else "Имя узла или IP") }, isError = issue != null, validationMessage = issue,
            supportingText = issue?.let { { Text(it) } })
    }
    pending?.let { draft ->
        InstrumentDialog({ pending = null }, title = { Text("Заменить адрес на IPv4") }, text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Сейчас · " + value, style = MaterialTheme.typography.bodyMedium)
                DnsIpv4Field(draft, { pending = it }, true, label = label)
            }
        }, dismissButton = { InstrumentAuxKey({ pending = null }, Modifier.testTag("host_dial_cancel")) { Text("Отмена") } },
            confirmButton = { InstrumentCommand({ set(draft); dial = true; pending = null },
                Modifier.testTag("host_dial_set"), enabled = PolicyDnsSettings.validIpv4(draft)) { Text("Заменить") } })
    }
}
