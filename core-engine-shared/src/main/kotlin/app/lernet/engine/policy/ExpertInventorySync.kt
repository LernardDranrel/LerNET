package app.lernet.engine.policy

import app.lernet.config.policy.PolicyInventoryChange
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferBundle

/**
 * Both hosts open the durable workspace between [plan] and [reconcile]. Only an addition to a
 * running, acknowledged policy may follow that edit to the same tunnel without a user action.
 */
class ExpertInventorySync private constructor(private val liveTunnel: TunIdentity?) {
    enum class Result { DEFERRED, ADOPTED, APPLY_REQUESTED }

    suspend fun reconcile(controller: ExpertRuntimeController, workspace: PolicyWorkspace): Result {
        if (controller.state.value.workspaceBusy) return Result.DEFERRED
        controller.handle(
            ExpertIntent.WorkspaceChanged(workspace.saved, workspace.draft, PolicyMigration.inventory(workspace.legacy))
        )
        val current = controller.state.value
        return decision(current, workspace).also {
            if (it == Result.APPLY_REQUESTED) controller.handle(ExpertIntent.ApplySaved, current.editorVersion)
        }
    }

    internal fun decision(current: ExpertRuntimeState, workspace: PolicyWorkspace): Result {
        if (current.workspaceBusy || current.saved != workspace.saved || current.draft != workspace.draft) {
            return Result.DEFERRED
        }
        val publish = liveTunnel != null &&
            liveTunnel == current.tun &&
            current.phase == ExpertSessionPhase.RUNNING &&
            !current.hasDraftChanges &&
            current.appliedRevision != workspace.saved.revision
        return if (publish) Result.APPLY_REQUESTED else Result.ADOPTED
    }

    companion object {
        fun plan(
            previous: ExpertRuntimeState?,
            adopted: TransferBundle?,
            incoming: TransferBundle,
            allowLiveApply: Boolean,
        ): ExpertInventorySync {
            val clean = previous?.runningSaved == true && !previous.workspaceBusy && !previous.hasDraftChanges
            val publish = allowLiveApply && clean && PolicyInventoryChange.isAddition(adopted, incoming)
            return ExpertInventorySync(if (publish) previous.tun else null)
        }
    }
}
