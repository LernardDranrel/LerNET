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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lernet.ui.controls.TraceSurface
import app.lernet.ui.controls.TraceWorkspace
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.traceForConnection

internal class TracePageState : ViewModel() {
    val workspace = TraceWorkspace()
}

@Composable
internal fun TraceScreen(home: HomeUiState, refresh: () -> Unit, cancel: () -> Unit, onBack: () -> Unit, onJournal: () -> Unit) {
    val retained = viewModel<TracePageState>()
    val current = home.traceForConnection()
    Box(
        Modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState()).padding(12.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(Modifier.widthIn(max = 826.dp).fillMaxWidth()) {
            TraceSurface(onBack, onJournal, retained.workspace) {
                HopPathLine(
                    current ?: home.snapshot.copy(
                        hopHost = "", hops = emptyList(), hopRunning = false,
                        hopIssue = null, hopFinishedAt = null
                    ),
                    refresh, enabled = current != null, onCancel = cancel
                )
            }
        }
    }
}
