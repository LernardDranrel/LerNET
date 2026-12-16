package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import app.lernet.engine.policy.BudgetNotice
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.HomeWords
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.FullProbeDialog
import app.lernet.ui.controls.LinkCheckHeader
import app.lernet.ui.controls.LinkReading
import app.lernet.ui.controls.LinkTrafficReadings
import app.lernet.ui.controls.LinkWithoutNetwork

@Composable
internal fun DesktopHome.HomeLinkPanel() {
    val probe = currentProbe
    val running = tunnel.status == TunnelStatus.RUNNING
    val idle = vpn == VpnStatus.OFF || vpn == VpnStatus.FAILED
    val checking = probe?.checking == true || probe?.budgetWaitMs != null
    val offline = vpn == VpnStatus.WAITING_NETWORK
    var review by remember(saved, idle, checking, tunnel.attemptId) { mutableStateOf<WindowsSelection?>(null) }
    // The same rows, words and rules as the phone's LinkCard (shared HomeWords); no tooltip with protocol names.
    Panel(Modifier.fillMaxWidth().testTag("home_link_card"), compact = true) {
        if (offline) {
            LinkWithoutNetwork(HomeWords.LINK_TITLE)
            return@Panel
        }
        LinkCheckHeader(
            HomeWords.LINK_TITLE,
            if (checking) HomeWords.CHECKING_BUTTON else LinkCheck.GENTLE_LABEL,
            !checking && (running || idle), !checking && idle, running, { controller.probes.check(listOf(member.id)) }, {
                review = controller.choices.selection(saved, member.id, false, tunnel)
            }
        )
        review?.let { offer ->
            key(offer) {
                FullProbeDialog(offer.profile.name, { if (review === offer) review = null }) {
                    if (review === offer) {
                        review = null
                        controller.probes.full(offer)
                    }
                }
            }
        }
        probe?.budgetWaitMs?.let { wait ->
            Text(BudgetNotice.full(wait, expert = false), color = muted, fontSize = 12.sp)
        }
        LinkState(running, idle, checking)
        if (running) {
            HorizontalDivider(color = desktopColors.outlineVariant)
            LinkTrafficReadings(
                session.sessionTrail, member.id, tunnel.attemptId,
                unavailable = HomeWords.NO_COUNTERS.takeIf { evidence.diagnostics.error.isNotBlank() }
            )
        }
    }
}

@Composable
private fun DesktopHome.LinkState(running: Boolean, idle: Boolean, checking: Boolean) {
    val probe = currentProbe
    val liveProbe = probe?.takeIf { running && !checking && !it.diagnostic && it.liveAttempt == tunnel.attemptId }
    val latency = connection.tunnelLatencyMs ?: liveProbe?.tunnelLatencyMs
    val reading = HomeWords.tunnelReading(vpn, latency)
    LinkReading(
        if (proxyMode) HomeWords.INTERNET_PROXY else HomeWords.INTERNET, reading.text,
        good = reading.tone == VpnTone.GOOD, bad = reading.tone == VpnTone.BAD
    )
    DirectReading(probe)
    if (idle && probe?.diagnostic == true && probe.pathMeasured && !checking) {
        val result = HomeWords.lastDiagnostic(probe.tunnelLatencyMs)
        HorizontalDivider(color = desktopColors.outlineVariant)
        LinkReading(HomeWords.DIAGNOSTIC_PATH, result.text, result.tone == VpnTone.GOOD, result.tone == VpnTone.BAD)
    }
    if (probe?.interrupted == true) {
        Text(probe.message, color = muted, fontSize = 12.sp)
    }
    HomeWords.distinctCheck(reading, liveProbe?.pathMeasured == true, liveProbe?.tunnelLatencyMs)?.let { result ->
        HorizontalDivider(color = desktopColors.outlineVariant)
        LinkReading(
            if (proxyMode) HomeWords.LAST_PROXY_CHECK else HomeWords.LAST_TUNNEL_CHECK,
            result.text, result.tone == VpnTone.GOOD, result.tone == VpnTone.BAD
        )
    }
}

@Composable
private fun DirectReading(probe: ProbeResult?) {
    HorizontalDivider(color = desktopColors.outlineVariant)
    val direct = probe?.endpointObservation()
    LinkReading(
        HomeWords.SERVER,
        when (direct) {
            EndpointObservation.Checking -> HomeWords.CHECKING
            is EndpointObservation.Answer -> HomeWords.answers(direct.millis)
            is EndpointObservation.NoAnswer -> HomeWords.NO_ANSWER
            null -> HomeWords.UNCHECKED
        },
        good = direct is EndpointObservation.Answer, bad = direct is EndpointObservation.NoAnswer
    )
}
