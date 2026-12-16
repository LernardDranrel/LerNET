package app.lernet.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.EngineCleanup
import app.lernet.engine.TrafficDisplay
import app.lernet.engine.policy.BudgetNotice
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.HomeWords
import app.lernet.ui.controls.CassetteControls
import app.lernet.ui.controls.CassetteInspection
import app.lernet.ui.controls.CassetteReading
import app.lernet.ui.controls.CassetteSource
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.FullProbeDialog
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.LinkCheckHeader
import app.lernet.ui.controls.LinkReading
import app.lernet.ui.controls.LinkTrafficPair
import app.lernet.ui.controls.LinkTrafficReadings
import app.lernet.ui.controls.LinkWithoutNetwork
import app.lernet.ui.controls.ProfileSelector
import app.lernet.ui.controls.orderLabel
import app.lernet.ui.motion.rememberReduceMotion

@Composable
internal fun ProfileLine(
    profile: MountedProfile,
    onChange: (() -> Unit)?,
    reading: CassetteReading = CassetteReading(),
    inspection: CassetteInspection? = null,
) {
    val subtitle = when {
        profile.folderSource && profile.group != null -> orderLabel(profile.group.connection.order)
        profile.empty -> stringResource(R.string.empty_profiles_body)
        profile.name == null -> stringResource(R.string.choose_profile)
        else -> listOfNotNull(
            profile.folderName?.let { stringResource(R.string.home_profile_folder, it) } ?: stringResource(R.string.home_profile_single),
            stringResource(R.string.home_profile_autoswap).takeIf { profile.group?.autoFailover == true },
            stringResource(R.string.home_profile_proxy).takeIf { profile.proxyMode },
        ).joinToString(" · ")
    }
    ProfileSelector(
        CassetteSource(
            profile.name ?: stringResource(if (profile.empty) R.string.empty_profiles else R.string.no_profile),
            subtitle = subtitle,
            sourceId = profile.sourceId,
            folder = profile.folderSource,
            assignedCountry = profile.assignedCountry,
            outboundJson = profile.outboundJson,
            paperSubtitle = if (profile.folderSource || profile.empty || profile.name == null) {
                subtitle
            } else {
                HomeWords.paperSubtitle(profile.folderName, profile.group?.autoFailover == true, profile.proxyMode)
            },
        ),
        CassetteControls(
            stringResource(R.string.home_change_profile),
            onChoose = onChange,
            inspection = inspection,
        ),
        reading = reading,
        reducedMotion = rememberReduceMotion(),
    )
}

@Composable
internal fun LinkCard(
    state: HomeUiState,
    path: SelectedPathEvidence,
    onIntent: (HomeIntent) -> Unit,
    trail: SessionTrail?
) {
    val snapshot = state.snapshot
    Surface(
        Modifier.fillMaxWidth().testTag("home_link_card"), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (snapshot.waitingForNetwork) {
                LinkWithoutNetwork(stringResource(R.string.home_link_title))
                return@Column
            }
            val idle = !isSessionActive(snapshot.state) && snapshot.cleanup == EngineCleanup.NONE
            LinkChecks(state, path, idle, onIntent)
            LinkMeasurements(path, idle)
            if (path.connected) LinkTraffic(snapshot, trail, path.profileId)
        }
    }
}

@Composable
private fun LinkChecks(state: HomeUiState, path: SelectedPathEvidence, idle: Boolean, onIntent: (HomeIntent) -> Unit) {
    val profileId = path.profileId
    val probe = path.probe
    val snapshot = state.snapshot
    val connected = path.connected
    val running = probe?.running == true
    val target = state.activeProfile?.takeIf { it.id == profileId && idle && !running }
    var consent by remember(target, state.intentEpoch, snapshot.networkGeneration, state.settings) {
        mutableStateOf<HomeIntent.ProbeProfileFull?>(null)
    }
    LinkCheckHeader(
        stringResource(R.string.home_link_title),
        if (running) stringResource(R.string.home_latency_checking) else LinkCheck.GENTLE_LABEL,
        profileId != null && !running && (idle || connected), target != null, connected,
        { profileId?.let { onIntent(HomeIntent.ProbeProfiles(listOf(it))) } }, {
            target?.let { consent = HomeIntent.ProbeProfileFull(it, state.settings, state.intentEpoch, snapshot.networkGeneration) }
        }
    )
    consent?.let { request ->
        key(request) {
            FullProbeDialog(request.profile.name, { if (consent === request) consent = null }) {
                if (consent === request) {
                    consent = null
                    onIntent(request)
                }
            }
        }
    }
    // Resilience: when the check budget is spent, say when the next check is allowed.
    probe?.budgetWaitMs?.let { wait ->
        Text(
            stringResource(R.string.probe_budget_wait, BudgetNotice.seconds(wait)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("home_budget_wait"),
        )
    }
}

@Composable
private fun LinkMeasurements(path: SelectedPathEvidence, idle: Boolean) {
    val tunnel = HomeWords.tunnelReading(path.session?.vpnStatus ?: VpnStatus.OFF, path.tunnelMs)
    LinkReading(
        stringResource(if (path.proxyMode) R.string.home_link_proxy else R.string.home_link_internet),
        tunnel.text,
        good = tunnel.tone == VpnTone.GOOD, bad = tunnel.tone == VpnTone.BAD,
    )
    HorizontalDivider()
    ServerReading(path.server)
    val live = path.liveCheck
    if (live?.tunnelMs != null) {
        live.httpStatus?.let { code ->
            Text(
                stringResource(if (code >= 400) R.string.health_site_error else R.string.health_site_reply, code),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    val probe = path.probe
    if (probe?.interrupted == true) {
        Text(if (probe.diagnostic) HomeWords.PATH_BUSY else HomeWords.PATH_CHANGED, style = MaterialTheme.typography.bodySmall)
    }
    if (idle && path.diagnostic != null) {
        val result = HomeWords.lastDiagnostic(path.diagnostic.tunnelMs)
        HorizontalDivider()
        LinkReading(HomeWords.DIAGNOSTIC_PATH, result.text, result.tone == VpnTone.GOOD, result.tone == VpnTone.BAD)
    }
    HomeWords.distinctCheck(tunnel, live?.tunnelChecked == true, live?.tunnelMs)?.let { result ->
        HorizontalDivider()
        LinkReading(
            stringResource(if (path.proxyMode) R.string.home_last_check_proxy else R.string.home_last_check_vpn),
            result.text, result.tone == VpnTone.GOOD, result.tone == VpnTone.BAD
        )
    }
}

@Composable
private fun LinkTraffic(snapshot: ConnectionSnapshot, trail: SessionTrail?, profileId: String?) {
    HorizontalDivider()
    val speed = stringResource(R.string.home_link_speed)
    val total = stringResource(R.string.home_link_total)
    when {
        snapshot.restoringCounters -> LinkReading(speed, stringResource(R.string.counters_restoring))
        trail != null && profileId != null -> LinkTrafficReadings(
            trail, profileId, snapshot.counterGeneration,
            speedLabel = speed, totalLabel = total
        )
        else -> {
            val traffic = TrafficDisplay.format(
                snapshot.uplinkBps, snapshot.downlinkBps,
                snapshot.uplinkTotal, snapshot.downlinkTotal, snapshot.dnsOk
            )
            LinkTrafficPair(
                speed, traffic.uplinkRate, traffic.downlinkRate,
                stringResource(R.string.traffic_rates, traffic.uplinkRate, traffic.downlinkRate)
            )
            if (traffic.showTotals) {
                HorizontalDivider()
                LinkTrafficPair(
                    total, traffic.uplinkTotal, traffic.downlinkTotal,
                    stringResource(R.string.traffic_rates, traffic.uplinkTotal, traffic.downlinkTotal)
                )
            }
        }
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
internal fun AttentionZone(items: List<@Composable ColumnScope.() -> Unit>, modifier: Modifier?) {
    var all by rememberSaveable { mutableStateOf(false) }
    val resize = if (rememberReduceMotion()) Modifier else Modifier.animateContentSize(tween(190))
    val tag = if (items.isEmpty()) Modifier else Modifier.testTag("home_attention")
    Column(Modifier.fillMaxWidth().then(resize).then(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (all) items else items.take(1)).forEachIndexed { index, card ->
            if (index == 0 && modifier != null) Column(modifier, content = card) else card()
        }
        if (items.size > 1) {
            InstrumentAuxKey({ all = !all }, Modifier.heightIn(min = 48.dp).testTag("home_attention_more")) {
                Text(
                    if (all) stringResource(R.string.home_attention_less) else stringResource(R.string.home_attention_more, items.size - 1)
                )
            }
        }
    }
}

@Composable
private fun ServerReading(server: EndpointObservation?) {
    LinkReading(
        stringResource(R.string.home_link_server),
        when (server) {
            EndpointObservation.Checking -> stringResource(R.string.home_link_checking)
            is EndpointObservation.Answer -> stringResource(R.string.home_link_answers, server.millis)
            is EndpointObservation.NoAnswer -> stringResource(R.string.home_link_no_answer)
            null -> stringResource(R.string.home_link_unchecked)
        },
        good = server is EndpointObservation.Answer, bad = server is EndpointObservation.NoAnswer,
    )
}
