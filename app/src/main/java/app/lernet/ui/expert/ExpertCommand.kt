package app.lernet.ui.expert

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.engine.SimpleModeOrigin
import app.lernet.engine.policy.ExpertEditorVersion
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState

/** Exists only between reserving a launch and handing it to the engine. A restore has no user approval. */
internal class ExpertLaunch(
    val epoch: Long,
    val source: SimpleModeOrigin,
    val approval: ExpertStartRequest.Approval?,
) {
    val automatic: Boolean get() = approval == null

    fun matches(editor: PolicyWorkspace, runtime: ExpertRuntimeState?): Boolean {
        val choice = approval ?: return true
        return runtime != null &&
            choice.matches(editor.selectedTemplateId, runtime, editor.legacy, source) &&
            editor.saved == runtime.saved &&
            editor.draft == runtime.draft
    }
}

internal class StaleExpertSelection : IllegalArgumentException()

/** Map user commands to the version the user saw. Moving a node can merge, clearing a canvas cannot. */
internal fun ExpertIntent.expectedVersion(visible: ExpertUiState?, editor: PolicyWorkspace): ExpertEditorVersion? = when (this) {
    ExpertIntent.ClearConnectionHistory, is ExpertIntent.WakeExit, is ExpertIntent.SleepExit ->
        visible?.runtime?.editorVersion ?: throw StaleExpertSelection()

    ExpertIntent.DiscardDraft, ExpertIntent.SaveDraft, ExpertIntent.RestoreAppliedToDraft, ExpertIntent.ApplySaved ->
        editor.visibleVersion(visible)

    is ExpertIntent.UpdateLayout -> if (clear) editor.visibleVersion(visible) else null
    else -> null
}

private fun PolicyWorkspace.visibleVersion(visible: ExpertUiState?): ExpertEditorVersion {
    if (visible?.runtime == null || visible.inventory != legacy || visible.templates != templateChoices) {
        throw StaleExpertSelection()
    }
    return visible.runtime.editorVersion
}

internal fun ExpertIntent.isEditorCommand(): Boolean = this is ExpertIntent.EditChecked ||
    this in setOf(
        ExpertIntent.SaveDraft, ExpertIntent.DiscardDraft, ExpertIntent.RestoreAppliedToDraft,
        ExpertIntent.ApplySaved, ExpertIntent.ClearConnectionHistory,
    )
