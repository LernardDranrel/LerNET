package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.TrafficUnits

/** A missing underlay is not a failed endpoint. Resume checks automatically when it returns. */
@Composable
fun LinkWithoutNetwork(title: String) {
    LinkReading(title, HomeWords.WAIT_NETWORK)
    Text(HomeWords.WAIT_NETWORK_HINT, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The description and the reading have room to wrap independently. */
@Composable
fun LinkReading(label: String, value: String, good: Boolean = false, bad: Boolean = false) {
    val ink = when {
        good -> LightGuide.success
        bad -> LightGuide.problem
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val style = MaterialTheme.typography.bodyMedium
    val digits = style.copy(fontFeatureSettings = "tnum")
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(vertical = 7.dp)) {
        if (maxWidth < 268.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = style)
                Text(value, style = digits, color = ink)
            }
        } else {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(label, Modifier.weight(1f), style = style)
                Text(value, Modifier.weight(1.1f), style = digits, color = ink, textAlign = TextAlign.End)
            }
        }
    }
}

/** Fixed arrow positions and tabular digits keep both directions aligned across live updates. */
@Composable
fun LinkTrafficPair(label: String, up: String, down: String, spoken: String = HomeWords.pair(up, down)) {
    val style = MaterialTheme.typography.bodyMedium
    val digits = style.copy(fontFeatureSettings = "tnum")
    val pair = Modifier.clearAndSetSemantics { text = AnnotatedString(spoken) }
    val value: @Composable (Boolean, Modifier) -> Unit = { sending, modifier ->
        val ink = if (sending) sendingInk else receivingInk
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (sending) "↑" else "↓", color = ink, style = style)
            Text(if (sending) up else down, Modifier.weight(1f), style = digits, color = ink, textAlign = TextAlign.End)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(vertical = 7.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val stackValues = maxWidth < 396.dp * scale
        if (maxWidth < 214.dp * scale) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(label, style = style)
                Column(pair.fillMaxWidth()) {
                    value(true, Modifier.fillMaxWidth())
                    value(false, Modifier.fillMaxWidth())
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(label, Modifier.weight(1f), style = style)
                if (stackValues) {
                    Column(pair.weight(1.45f)) {
                        value(true, Modifier.fillMaxWidth())
                        value(false, Modifier.fillMaxWidth())
                    }
                } else {
                    Row(pair.weight(2.1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        value(true, Modifier.weight(1f))
                        value(false, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Use the very same interval as the moving traces. An interruption invalidates speed, never invents 0. */
@Composable
fun LinkTrafficReadings(
    trail: SessionTrail,
    exitId: String,
    generation: Long?,
    unavailable: String? = null,
    speedLabel: String = HomeWords.SPEED,
    totalLabel: String = HomeWords.TOTAL,
) {
    val latest by trail.latest.collectAsState()
    val point = latest?.takeIf { it.exitId == exitId && it.counters?.generation == generation }
    val fresh = point != null && freshReading(trail, point)
    val counters = point?.counters
    val up = point?.upBps
    val down = point?.downBps
    when {
        unavailable != null -> LinkReading(speedLabel, unavailable)
        !fresh || counters == null -> LinkReading(speedLabel, HomeWords.NO_COUNTERS)
        up == null || down == null -> LinkReading(speedLabel, HomeWords.WAIT_COUNTERS)
        else -> LinkTrafficPair(speedLabel, TrafficUnits.rate(up), TrafficUnits.rate(down))
    }
    val totals = counters?.takeIf { it.up > 0 || it.down > 0 }
    if (unavailable == null && fresh && totals != null) {
        HorizontalDivider()
        LinkTrafficPair(totalLabel, TrafficUnits.bytes(totals.up), TrafficUnits.bytes(totals.down))
    }
}
