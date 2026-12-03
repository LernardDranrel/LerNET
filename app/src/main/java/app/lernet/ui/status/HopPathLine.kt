package app.lernet.ui.status

import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.routes.RouteMapHop

import app.lernet.ui.components.InstrumentSheet

import app.lernet.ui.controls.InstrumentAuxKey

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.live.ChannelWatch
import app.lernet.engine.net.HopCard
import app.lernet.engine.net.HopPath
import app.lernet.engine.net.HopSilence
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton

/** Compact full-width hop strip; tap opens Windows-tracert-class hop cards. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HopPathLine(
    snapshot: ConnectionSnapshot,
    onRefresh: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var sheetOpen by remember { mutableStateOf(false) }
    val channelUp = snapshot.state == ConnectionState.CONNECTED && !ChannelWatch.isHonestlyUnhealthy(snapshot.channel)
    val probing = snapshot.hopRunning
    val note = if (!probing && snapshot.hops.isNotEmpty()) {
        HopPath.silence(snapshot.hops, channelUp)
    } else {
        null
    }
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.home_hop_title), style = MaterialTheme.typography.titleSmall)
                    if (snapshot.hopHost.isNotBlank()) {
                        Text(
                            snapshot.hopHost, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                InstrumentAuxKey(onClick = onRefresh, enabled = enabled && !probing, modifier = Modifier.lernetButton()) {
                    Text(stringResource(if (probing) R.string.home_hop_checking else R.string.home_hop_check))
                }
            }
            if (snapshot.hops.isNotEmpty()) {
                val mapped = remember(snapshot.hops) { snapshot.hops.mapIndexed { i, hop ->
                    RouteMapHop(i + 1, hop.address.takeUnless { hop.timedOut }, hop.country, hop.rttMs, hop.synthetic)
                } }
                androidx.compose.runtime.key(snapshot.hopHost) { RouteWorldMap(mapped) }
            } else if (probing) AwaitingPulse()
            if (snapshot.hops.isEmpty() && !probing) {
                Text(
                    stringResource(R.string.home_hop_start_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (note) {
                HopSilence.PARTIAL -> Text(
                    stringResource(R.string.hop_channel_ok_partial),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HopSilence.ALL -> Text(
                    stringResource(R.string.hop_channel_ok_silent),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                null -> Unit
            }
            if (snapshot.hops.any { it.synthetic && !it.timedOut }) {
                Text(
                    stringResource(R.string.hop_tcp_path_partial),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (snapshot.hops.isNotEmpty() && !probing) {
                InstrumentAuxKey(onClick = { sheetOpen = true }, modifier = Modifier.lernetButton()) {
                    Text(stringResource(R.string.home_hop_details))
                }
            }
        }
    }
    if (sheetOpen && snapshot.hops.isNotEmpty()) {
        HopCardsSheet(
            cards = HopPath.cards(snapshot.hops),
            target = snapshot.hopHost,
            onDismiss = { sheetOpen = false },
        )
    }
}

@Composable
private fun AwaitingPulse() {
    val reduceMotion = rememberReduceMotion()
    val alpha = if (reduceMotion) {
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "hopAwait")
        val animated by transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "hopAwaitAlpha",
        )
        animated
    }
    Text(
        stringResource(R.string.hop_awaiting_chip),
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.alpha(alpha),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HopCardsSheet(cards: List<HopCard>, target: String, onDismiss: () -> Unit) {
    InstrumentSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LerNetDimens.screenPadding, vertical = LerNetDimens.itemGap),
            verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
        ) {
            Text(stringResource(R.string.hop_sheet_title), style = MaterialTheme.typography.titleLarge)
            if (target.isNotBlank()) {
                Text(
                    stringResource(R.string.hop_target, target),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            cards.forEach { card -> HopCardRow(card) }
            Text(
                stringResource(R.string.hop_details_source),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            InstrumentAuxKey(onClick = onDismiss, modifier = Modifier.fillMaxWidth().lernetButton()) {
                Text(stringResource(R.string.done))
            }
        }
    }
}

@Composable
private fun HopCardRow(card: HopCard) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(LerNetDimens.contentPadding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(R.string.hop_card_index, card.index),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                card.timedOut -> Text(
                    stringResource(R.string.hop_timeout),
                    style = MaterialTheme.typography.titleMedium,
                )
                card.synthetic -> Text(
                    stringResource(R.string.hop_card_destination),
                    style = MaterialTheme.typography.titleMedium,
                )
                else -> {
                    val flag = card.country?.let(HopPath::flagEmoji)
                    val title = card.title
                    Text(
                        listOfNotNull(flag, title).joinToString(" ").ifBlank {
                            card.address ?: stringResource(R.string.hop_opaque_chip)
                        },
                        style = MaterialTheme.typography.titleMedium,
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
            card.address?.let { ip ->
                Text(stringResource(R.string.hop_ip, ip), style = MaterialTheme.typography.bodyMedium)
            }
            card.name?.let { name ->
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
