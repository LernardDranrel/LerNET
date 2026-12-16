package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ReportContents

internal class DesktopReport(
    val snapshot: NetworkSnapshot?,
    val previous: NetworkSnapshot?,
    val busy: Boolean,
    val error: String?,
    val baselinePinned: Boolean = false,
    val comparisonSnapshot: NetworkSnapshot? = snapshot,
    val exportNotice: String? = null,
    val exporting: Boolean = false,
)

internal class DesktopReportActions(
    val onRefresh: () -> Unit,
    val onExport: (ReportContents) -> Unit,
    val onCancel: (() -> Unit)? = null,
    val onPinBaseline: (() -> Unit)? = null,
    val onOpenReport: (() -> Unit)? = null,
)

internal class DesktopAddressReading(
    val onProbe: (AppTraffic.Binding) -> Unit,
    val probeResult: String?,
    val probing: Boolean = false,
)

internal class DesktopTraceReading(
    val onStartTrace: () -> Unit,
    val onStopTrace: () -> Unit,
    val traceRunning: Boolean,
    val traceStatus: String,
    val traceSummary: String = "Запись событий TCP/IP",
    val stoppingTrace: Boolean = false,
)
