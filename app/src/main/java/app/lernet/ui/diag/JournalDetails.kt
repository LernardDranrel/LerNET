package app.lernet.ui.diag

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.TrafficDisplay
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.text.JournalWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.JournalReadingStamp
import app.lernet.ui.controls.JournalRelation
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.RelatedRequestsKey
import app.lernet.ui.controls.SiteCheckKey

@Composable
internal fun JournalDetails(
    entry: JournalEntry,
    state: DiagUiState,
    onCheckSite: (() -> Unit)?,
    close: () -> Unit,
    onPing: (JournalProbe) -> Unit,
    showRelated: (JournalRelation) -> Unit,
) {
    val row = entry.row
    val model = DiagSnapshot.of(row)
    Column(
        Modifier.fillMaxWidth().testTag("journal_details").verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DiagAppIcon(entry.face)
            Text(entry.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            InstrumentIconKey(close, Modifier.size(44.dp).testTag("journal_close")) {
                KeyIcon(
                    KeyGlyph.Close,
                    Modifier.size(18.dp), description = stringResource(R.string.close)
                )
            }
        }
        JournalReadingStamp(row.createdAt, entry.frozen)
        RequestPath(row, model)
        RequestOwner(entry.face, model)
        CapturedContent(row, model)
        RelatedRequestsKey(row, state.rows, ::relatedFields, showRelated)
        if (onCheckSite != null) SiteCheckKey(onCheckSite, Modifier.fillMaxWidth())
        JournalProbePanel(row, state.probePath, state.ping, onPing)
    }
}

@Composable
private fun RequestPath(row: LiveConn, model: DiagSnapshot.Model) {
    DetailLine(stringResource(R.string.journal_where), model.dest)
    model.domain?.takeUnless { it.equals(row.destHost, true) }?.let {
        DetailLine(stringResource(R.string.journal_site), it)
    }
    DetailLine(
        stringResource(R.string.journal_how),
        when (row.journalRoute()) {
            SiteRoute.DIRECT -> stringResource(R.string.journal_via_direct)
            SiteRoute.BLOCK -> stringResource(R.string.journal_badge_block)
            SiteRoute.UNKNOWN -> JournalWords.UNKNOWN_ROUTE
            SiteRoute.VPN -> when {
                !row.observedExit.isNullOrBlank() -> JournalWords.viaExit(row.observedExit)
                model.pipe == "proxy" || row.outbound.isBlank() -> stringResource(R.string.journal_via_vpn)
                else -> stringResource(R.string.journal_via_named, model.pipe)
            }
        }
    )
    DetailLine(
        stringResource(R.string.journal_rule_title),
        model.rule?.let(JournalWords::kernel) ?: stringResource(R.string.diag_rule_unavailable)
    )
    RequestStatus(row, model.status)
    DetailLine(
        stringResource(R.string.journal_bytes),
        "↑ ${TrafficDisplay.formatBytes(model.uplink)} · ↓ ${TrafficDisplay.formatBytes(model.downlink)}"
    )
    val transport = listOfNotNull(model.transport, model.ipVersion?.let { "IPv$it" }).joinToString(" · ")
    if (transport.isNotEmpty()) DetailLine(stringResource(R.string.journal_kind), transport)
    model.protocol?.let { DetailLine(stringResource(R.string.journal_app_protocol), it) }
    if (model.routeChain.isNotEmpty()) DetailLine(stringResource(R.string.journal_chain), model.routeChain.joinToString(" → "))
}

@Composable
private fun RequestOwner(face: AppFace, model: DiagSnapshot.Model) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (face) {
        is AppFace.Installed -> DetailLine(stringResource(R.string.journal_owner_package), face.packageName)
        is AppFace.Shared -> {
            Text(stringResource(R.string.journal_shared_apps), style = MaterialTheme.typography.bodyMedium)
            face.candidates.forEach { DetailLine(it.label, it.packageName) }
        }
        else -> Unit
    }
    if (face !is AppFace.Uid && face !is AppFace.Shared) {
        model.uid?.let {
            Text(JournalWords.uidLabeled(it), style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
    model.pid?.let { PidLine(it) }
}

@Composable
private fun CapturedContent(row: LiveConn, model: DiagSnapshot.Model) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var contentOpen by remember(row.journalIdentity()) { mutableStateOf(false) }
    if (model.hasCapturedContent) {
        InstrumentAuxKey(
            onClick = { contentOpen = !contentOpen },
            modifier = Modifier.heightIn(min = 48.dp).testTag("journal_content")
        ) {
            Text(stringResource(if (contentOpen) R.string.diag_payload_hide else R.string.diag_payload_show))
        }
        if (contentOpen) {
            val body = MaterialTheme.typography.bodySmall
            model.requestLine?.let { Text(stringResource(R.string.diag_snap_path, it), style = body) }
            model.headers?.let { Text(stringResource(R.string.diag_snap_headers, it), style = body) }
            model.body?.let { Text(stringResource(R.string.diag_snap_body, it), style = body) }
            if (model.bodyTruncated) Text(stringResource(R.string.diag_body_truncated), style = body, color = muted)
        }
    } else {
        Text(
            stringResource(
                if (model.wire == DiagSnapshot.Wire.TLS) R.string.diag_payload_encrypted else R.string.diag_payload_unavailable
            ),
            style = MaterialTheme.typography.bodySmall, color = muted
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth < 320.dp * scale) {
            Column {
                Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor)
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    label, style = MaterialTheme.typography.bodyMedium, color = labelColor,
                    modifier = Modifier.width(110.dp * scale)
                )
                Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RequestStatus(row: LiveConn, status: LiveConnStatus) {
    DetailLine(
        stringResource(R.string.journal_state),
        when (status) {
            LiveConnStatus.OPEN -> stringResource(R.string.diag_status_open)
            LiveConnStatus.CLOSED -> stringResource(R.string.diag_status_ok)
            LiveConnStatus.UNOBSERVED -> JournalWords.STATE_UNOBSERVED
            LiveConnStatus.UNFINISHED ->
                if (row.journalSilent()) {
                    stringResource(R.string.diag_status_silent)
                } else {
                    JournalWords.STATE_DONE
                }
        }
    )
}
