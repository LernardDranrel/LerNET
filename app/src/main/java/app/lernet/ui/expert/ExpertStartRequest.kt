package app.lernet.ui.expert

import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleModeOrigin
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.ExpertVpnHandover
import app.lernet.routing.policy.NetworkPolicy
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What was actually shown when the user requested Expert. No raw inventory or
 * policies in saved state, intent extras or generated toString implementations.
 */
internal class ExpertStartRequest private constructor(
    val epoch: Long,
    val templateId: String,
    val source: SimpleModeOrigin,
    val saved: NetworkPolicy,
    private val draft: NetworkPolicy,
    private val inventory: TransferBundle,
    val templateName: String?,
) {
    private val answered = AtomicBoolean()

    val handover = inventory.profiles.firstOrNull {
        source.state == ConnectionState.CONNECTED &&
            source.mode == RunMode.FULL_VPN &&
            it.id == source.profileId &&
            it.selectedOutboundId == source.outboundId &&
            ExpertVpnHandover.available(saved, draft)
    }

    /** UI guard only. Approval.matches also checks the actual service generation. */
    fun matches(state: ExpertUiState): Boolean = !answered.get() &&
        state.storageError == null &&
        state.selectedTemplateId == templateId &&
        state.inventory == inventory &&
        state.templates.singleOrNull { it.id == templateId }?.name == templateName &&
        state.runtime?.let { it.readyToStart() && it.saved == saved && it.draft == draft } == true

    /** A dismissed dialog or repeated callback cannot grant a different mode. */
    fun confirm(keepVpn: Boolean): Approval? {
        if (!answered.compareAndSet(false, true) || keepVpn && handover == null) return null
        return Approval(this, if (keepVpn) handover?.id else null)
    }

    fun dismiss() {
        answered.set(true)
    }

    class Approval internal constructor(val request: ExpertStartRequest, val handoverId: String?) {
        fun matches(
            templateId: String,
            live: ExpertRuntimeState?,
            inventory: TransferBundle?,
            source: SimpleModeOrigin,
        ): Boolean = request.templateId == templateId &&
            request.source == source &&
            live != null &&
            live.readyToStart() &&
            live.saved == request.saved &&
            live.draft == request.draft &&
            request.inventory == inventory
    }

    companion object {
        fun capture(state: ExpertUiState, source: SimpleModeOrigin, epoch: Long): ExpertStartRequest? {
            val runtime = state.runtime ?: return null
            val inventory = state.inventory ?: return null
            if (source.cleanup != EngineCleanup.NONE || !runtime.readyToStart() || state.storageError != null) return null
            return ExpertStartRequest(
                epoch, state.selectedTemplateId, source, runtime.saved, runtime.draft, inventory,
                state.templates.singleOrNull { it.id == state.selectedTemplateId }?.name
            )
        }
    }
}

private fun ExpertRuntimeState.readyToStart() = tun == null &&
    !applying &&
    (phase == ExpertSessionPhase.STOPPED || phase == ExpertSessionPhase.FAILED)
