package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import app.lernet.desktop.routeEditorStateSaver
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDraftMerge
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A form edits the version that the user actually opened. Keep only the policy
 * and its template, never a frozen copy of traffic, log rows or credentials.
 * Change notifications, membership and persistence errors remain live.
 */
@Composable
internal fun rememberExpertEditorState(state: ExpertUiState, vararg identity: Any?): ExpertUiState {
    val policy = rememberSaveable(*identity, saver = routeEditorStateSaver<NetworkPolicy>()) { state.draft }
    val template = rememberSaveable(*identity) { state.selectedTemplateId }
    return state.forOpenEditor(policy, template)
}

internal fun ExpertUiState.forOpenEditor(policy: NetworkPolicy, template: String): ExpertUiState {
    val stale = template != selectedTemplateId || policy.revision != saved.revision
    return copy(
        draft = policy, selectedTemplateId = template, busy = busy || stale,
        error = if (stale) "Схема изменилась в другом окне. Откройте редактор заново." else error
    )
}

internal enum class ExpertDraftResponse { WAITING, CONFIRMED, FAILED }

/** A previous failure must not cancel acknowledgement tracking for a new retry. */
internal data class ExpertDraftSubmission(
    val policy: NetworkPolicy,
    private val base: NetworkPolicy,
    private val template: String,
    val requestId: String,
) {
    fun intent() = ExpertIntent.EditPolicy(policy, base, template, requestId)

    fun response(state: ExpertUiState): ExpertDraftResponse = when {
        state.selectedTemplateId != template || state.saved.revision != policy.revision -> ExpertDraftResponse.FAILED
        state.editReceipt?.requestId != requestId -> ExpertDraftResponse.WAITING
        state.editReceipt.failure != null -> ExpertDraftResponse.FAILED
        containsOurEdit(state.draft) -> ExpertDraftResponse.CONFIRMED
        else -> ExpertDraftResponse.WAITING // The runtime projection can arrive just after the durable reply.
    }

    /** A concurrent board move can be merged while the properties dialog is open.
     * The merged draft acknowledges this submission if applying its delta again is a no-op. */
    private fun containsOurEdit(current: NetworkPolicy): Boolean {
        if (current == policy) return true
        if (current == base || policy == base) return false
        return try {
            PolicyDraftMerge.merge(base, policy, current) == current
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    companion object {
        fun capture(policy: NetworkPolicy, state: ExpertUiState): ExpertDraftSubmission =
            ExpertDraftSubmission(policy, state.draft, state.selectedTemplateId, UUID.randomUUID().toString())
    }
}

/** Ignore unrelated events and error text. A lost reply must never trap the user inside a dialog. */
@Composable
internal fun WatchExpertWrite(
    submission: ExpertDraftSubmission?,
    state: ExpertUiState,
    onComplete: (String?) -> Unit,
) {
    val latest by rememberUpdatedState(state)
    val finish by rememberUpdatedState(onComplete)
    LaunchedEffect(submission?.requestId) {
        if (submission == null) return@LaunchedEffect
        val result = withTimeoutOrNull(12_000) {
            snapshotFlow { submission.response(latest) }.first { it != ExpertDraftResponse.WAITING }
        }
        finish(
            when (result) {
                ExpertDraftResponse.CONFIRMED -> null
                ExpertDraftResponse.FAILED -> latest.editReceipt?.takeIf { it.requestId == submission.requestId }?.failure
                    ?: "Схема изменилась в другом окне. Откройте редактор заново."
                else -> "Нет подтверждения записи. Сверьте черновик или повторите сохранение."
            }
        )
    }
}
