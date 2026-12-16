package app.lernet.desktop

import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.policy.ExpertVpnHandover
import app.lernet.routing.policy.NetworkPolicy
import java.util.concurrent.atomic.AtomicBoolean

/** The launch identity lives only in this process. A change in live counters is immaterial. */
internal class WindowsModeOrigin(
    val saved: StoredState,
    val generation: Long,
    val desired: Boolean,
    val status: TunnelStatus,
    val attempt: Long,
    val launched: WindowsLaunchSnapshot?,
    val vpnProfileId: String?,
) {
    val idle: Boolean get() = !desired && launched == null && (status == TunnelStatus.STOPPED || status == TunnelStatus.FAILED)
    fun sameAs(other: WindowsModeOrigin?) = other != null &&
        other.generation == generation &&
        other.desired == desired &&
        other.status == status &&
        other.attempt == attempt &&
        other.launched === launched &&
        other.vpnProfileId == vpnProfileId &&
        other.saved == saved
}

/** Independent of the mutable screen and of the length of the system preflight. */
internal class WindowsExpertRequest private constructor(
    val source: WindowsModeOrigin,
    val epoch: Long,
    val template: String,
    val saved: NetworkPolicy,
    val draft: NetworkPolicy,
    val keepProfile: String?,
    val profileName: String?,
    val templateName: String,
) {
    private val open = AtomicBoolean(true)
    fun cancel() {
        open.set(false)
    }

    fun matches(state: ExpertUiState) = ready(state) &&
        state.selectedTemplateId == template &&
        state.saved == saved &&
        state.draft == draft &&
        state.templateChoices.singleOrNull { it.id == template }?.name == templateName

    fun consume(state: ExpertUiState, current: WindowsModeOrigin?, gate: DesktopExpertStartGate): Boolean =
        open.compareAndSet(true, false) && matches(state) && source.sameAs(current) && gate.isCurrent(epoch)

    companion object {
        const val CHANGED = "Подключение или схема изменились. Проверьте текущий путь и повторите включение."
        private fun ready(state: ExpertUiState) = state.workspaceReady &&
            state.workspaceError == null &&
            !state.busy &&
            !state.protection.changing &&
            state.tunnelIdentity == null &&
            state.phase in setOf(ExpertPhase.STOPPED, ExpertPhase.FAILED)

        fun capture(source: WindowsModeOrigin?, epoch: Long, state: ExpertUiState): WindowsExpertRequest? {
            if (source == null || !ready(state)) return null
            val keep = source.vpnProfileId?.takeIf { ExpertVpnHandover.available(state.saved, state.draft) }
            val profile = source.saved.profiles.firstOrNull { it.id == keep }
            if (keep != null && profile == null) return null
            val name = state.templateChoices.singleOrNull { it.id == state.selectedTemplateId }?.name ?: return null
            return WindowsExpertRequest(
                source, epoch, state.selectedTemplateId, state.saved, state.draft,
                keep, profile?.name, name
            )
        }
    }
}

/** Checked again after asynchronous preparation and under the Simple connection lock. */
internal class WindowsExpertAdmission(
    private val simple: DesktopController,
    val source: WindowsModeOrigin,
    private val current: () -> Boolean,
) {
    @Volatile private var reservation: Long? = null

    fun allowed(): Boolean {
        if (!current()) return false
        val ticket = reservation
        return if (ticket == null) {
            source.sameAs(simple.expertOrigin())
        } else {
            simple.expertReservationCurrent(ticket, source.saved)
        }
    }

    fun reserve() {
        check(reservation == null)
        reservation = simple.reserveExpertMode(source, current)
    }
}

/** A retry after a missing adapter is scoped to the same user decision. */
internal class WindowsExpertAttempt(
    val source: WindowsModeOrigin,
    val epoch: Long,
    val template: String?,
    val saved: NetworkPolicy?,
    val draft: NetworkPolicy?,
    val keepProfile: String? = null,
    val atSignIn: Boolean = false,
) {
    fun retry(ticket: Long, template: String, saved: NetworkPolicy, draft: NetworkPolicy) =
        WindowsExpertAttempt(source, ticket, template, saved, draft, atSignIn = atSignIn)
}
