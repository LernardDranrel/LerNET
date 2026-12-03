package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.PolicyDnsSettings

/** Once typing begins the entry method stays put, including while an octet is incomplete. */
@Composable
fun NetworkHostField(label: String, value: String, set: (String) -> Unit, error: String? = null) {
    val validIpv4 = PolicyDnsSettings.validIpv4(value)
    var dial by rememberSaveable { mutableStateOf(validIpv4) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            InstrumentChoice(!dial, { dial = false }, { Text("Адрес") })
            InstrumentChoice(dial, { dial = true }, { Text("IPv4") }, enabled = dial || validIpv4 || value.isBlank())
        }
        if (dial) DnsIpv4Field(value, set, true, label = null, fieldError = error)
        else InstrumentField(value, set, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Имя узла или IP") }, isError = error != null,
            supportingText = error?.let { { Text(it) } })
    }
}
