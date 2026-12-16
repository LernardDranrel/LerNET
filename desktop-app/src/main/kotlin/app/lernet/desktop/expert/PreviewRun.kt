package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PreviewForm.rememberRun(): PreviewRun {
    val versions = remember(state.applied, state.appliedProgram, state.saved, state.draft, state.profiles, state.folders) {
        val inventory = state.inventory
        PolicyPathVersions(state.applied, state.saved, state.draft, state.appliedProgram, RoutePlatform.WINDOWS) { inventory }
    }
    val stage = when (version) {
        PreviewVersion.DRAFT -> PolicyStage.DRAFT
        PreviewVersion.SAVED -> PolicyStage.SAVED
        else -> versions.current
    }.takeIf { it in versions.stages } ?: versions.current
    return PreviewRun(
        this, versions, stage,
        preview = remember(versions, stage, version, input, port, sourcePort) { mutableStateOf<PolicyRoutePreview?>(null) },
        candidateIndex = remember(versions, stage, version, input, port, sourcePort) { mutableStateOf<Int?>(null) },
        calculationFailed = remember(versions, stage, version, input) { mutableStateOf(false) },
        retry = remember { mutableIntStateOf(0) },
    )
}

internal class PreviewRun(
    val form: PreviewForm,
    val versions: PolicyPathVersions,
    val stage: PolicyStage,
    preview: MutableState<PolicyRoutePreview?>,
    candidateIndex: MutableState<Int?>,
    calculationFailed: MutableState<Boolean>,
    retry: MutableState<Int>,
) {
    var preview by preview
    var candidateIndex by candidateIndex
    var calculationFailed by calculationFailed
    var retry by retry
    private val recordedPolicy = form.state.recordedPolicy(form.history?.policyRevision, form.history?.identity)
    val policy = if (form.version == PreviewVersion.RECORDED) recordedPolicy else versions.policy(stage)
    val selectedCandidate = this.preview?.takeIf { it.confidence == PolicyPreviewConfidence.INCOMPLETE }
        ?.candidates?.firstOrNull { it.ruleIndex == this.candidateIndex }
    val knownNodeIds = policy?.let {
        (listOf(it.device) + it.trees).flatMap { tree -> tree.nodes.map { node -> node.id } }.toSet()
    }.orEmpty()
    val unresolvedRecordedNodes = form.history?.routeNodeIds.orEmpty().filter { it !in knownNodeIds }
    val recordedPathAvailable = form.showRecorded && policy != null && policy == recordedPolicy && unresolvedRecordedNodes.isEmpty()
    val pathIds = if (recordedPathAvailable) {
        form.history?.routeNodeIds.orEmpty()
    } else if (!form.showRecorded) {
        selectedCandidate?.rule?.nodeIds
            ?: this.preview?.nodeIds.orEmpty()
    } else {
        emptyList()
    }

    @Composable
    fun Calculate() {
        val version = form.version
        val input = form.input
        val calculated = form.calculated
        LaunchedEffect(versions, stage, version, input, calculated, form.port, form.sourcePort, retry) {
            calculationFailed = false
            preview = if (calculated && version != PreviewVersion.RECORDED && form.valid) {
                try {
                    withContext(Dispatchers.Default) { versions.calculate(stage, input) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    calculationFailed = true
                    null
                }
            } else {
                null
            }
        }
    }
}
