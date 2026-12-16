package app.lernet.ui.controls

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.RouteTestSeries
import app.lernet.routing.policy.VpnEntryDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal sealed interface ProbeProgress {
    data object Editing : ProbeProgress
    data object Changed : ProbeProgress
    data object Failed : ProbeProgress
    class Request(val draft: RouteTestSeries.Draft, val revision: PcbProbeRevision?, val parameters: ProbeParameters) : ProbeProgress
    class Report(
        val rows: List<RouteTestSeries.Result>,
        val revision: PcbProbeRevision?,
        val previous: Map<PolicySimulationInput, String>,
    ) : ProbeProgress
}

/** A run belongs to the revision at the time of the click, even if a different graph is painted before it finishes. */
internal class ProbeSession(private val memory: PcbProbeMemory) {
    var form by mutableStateOf(memory.parameters())
    var progress by mutableStateOf<ProbeProgress>(ProbeProgress.Editing)
        private set
    var changesOnly by mutableStateOf(false)
    val canEdit get() = progress !is ProbeProgress.Request
    val hasHistory get() = memory.last.isNotEmpty()

    fun clear() {
        memory.clear()
        form = memory.parameters()
        edit()
    }

    fun edit() {
        progress = ProbeProgress.Editing
    }

    fun request(draft: RouteTestSeries.Draft, revision: PcbProbeRevision?) {
        if (canEdit) progress = ProbeProgress.Request(draft, revision, form)
    }

    suspend fun run(
        input: ProbeProgress.Request,
        source: PcbProbeSource,
        compile: () -> PolicyProgram,
        revision: () -> PcbProbeRevision?,
        choose: (PolicyRoutePreview) -> Unit,
    ) {
        val before = memory.last
        val list = try {
            withContext(Dispatchers.Default) { RouteTestSeries.run(compile(), input.draft, before, input.revision?.vpn) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (progress === input) progress = ProbeProgress.Failed
            return
        }
        if (progress !== input) return
        if (revision() != input.revision || source.revision != input.revision) {
            progress = ProbeProgress.Changed
            return
        }
        val previous = memory.labels
        memory.record(input.parameters, source, list)
        if (list.size == 1 && list.single().previous == null) {
            edit()
            reveal(list.single(), input.revision, revision(), choose)
        } else {
            changesOnly = false
            progress = ProbeProgress.Report(list, input.revision, previous)
        }
    }

    fun reveal(
        row: RouteTestSeries.Result,
        expected: PcbProbeRevision?,
        current: PcbProbeRevision?,
        choose: (PolicyRoutePreview) -> Unit,
    ) {
        if (expected != current) {
            progress = ProbeProgress.Changed
            return
        }
        val matchedOwner = when (row.preview.beforeBoard) {
            VpnEntryDecision.DIRECT_PROGRAM -> row.destination.input.processName
            VpnEntryDecision.EXCLUDED_PACKAGE -> row.destination.input.packageName
            else -> null
        }
        memory.selected = listOfNotNull(row.destination.label, matchedOwner).joinToString(" · ")
        choose(row.preview)
    }
}
