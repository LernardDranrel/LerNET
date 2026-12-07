package app.lernet.ui.home

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.EndpointObservation

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.engine.ConnectionState
import app.lernet.engine.TrafficDisplay
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.HomeWords
import app.lernet.ui.controls.LightGuideKey
import app.lernet.ui.controls.CassetteInspection
import app.lernet.ui.controls.ProfileSelector
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.theme.LerNetOk

@Composable
internal fun ProfileLine(
    name: String?,
    group: Group?,
    empty: Boolean,
    onChange: () -> Unit,
    proxyMode: Boolean = false,
    sourceId: String = name.orEmpty(),
    folderSource: Boolean = false,
    activeExit: String? = null,
    latencyMs: Long? = null,
    verified: Boolean = false,
    assignedCountry: String? = null,
    outboundJson: String? = null,
    inspection: CassetteInspection? = null,
) {
    val subtitle = when {
        folderSource && group != null -> app.lernet.ui.controls.orderLabel(group.connection.order)
        empty -> stringResource(R.string.empty_profiles_body)
        name == null -> stringResource(R.string.choose_profile)
        else -> listOfNotNull(
            group?.let { stringResource(R.string.home_profile_folder, it.name) } ?: stringResource(R.string.home_profile_single),
            stringResource(R.string.home_profile_autoswap).takeIf { group?.autoFailover == true },
            stringResource(R.string.home_profile_proxy).takeIf { proxyMode },
        ).joinToString(" · ")
    }
    ProfileSelector(
        name = name ?: stringResource(if (empty) R.string.empty_profiles else R.string.no_profile),
        subtitle = subtitle,
        changeLabel = stringResource(R.string.home_change_profile),
        onChoose = onChange,
        sourceId = sourceId, folder = folderSource, activeExit = activeExit,
        assignedCountry = assignedCountry, outboundJson = outboundJson,
        latencyMs = latencyMs, verified = verified, reducedMotion = app.lernet.ui.motion.rememberReduceMotion(),
        inspection = inspection,
    )
}

@Composable
internal fun LinkCard(state: HomeUiState, path: SelectedPathEvidence, onIntent: (HomeIntent) -> Unit) {
    val profileId = path.profileId
    val probe = path.probe
    val snapshot = state.snapshot
    val connected = path.session?.state == ConnectionState.CONNECTED
    val running = probe?.running == true
    val tunnelMs = path.tunnelMs
    val tunnel = HomeWords.tunnelReading(path.session?.vpnStatus ?: app.lernet.engine.policy.VpnStatus.OFF, tunnelMs)
    androidx.compose.material3.Surface(
        Modifier.fillMaxWidth().testTag("home_link_card"), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 1.dp,
    ) { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        var fullConfirm by rememberSaveable { mutableStateOf(false) }
        app.lernet.ui.controls.LinkCheckHeader(stringResource(R.string.home_link_title),
            if (running) stringResource(R.string.home_latency_checking) else app.lernet.engine.policy.LinkCheck.GENTLE_LABEL,
            profileId != null && !running, profileId != null && !running && !connected,
            { profileId?.let { onIntent(HomeIntent.ProbeProfiles(listOf(it))) } }, { fullConfirm = true })
        if (fullConfirm) {
            InstrumentDialog(
                onDismissRequest = { fullConfirm = false },
                title = { Text(app.lernet.engine.policy.LinkCheck.FULL_CONFIRM_TITLE) },
                text = { Text(app.lernet.engine.policy.LinkCheck.FULL_CONFIRM_BODY) },
                confirmButton = {
                    InstrumentAuxKey(onClick = {
                        fullConfirm = false
                        profileId?.let { onIntent(HomeIntent.ProbeProfilesFull(listOf(it))) }
                    }) { Text(app.lernet.engine.policy.LinkCheck.FULL_CONFIRM) }
                },
                dismissButton = { InstrumentAuxKey(onClick = { fullConfirm = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        // Resilience: when the check budget is spent, say when the next check is allowed.
        probe?.budgetWaitMs?.let { wait ->
            Text(
                stringResource(R.string.probe_budget_wait, app.lernet.engine.policy.BudgetNotice.seconds(wait)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("home_budget_wait"),
            )
        }
        LinkRow(
            stringResource(R.string.home_link_internet),
            tunnel.text,
            good = tunnel.tone == VpnTone.GOOD, bad = tunnel.tone == VpnTone.BAD,
        )
        if (tunnel.tone == VpnTone.GOOD && snapshot.activeProfileId == profileId && !running &&
            probe?.tunnelChecked == true && tunnelMs == null
        ) {
            HorizontalDivider()
            LinkRow(HomeWords.LAST_TUNNEL_CHECK, HomeWords.NO_ANSWER, bad = true)
        }
        HorizontalDivider()
        LinkRow(
            stringResource(R.string.home_link_server),
            when (val server = path.server) {
                EndpointObservation.Checking -> stringResource(R.string.home_link_checking)
                is EndpointObservation.Answer -> stringResource(R.string.home_link_answers, server.millis)
                is EndpointObservation.NoAnswer -> stringResource(R.string.home_link_no_answer)
                null -> stringResource(R.string.home_link_unchecked)
            },
            good = path.server is EndpointObservation.Answer, bad = path.server is EndpointObservation.NoAnswer,
        )
        if (connected) {
            val traffic = TrafficDisplay.format(snapshot.uplinkBps, snapshot.downlinkBps, snapshot.uplinkTotal, snapshot.downlinkTotal, snapshot.dnsOk)
            HorizontalDivider()
            LinkRow(stringResource(R.string.home_link_speed), stringResource(R.string.traffic_rates, traffic.uplinkRate, traffic.downlinkRate))
            if (traffic.showTotals) {
                HorizontalDivider()
                LinkRow(stringResource(R.string.home_link_total), stringResource(R.string.traffic_rates, traffic.uplinkTotal, traffic.downlinkTotal))
            }
        }
    } }
}

@Composable
private fun LinkRow(label: String, value: String, good: Boolean = false, bad: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 34.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End,
            color = when {
                good -> LerNetOk
                bad -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** Audit H4: the request journal one tap from home, under «Связь» (same as Windows). */
@Composable
internal fun JournalRow(onOpen: () -> Unit) {
    InstrumentKey(onOpen, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_journal_row")) {
        Text(stringResource(R.string.home_journal_row))
    }
}

/**
 * Audit H7: one «attention» zone. The most important hint is shown, the rest fold behind «Ещё N»,
 * so the button and «Связь» do not jump when hints come and go. Items arrive already in priority order.
 */
@Composable
internal fun AttentionZone(items: List<@Composable ColumnScope.() -> Unit>) {
    var all by rememberSaveable { mutableStateOf(false) }
    val resize = if (rememberReduceMotion()) Modifier else Modifier.animateContentSize(tween(190))
    val tag = if (items.isEmpty()) Modifier else Modifier.testTag("home_attention")
    Column(Modifier.fillMaxWidth().then(resize).then(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (all) items else items.take(1)).forEach { it() }
        if (items.size > 1) {
            InstrumentAuxKey({ all = !all }, Modifier.heightIn(min = 48.dp).testTag("home_attention_more")) {
                Text(if (all) stringResource(R.string.home_attention_less) else stringResource(R.string.home_attention_more, items.size - 1))
            }
        }
    }
}
