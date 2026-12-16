package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.engine.text.SettingsWords
import app.lernet.routing.policy.PolicyDnsSettings
import kotlinx.coroutines.delay

@Composable
fun DirectDnsEditor(server: String, onChange: (String) -> Unit) {
    var draft by rememberSettingDraft(server, { PolicyDnsSettings.validIpv4(it) }, onChange)
    var asText by rememberSaveable { mutableStateOf(false) }
    val error = if (PolicyDnsSettings.validIpv4(draft)) null else "IPv4 — четыре числа от 0 до 255 без ведущих нулей"
    Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(SettingsWords.DIRECT_DNS, color = LightGuide.muted, style = MaterialTheme.typography.labelLarge)
        Box(Modifier.fillMaxWidth().heightIn(min = 90.dp), contentAlignment = Alignment.CenterStart) {
            if (asText) {
                InstrumentField(
                    draft,
                    { draft = it.trim() },
                    Modifier.fillMaxWidth().testTag("settings_dns_address")
                        .semantics { contentDescription = SettingsWords.DIRECT_DNS },
                    input = FieldInput(
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true,
                    ),
                    feedback = FieldFeedback(isError = error != null, supportingText = error?.let { { Text(it) } }),
                )
            } else {
                DnsIpv4Field(
                    draft,
                    { draft = it },
                    enabled = true,
                    options = Ipv4FieldOptions(
                        label = null,
                        fieldError = error,
                        maxRackWidth = 480.dp,
                        showGestureHint = false,
                    ),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("IPv4", Modifier.weight(1f), color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
            InstrumentToggleRow(
                asText,
                { asText = it },
                Modifier.testTag("settings_dns_text_mode"),
                role = Role.Checkbox,
                layout = ToggleLayout(gap = 6.dp),
            ) {
                Text("Ввести строкой", color = LightGuide.accent, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Debounce valid input while typing and commit a final valid edit when leaving the panel. */
@Composable
internal fun rememberSettingDraft(saved: String, valid: (String) -> Boolean, commit: (String) -> Unit): MutableState<String> {
    val draft = rememberSaveable(saved) { mutableStateOf(saved) }
    val flush by rememberUpdatedState {
        val value = draft.value
        if (value != saved && valid(value)) commit(value)
    }
    LaunchedEffect(draft.value, saved) {
        if (draft.value != saved && valid(draft.value)) {
            delay(700)
            flush()
        }
    }
    DisposableEffect(Unit) { onDispose { flush() } }
    return draft
}
