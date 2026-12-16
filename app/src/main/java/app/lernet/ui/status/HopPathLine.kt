package app.lernet.ui.status

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.HopIssue
import app.lernet.engine.net.HopCard
import app.lernet.engine.net.HopNetworkDetails
import app.lernet.engine.net.HopPath
import app.lernet.engine.net.HopSilence
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.components.InstrumentSheet
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.controls.TraceReferenceControls
import app.lernet.ui.controls.TraceRequestBar
import app.lernet.ui.controls.TraceTime
import app.lernet.ui.controls.rememberTraceReferences
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton

/** One recording feeds the map, the optional registry lookup and the searchable evidence sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HopPathLine(
    snapshot: ConnectionSnapshot,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCancel: (() -> Unit)? = null,
) {
    var sheetOpen by rememberSaveable(snapshot.hopHost, snapshot.hopFinishedAt, snapshot.hopRunning) { mutableStateOf(false) }
    val channelUp = snapshot.vpnStatus == VpnStatus.ONLINE
    val probing = snapshot.hopRunning
    val addresses = remember(snapshot.hops, probing, snapshot.hopIssue) {
        if (probing || snapshot.hopIssue == HopIssue.NETWORK_CHANGED) {
            emptyList()
        } else {
            snapshot.hops
                .filter { !it.synthetic && !it.timedOut }.mapNotNull { it.address }
        }
    }
    val references = rememberTraceReferences(snapshot.hopHost, snapshot.hopFinishedAt, addresses)
    val networks = snapshot.hops.mapIndexedNotNull { index, stop ->
        if (stop.synthetic || stop.timedOut) return@mapIndexedNotNull null
        val recorded = HopNetworkDetails(stop.asn, stop.org, stop.prefix, stop.name, stop.registeredTo)
        references.reading(stop.address, recorded)?.let { index + 1 to it }
    }.toMap()
    val rows = remember(snapshot.hops, networks) {
        snapshot.hops.mapIndexed { index, stop ->
            val info = networks[index + 1]
            if (info?.source == null) {
                stop
            } else {
                stop.copy(
                    asn = info.asn,
                    org = info.displayHolder,
                    prefix = info.prefix ?: stop.prefix,
                    name = info.ptr ?: stop.name,
                    registeredTo = info.registeredTo ?: stop.registeredTo,
                )
            }
        }
    }
    val issue = when (snapshot.hopIssue) {
        HopIssue.UNREACHABLE -> R.string.hop_unreachable
        HopIssue.NETWORK_CHANGED -> R.string.hop_old_path
        HopIssue.CANCELLED -> R.string.hop_cancelled
        HopIssue.RESOLUTION_FAILED -> R.string.hop_dns_error
        HopIssue.UNAVAILABLE -> R.string.hop_tool_error
        null -> null
    }
    val note = if (!probing && snapshot.hops.isNotEmpty() && issue == null) {
        HopPath.silence(snapshot.hops, channelUp)
    } else {
        null
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TraceRequestBar(
            host = snapshot.hopHost,
            title = stringResource(R.string.home_hop_title),
            notice = stringResource(R.string.home_hop_start_hint),
            action = stringResource(if (probing) R.string.home_hop_checking else R.string.home_hop_check),
            running = probing,
            start = onRefresh,
            cancel = onCancel,
            enabled = enabled,
        )
        val mapped = remember(snapshot.hops) {
            snapshot.hops.mapIndexed { i, hop ->
                RouteMapHop(i + 1, hop.address.takeUnless { hop.timedOut }, hop.country, hop.rttMs, hop.synthetic)
            }
        }
        RouteWorldMap(mapped, target = snapshot.hopHost, probing = probing, details = networks)
        TraceTime(snapshot.hopFinishedAt)
        if (issue != null) {
            Text(
                stringResource(issue), style = MaterialTheme.typography.bodyMedium,
                color = if (snapshot.hopIssue == HopIssue.CANCELLED) LightGuide.muted else LightGuide.warning
            )
        }
        when (note) {
            HopSilence.PARTIAL -> Text(
                stringResource(R.string.hop_channel_ok_partial),
                style = MaterialTheme.typography.bodySmall,
                color = LightGuide.muted,
            )
            HopSilence.ALL -> Text(
                stringResource(R.string.hop_channel_ok_silent),
                style = MaterialTheme.typography.bodySmall,
                color = LightGuide.muted,
            )
            null -> Unit
        }
        if (issue == null && snapshot.hops.any { it.synthetic && !it.timedOut }) {
            Text(
                stringResource(R.string.hop_tcp_path_partial),
                style = MaterialTheme.typography.bodySmall,
                color = LightGuide.muted,
            )
        }
        TraceReferenceControls(references)
        if (snapshot.hops.isNotEmpty() && !probing) {
            InstrumentAuxKey(onClick = { sheetOpen = true }, modifier = Modifier.lernetButton().testTag("trace_details")) {
                Text(stringResource(R.string.home_hop_details))
            }
        }
    }
    if (sheetOpen && snapshot.hops.isNotEmpty() && !probing) {
        HopCardsSheet(
            cards = HopPath.cards(rows),
            target = snapshot.hopHost,
            onDismiss = { sheetOpen = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HopCardsSheet(cards: List<HopCard>, target: String, onDismiss: () -> Unit) {
    InstrumentSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        var query by rememberSaveable { mutableStateOf("") }
        val visible = remember(cards, query) {
            val words = query.lowercase().trim().split(Regex("\\s+")).filter(String::isNotBlank)
            if (words.isEmpty()) {
                cards
            } else {
                cards.filter { card ->
                    val row = listOfNotNull(
                        "#${card.index}", card.title, card.country, card.address, card.name, card.org,
                        card.registeredTo, card.prefix, card.asn?.let { "AS$it" }, card.rttMs?.toString(),
                        "TCP".takeIf { card.synthetic }
                    ).joinToString(" ").lowercase()
                    words.all(row::contains)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = LerNetDimens.screenPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.hop_sheet_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            InstrumentAuxKey(onClick = onDismiss, modifier = Modifier.lernetButton().testTag("trace_cards_done")) {
                Text(stringResource(R.string.done))
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).testTag("trace_cards"),
            contentPadding = PaddingValues(horizontal = LerNetDimens.screenPadding, vertical = LerNetDimens.itemGap),
            verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap)
        ) {
            if (target.isNotBlank()) {
                item {
                    SelectionContainer { Text(stringResource(R.string.hop_target, target), style = MaterialTheme.typography.bodyMedium) }
                }
            }
            if (cards.size > 6) {
                item {
                    InstrumentSearch(
                        query, { query = it.take(128) },
                        stringResource(R.string.hop_cards_search), Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("trace_card_query")
                    )
                }
            }
            if (visible.isEmpty()) item { Text(stringResource(R.string.hop_cards_empty), color = LightGuide.muted) }
            items(visible, key = { it.index }) { card -> SelectionContainer { HopCardRow(card) } }
            item {
                Text(
                    stringResource(R.string.hop_details_source), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HopCardRow(card: HopCard) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("trace_card_" + card.index),
    ) {
        Column(
            Modifier.padding(LerNetDimens.contentPadding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                if (card.synthetic) stringResource(R.string.hop_cards_tcp) else stringResource(R.string.hop_card_index, card.index),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                card.timedOut -> Text(
                    stringResource(R.string.hop_timeout),
                    style = MaterialTheme.typography.titleMedium,
                )
                card.synthetic -> Text(
                    stringResource(R.string.hop_cards_destination),
                    style = MaterialTheme.typography.titleMedium,
                )
                else -> {
                    val title = card.title ?: card.address ?: stringResource(R.string.hop_opaque_chip)
                    Text(
                        listOfNotNull(card.country?.let(HopPath::flagEmoji), title).joinToString(" "),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
            card.country?.let { cc ->
                Text(
                    stringResource(R.string.hop_card_country, cc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            card.rttMs?.let { ms ->
                Text(
                    stringResource(R.string.hop_rtt, ms),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            card.address?.takeIf { card.synthetic || card.timedOut || card.title != null && card.title != it }?.let { ip ->
                Text(stringResource(R.string.hop_ip, ip), style = MaterialTheme.typography.bodyMedium)
            }
            card.name?.takeIf { it != card.title }?.let { name ->
                Text(stringResource(R.string.hop_ptr, name), style = MaterialTheme.typography.bodyMedium)
            }
            card.asn?.let { asn ->
                Text(stringResource(R.string.hop_asn, asn), style = MaterialTheme.typography.bodyMedium)
            }
            card.org?.let { org ->
                Text(stringResource(R.string.hop_operator, org), style = MaterialTheme.typography.bodyMedium)
            }
            card.registeredTo?.let { name ->
                Text(stringResource(R.string.hop_registered_to, name), style = MaterialTheme.typography.bodyMedium)
            }
            card.prefix?.let { prefix ->
                Text(stringResource(R.string.hop_prefix, prefix), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
