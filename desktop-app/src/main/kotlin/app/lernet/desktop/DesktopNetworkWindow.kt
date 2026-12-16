package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.Window
import app.lernet.desktop.observation.ClientObservationContext
import app.lernet.desktop.observation.ObservationTracePhase
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.ReportFileWindow
import java.awt.Frame

/** This window never owns the VPN controller. Closing it only cancels its own observation work. */
@Composable
internal fun DesktopNetworkWindow(
    onClose: (() -> Unit)?,
    readClientContext: () -> ClientObservationContext,
    readDiagnosticLog: () -> List<String> = { emptyList() },
    scale: Int = 100,
    reducedMotion: Boolean = false,
    access: DesktopObservationAccess = remember { DesktopObservationAccess() }
) {
    val scope = rememberCoroutineScope()
    val session = remember(access) { DesktopReportSession(scope, access) }
    val traceState by session.trace.state.collectAsState()
    DisposableEffect(session) { onDispose(session::close) }
    LaunchedEffect(session) { session.ip.watch() }
    LaunchedEffect(session) { session.refresh(readClientContext) }
    LaunchedEffect(session, traceState.phase, traceState.file) {
        session.readRecording(traceState.phase, traceState.file)
    }
    val presented = session.history
    val snapshot = remember(presented) { presented.report }
    val report: @Composable (Frame?) -> Unit = { owner ->
        MaterialTheme(
            colorScheme = desktopColors, typography = desktopTypography,
            shapes = InstrumentShapes
        ) {
            ReportFileWindow(session.files, snapshot)
            DesktopNetworkObservation(
                DesktopReport(
                    snapshot, presented.comparisonBaseline, session.busy, session.error,
                    baselinePinned = presented.anchor != null, comparisonSnapshot = presented.current,
                    exportNotice = session.exportNotice, exporting = session.exporting,
                ),
                DesktopReportActions(
                    onRefresh = { session.refresh(readClientContext) },
                    onExport = { session.export(presented, it, owner, readDiagnosticLog) },
                    onCancel = session::cancel, onPinBaseline = session::pin, onOpenReport = { session.open(owner) },
                ),
                DesktopAddressReading(
                    onProbe = { if (!session.busy) session.ip.start(it) },
                    probeResult = session.ip.result, probing = session.ip.probing,
                ),
                DesktopTraceReading(
                    session::startTrace, session::stopTrace, traceState.active,
                    traceStatus = traceState.title + " · " + traceState.detail + (traceState.file?.let { "\n${it.absolutePath}" } ?: ""),
                    traceSummary = traceState.title, stoppingTrace = traceState.phase == ObservationTracePhase.STOPPING,
                )
            )
        }
    }
    if (onClose == null) {
        report(null)
    } else {
        Window(
            onCloseRequest = onClose, title = "Анализ сети · ${DesktopStore.windowLabel}", icon = remember { TrayPainter(TrayMark.OFF) },
            state = DesktopWindowSize.ANALYSIS.rememberState()
        ) {
            LaunchedEffect(window) { WindowsTitleBar.dark(window) }
            InstrumentAppearance(scale, reducedMotion) { report(window) }
        }
    }
}
