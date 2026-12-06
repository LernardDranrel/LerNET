package app.lernet.ui.status

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lernet.engine.ConnectionState
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.ui.controls.TraceSurface
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.home.HomeUiState

@Composable
internal fun TraceScreen(home: HomeUiState, refresh: () -> Unit, cancel: () -> Unit, onBack: () -> Unit, onJournal: () -> Unit) {
    val snapshot = home.snapshot
    val selectedHost = home.activeProfile?.selectedOutbound()?.singBoxJson?.let(OutboundEndpoint::parse)?.host
    val current = when {
        snapshot.state == ConnectionState.CONNECTED && snapshot.hopHost.isNotBlank() -> snapshot
        snapshot.hopHost.equals(selectedHost, ignoreCase = true) -> snapshot
        else -> snapshot.copy(hopHost = selectedHost.orEmpty(), hops = emptyList(), hopRunning = false, hopChecked = false)
    }
    Box(Modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState()).padding(12.dp),
        contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 826.dp).fillMaxWidth()) {
            TraceSurface(onBack, onJournal) {
                HopPathLine(current, refresh, enabled = selectedHost != null, onCancel = cancel)
            }
        }
    }
}
