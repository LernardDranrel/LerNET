package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.text.ExpertWords

/** Shows local address and route evidence without using the reachability lamp of a VPN exit. */
@Composable
fun DirectFamilyPanel(facts: ExpertDirectNetworkFacts, modifier: Modifier = Modifier) {
    var open by rememberSaveable(facts.networkEpoch, facts.source) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InstrumentAuxKey(
            { open = !open },
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("expert_tunnel_details").semantics { stateDescription = if (open) "Развёрнуто" else "Свёрнуто" }
        ) {
            Text(if (open) ExpertWords.HIDE_FAMILIES else ExpertWords.FAMILIES)
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().instrumentGlass().padding(12.dp).testTag("direct_families"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                facts.interfaceName?.let { name ->
                    Text("Основной интерфейс · $name", style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
                }
                DirectFamilyRow(facts, false)
                DirectFamilyRow(facts, true)
                Text(ExpertWords.directEvidence(facts), style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
            }
        }
    }
}

@Composable
private fun DirectFamilyRow(facts: ExpertDirectNetworkFacts, ipv6: Boolean) {
    val route = if (ipv6) facts.ipv6 else facts.ipv4
    val hasAddress = if (ipv6) facts.sourceIpv6 else facts.sourceIpv4
    val tone = when (facts.source) {
        "platform_underlay_addresses" -> when (hasAddress) {
            true -> LightGuide.accent
            false -> LightGuide.warning
            null -> LightGuide.muted
        }
        "windows_routes" -> when (route) {
            DirectFamilyAvailability.AVAILABLE -> LightGuide.accent
            DirectFamilyAvailability.UNAVAILABLE, DirectFamilyAvailability.LIMITED -> LightGuide.warning
            DirectFamilyAvailability.UNKNOWN -> LightGuide.muted
        }
        else -> LightGuide.muted
    }
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        InstrumentLamp(tone)
        Text(if (ipv6) "IPv6" else "IPv4", color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
        Text(
            ExpertWords.directFamily(facts, ipv6), Modifier.weight(1f).testTag(if (ipv6) "direct_ipv6" else "direct_ipv4"),
            color = tone, style = MaterialTheme.typography.bodyMedium
        )
    }
}
