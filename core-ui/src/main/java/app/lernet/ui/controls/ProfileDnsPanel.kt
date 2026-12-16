package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.DnsBlock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Shows the selected profile's DNS plan, including inherited resolvers. Live measurements stay in the inspector. */
@Composable
fun ProfileDnsPanel(dnsJson: String?, proxy: String, policy: DnsPolicy, directServer: String, modifier: Modifier = Modifier) {
    val plan = remember(dnsJson, proxy, policy, directServer) { DnsBlock.prepare(dnsJson, proxy, policy, directServer).dns }
    val final = (plan["final"] as? JsonPrimitive)?.contentOrNull
    val servers = remember(plan) {
        (plan["servers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .sortedByDescending { (it["tag"] as? JsonPrimitive)?.contentOrNull == final }
    }
    InstrumentPlate(modifier.testTag("profile_dns_plan")) {
        Text("DNS выбранного профиля", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 142.dp)) {
            itemsIndexed(servers) { index, server ->
                fun value(key: String) = (server[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val type = value("type")
                val host = value("server")
                val port = value("server_port").ifEmpty {
                    when (type) {
                        "tls", "quic" -> "853"
                        "https", "h3" -> "443"
                        "udp", "tcp" -> "53"
                        else -> ""
                    }
                }
                HorizontalDivider(color = LightGuide.outlineMuted)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (value("tag") == final) "Основной DNS" else value("tag").ifBlank { "Сервер ${index + 1}" },
                            color = LightGuide.ink
                        )
                        if (host.isNotEmpty()) Text(host, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                    }
                    Text(
                        listOf(type.uppercase(), port).filter(String::isNotEmpty).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = LightGuide.phosphor
                    )
                }
            }
        }
    }
}
