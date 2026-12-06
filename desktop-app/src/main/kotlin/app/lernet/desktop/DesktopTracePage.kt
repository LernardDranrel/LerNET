package app.lernet.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lernet.engine.compile.OutboundPatch
import app.lernet.ui.controls.TraceSurface

internal fun StoredState.traceHost(runningId: String?): String =
    (profiles.firstOrNull { it.id == runningId } ?: profiles.firstOrNull { it.id == selectedProfileId })
        ?.selectedOutbound?.singBoxJson?.let(OutboundPatch::read)?.server.orEmpty()

internal fun TraceSnapshot.forHost(host: String): TraceSnapshot =
    takeIf { host.isNotBlank() && target.equals(host, ignoreCase = true) } ?: TraceSnapshot()

@Composable
internal fun DesktopTracePage(
    target: String, trace: TraceSnapshot, controller: DesktopController, onBack: () -> Unit, onJournal: () -> Unit,
) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 826.dp).fillMaxWidth()) {
            TraceSurface(onBack, onJournal) {
                HopJourney(trace.forHost(target), target, controller.tracer::cancel) { controller.traceServer(target) }
            }
        }
    }
}
