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

@Composable
internal fun DesktopTracePage(saved: StoredState, trace: TraceSnapshot, controller: DesktopController, onBack: () -> Unit, onJournal: () -> Unit) {
    val selected = saved.profiles.firstOrNull { it.id == saved.selectedProfileId }
    val target = selected?.selectedOutbound?.singBoxJson?.let(OutboundPatch::read)?.server.orEmpty()
    val current = trace.takeIf { it.target.equals(target, ignoreCase = true) } ?: TraceSnapshot()
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 826.dp).fillMaxWidth()) {
            TraceSurface(onBack, onJournal) { HopJourney(current, target, controller.tracer::cancel, controller::traceSelected) }
        }
    }
}
