package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.NetworkRouteSelection
import app.lernet.routing.policy.PolicyDestinationAddress
import app.lernet.routing.policy.PolicyDnsSettings

/** Once typing begins the entry method stays put, including while an octet is incomplete. */
@Composable
fun NetworkHostField(
    label: String,
    value: String,
    set: (String) -> Unit,
    options: HostOptions = HostOptions(),
    enabled: Boolean = true,
    onSubmit: (() -> Unit)? = null
) {
    val validIpv4 = PolicyDnsSettings.validIpv4(value)
    var dial by rememberSaveable { mutableStateOf(validIpv4) }
    var pending by rememberSaveable(value, enabled) { mutableStateOf(false) }
    val decimal = remember(value) { unpaddedAddress(value) }
    val showDial = dial && value.all { it in '0'..'9' || it == '.' }
    LaunchedEffect(showDial, dial) { if (dial && !showDial) dial = false }
    val issue = remember(value, options.error, options.numericOnly, options.emptyHint) {
        hostIssue(value, options.error, options.numericOnly, options.emptyHint, decimal)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HostEntryMode(label, showDial, enabled) { useDial ->
            if (useDial && !showDial && !validIpv4 && value.isNotBlank()) pending = true else dial = useDial
        }
        if (showDial) {
            DnsIpv4Field(
                value,
                set,
                enabled,
                options = Ipv4FieldOptions(label = null, fieldError = issue),
            )
        } else {
            val hint = options.emptyHint ?: if (options.numericOnly) "IPv4 или IPv6" else "Имя узла или IP"
            HostTextField(label, value, set, hint, issue, enabled, onSubmit)
        }
    }
    if (pending && enabled) {
        HostReplacement(label, value, decimal.orEmpty(), { pending = false }) {
            pending = false
            dial = true
            set(it)
        }
    }
}

private fun unpaddedAddress(raw: String): String? {
    val value = raw.trim()
    if (value.length !in 7..15 || value.any { it !in '0'..'9' && it != '.' }) return null
    return PolicyDestinationAddress.normalize(value)?.takeUnless { it == value }
}

private fun hostIssue(value: String, error: String?, numericOnly: Boolean, hint: String?, decimal: String?): String? = when {
    value.isBlank() && (hint != null || numericOnly) -> null
    numericOnly -> numericIssue(value, decimal)
    value.isBlank() -> error ?: "Укажите имя узла или IP"
    PolicyDestinationAddress.normalize(value.trim()) != null -> error
    value.contains("://") || '/' in value -> "Нужен только адрес узла, без протокола и пути"
    value.count { it == ':' } == 1 -> "Порт задаётся в отдельном поле"
    value.all { it.isDigit() || it == '.' } -> "IPv4 состоит из четырёх чисел от 0 до 255"
    else -> "Проверьте имя узла или IP. Пробелы внутри адреса недопустимы."
}

private fun numericIssue(value: String, decimal: String?): String? = when {
    decimal != null -> "Уберите нули в начале чисел. Нажмите «IPv4», чтобы проверить $decimal."
    NetworkRouteSelection.isNumericAddress(value.trim()) -> null
    else -> "Нужен IPv4 или IPv6 без порта. Имена сайтов здесь не проверяются."
}

@Composable
private fun HostEntryMode(label: String, showDial: Boolean, enabled: Boolean, changeMode: (Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labelRoom = if (label.length > 12) 337.dp else 226.dp
        val stack = maxWidth < labelRoom * LocalDensity.current.fontScale
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (stack) Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!stack) Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
                val slot = if (stack) Modifier.weight(1f) else Modifier
                InstrumentChoice(
                    !showDial,
                    { changeMode(false) },
                    { Text("Адрес") },
                    modifier = slot.testTag("host_text"),
                    enabled = enabled
                )
                InstrumentChoice(showDial, { changeMode(true) }, { Text("IPv4") }, modifier = slot.testTag("host_dial"), enabled = enabled)
            }
        }
    }
}

@Composable
private fun HostTextField(
    label: String,
    value: String,
    set: (String) -> Unit,
    placeholder: String,
    issue: String?,
    enabled: Boolean,
    onSubmit: (() -> Unit)?,
) {
    val submit = onSubmit?.takeIf { enabled && issue == null && value.isNotBlank() }
    InstrumentField(
        value,
        set,
        Modifier.fillMaxWidth().testTag("host_address")
            .semantics { contentDescription = label }.onPreviewKeyEvent {
                if (submit != null && it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)) {
                    submit()
                    true
                } else {
                    false
                }
            },
        input = FieldInput(
            enabled = enabled,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = if (onSubmit != null) ImeAction.Done else ImeAction.Default
            ),
            keyboardActions = if (onSubmit == null) {
                KeyboardActions.Default
            } else {
                KeyboardActions(onDone = { submit?.invoke() })
            },
            singleLine = true,
        ),
        content = FieldContent(placeholder = { Text(placeholder) }),
        feedback = FieldFeedback(
            isError = issue != null,
            validationMessage = issue,
            supportingText = issue?.let { { Text(it) } },
        ),
    )
}

@Composable
private fun HostReplacement(label: String, current: String, initial: String, cancel: () -> Unit, replace: (String) -> Unit) {
    var draft by rememberSaveable(current) { mutableStateOf(initial) }
    val decision = rememberDialogDecision(current)
    val back = decision.once(cancel)
    val shown = draft
    InstrumentDialog(
        back, title = { Text("Заменить адрес на IPv4") }, scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Сейчас · $current", style = MaterialTheme.typography.bodyMedium)
                DnsIpv4Field(
                    draft,
                    { draft = it },
                    true,
                    options = Ipv4FieldOptions(label = label, maxRackWidth = 424.dp),
                )
            }
        },
        dismissButton = { InstrumentAuxKey(back, Modifier.testTag("host_dial_cancel")) { Text("Отмена") } },
        confirmButton = {
            key(shown) {
                val valid = PolicyDnsSettings.validIpv4(shown)
                InstrumentCommand(
                    { if (valid && draft == shown && decision.close()) replace(shown) },
                    Modifier.testTag("host_dial_set"), enabled = valid,
                ) { Text("Заменить") }
            }
        }
    )
}
