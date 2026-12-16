package app.lernet.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.net.HopNetworkDetails
import app.lernet.engine.text.HomeWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.controls.TraceReferenceControls
import app.lernet.ui.controls.TraceRequestBar
import app.lernet.ui.controls.TraceRequestLabels
import app.lernet.ui.controls.TraceTime
import app.lernet.ui.controls.rememberTraceReferences
import app.lernet.ui.routes.RouteMapHop

internal fun hopsCount(n: Int): String {
    val word = when {
        n % 100 in 11..14 -> "узлов"
        n % 10 == 1 -> "узел"
        n % 10 in 2..4 -> "узла"
        else -> "узлов"
    }
    return "$n $word"
}

@Composable
internal fun HopJourney(trace: TraceSnapshot, server: String, onCancel: (() -> Unit)? = null, onTrace: () -> Unit) {
    var expanded by rememberSaveable(server) { mutableStateOf(false) }
    val reached = trace.outcome == TraceOutcome.REACHED
    val reduced = LocalInstrumentMotionReduced.current
    val addresses = if (trace.running || trace.outcome == TraceOutcome.NETWORK_CHANGED) {
        emptyList()
    } else {
        trace.hops.mapNotNull { it.ip }
    }
    val references = rememberTraceReferences(server, trace.finishedAt, addresses)
    val networks = trace.hops.mapNotNull { hop ->
        val recorded = HopNetworkDetails(hop.asn, hop.holder, hop.prefix, hop.ptr, hop.registeredTo)
        references.reading(hop.ip, recorded)?.let { hop.number to it }
    }.toMap()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TraceRequestBar(
            host = server,
            labels = TraceRequestLabels(
                title = HomeWords.PATH,
                notice = HomeWords.TRACE_NOTICE,
                action = if (trace.running) HomeWords.CHECKING_BUTTON else HomeWords.TRACE_CHECK,
            ),
            running = trace.running,
            start = onTrace,
            cancel = onCancel,
            enabled = server.isNotBlank(),
        )
        TraceMap(trace, server, networks)
        TraceTime(trace.finishedAt)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (trace.running && !reduced) {
                CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp)
            } else {
                Box(Modifier.size(6.dp).background(if (reached) green else desktopColors.outline, CircleShape))
            }
            Text(
                trace.message.ifBlank { "Покажет узлы на пути от устройства к серверу." }, color = muted, fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
        }
        if (trace.hops.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                InstrumentAuxKey(onClick = { expanded = !expanded }, modifier = Modifier.testTag("trace_details")) {
                    Text(if (expanded) "Свернуть узлы" else "Все узлы")
                }
            }
            TraceReferenceControls(references)
            if (expanded) {
                TraceDetails(
                    trace.hops.map { hop ->
                        val data = networks[hop.number]
                        if (data?.source == null) {
                            hop
                        } else {
                            hop.copy(
                                asn = data.asn, holder = data.displayHolder,
                                ptr = data.ptr ?: hop.ptr, prefix = data.prefix ?: hop.prefix,
                                registeredTo = data.registeredTo ?: hop.registeredTo
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun TraceMap(trace: TraceSnapshot, target: String, data: Map<Int, HopNetworkDetails>) {
    val stops = remember(trace.hops) { trace.hops.map { RouteMapHop(it.number, it.ip, it.country, it.rttMs) } }
    RouteWorldMap(stops, target = target, probing = trace.running, details = data)
}

@Composable
private fun TraceDetails(hops: List<TraceHop>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        hops.forEach { hop ->
            val facts = listOfNotNull(
                hop.ip,
                hop.ptr?.takeIf { it != hop.ip },
                hop.country?.uppercase(),
                hop.asn?.let { "AS$it" },
                hop.holder,
                hop.registeredTo?.takeIf { it != hop.holder },
                hop.prefix,
                hop.rttMs?.let { "$it мс" },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                hop.country?.let { CountryFlagIcon(it) }
                Text(
                    "${hop.number}. " + facts.joinToString(" · ").ifBlank { "Нет ответа на ICMP" },
                    color = if (hop.ip == null) muted else desktopColors.onSurface, fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun CountryFlagIcon(code: String) {
    val path = remember(code) {
        val normalized = code.lowercase()
        if (normalized.length == 2 &&
            normalized.all(Char::isLetter) &&
            TrayMark::class.java.getResource("/flags/4x3/$normalized.png") != null
        ) {
            "flags/4x3/$normalized.png"
        } else {
            null
        }
    }
    if (path != null) {
        Image(
            painter = desktopBitmap(path), contentDescription = "Флаг ${code.uppercase()}",
            modifier = Modifier.size(width = 23.dp, height = 17.dp).clip(RoundedCornerShape(2.dp)), contentScale = ContentScale.Crop
        )
    }
}
