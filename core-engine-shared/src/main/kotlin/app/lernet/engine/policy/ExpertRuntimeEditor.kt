package app.lernet.engine.policy

import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasEditing
import app.lernet.routing.policy.PolicyDraftMerge
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.normalizedFolderSelections
import kotlinx.coroutines.CancellationException

/** All durable draft writes and deferred inventory changes run under the session mutex. */
internal class ExpertRuntimeEditor(
    private val session: PolicyApplySession,
    private val platform: RoutePlatform,
    private val persistence: ExpertPolicyPersistence,
    initialInventory: PolicyInventory,
    private val report: ExpertRuntimeReport,
) {
    var inventory = initialInventory
        private set
    private var compiledPolicy = session.draft
    private var compiledInventory = inventory
    private var compiledDraft = PolicyProgramCompiler.compile(compiledPolicy, compiledInventory, platform)
    private var deferredWorkspace: ExpertIntent.WorkspaceChanged? = null

    fun handle(intent: ExpertIntent.Workspace, expected: ExpertEditorVersion?) {
        when (intent) {
            is ExpertIntent.Edit -> edit(intent.policy)
            is ExpertIntent.EditChecked -> edit(PolicyDraftMerge.merge(intent.base, intent.policy, session.draft))
            is ExpertIntent.UpdateLayout -> {
                // A move can merge with newer semantic edits. Clearing the canvas requires an exact version.
                if (intent.clear) expected?.requireCurrent(report.value)
                edit(PolicyCanvasEditing.update(session.draft, intent.scope, intent.points, intent.clear, inventory))
            }
            ExpertIntent.SaveDraft -> {
                expected?.requireCurrent(report.value)
                save()
            }
            ExpertIntent.DiscardDraft -> {
                expected?.requireCurrent(report.value)
                replaceDraft(session.saved)
            }
            ExpertIntent.RestoreAppliedToDraft -> {
                expected?.requireCurrent(report.value)
                val applied = report.value.appliedPolicy
                if (applied != null) {
                    replaceDraft(applied)
                } else {
                    report.reason(ExpertReasonLevel.WARNING, "Работающая версия схемы не подтверждена.")
                }
            }
            is ExpertIntent.InventoryChanged -> refresh(intent.inventory)
            is ExpertIntent.WorkspaceChanged -> replaceWorkspace(intent)
        }
    }

    private fun edit(policy: NetworkPolicy) {
        session.edit(policy)
        persistDraft()
    }

    private fun save() {
        if (!session.hasDraftChanges) {
            if (report.value.draftPersistenceError != null) persistDraft()
            return
        }
        try {
            val errors = session.save(inventory) { persistence.persist(it, it) }
            val issue = report.value.draftPersistenceError.takeUnless { errors.isEmpty() }
            report.value = report.value.copy(errors = (errors + listOfNotNull(issue)).distinct(), draftPersistenceError = issue)
            if (errors.isEmpty()) report.reason(ExpertReasonLevel.INFO, "Схема сохранена. Работающие правила меняются после применения.")
        } catch (failure: Exception) {
            reportPersistenceFailure("Не удалось сохранить схему", failure)
        }
    }

    private fun refresh(next: PolicyInventory) {
        inventory = next
        val candidate = PolicyProgramCompiler.compile(session.saved, inventory, platform)
        report.value = report.value.copy(errors = report.errorsWithPersistence(candidate.errors.map { it.message }))
    }

    private fun replaceWorkspace(intent: ExpertIntent.WorkspaceChanged) {
        if (session.replaceWorkspace(intent.saved, intent.draft)) {
            refresh(intent.inventory)
        } else {
            if (session.state.phase == PolicyApplyPhase.APPLYING && intent.saved.revision >= session.saved.revision) {
                deferredWorkspace = intent
            }
            report.reason(
                ExpertReasonLevel.WARNING,
                "Обновление рабочей области отложено: применяется схема либо получена старая версия.",
            )
        }
    }

    fun snapshot(state: ExpertRuntimeState): ExpertRuntimeState {
        if (session.state.phase != PolicyApplyPhase.APPLYING) {
            deferredWorkspace?.let { pending ->
                deferredWorkspace = null
                if (session.replaceWorkspace(pending.saved, pending.draft)) inventory = pending.inventory
            }
        }
        if (compiledPolicy !== session.draft || compiledInventory !== inventory) {
            compiledDraft = PolicyProgramCompiler.compile(session.draft, inventory, platform)
            compiledPolicy = session.draft
            compiledInventory = inventory
        }
        return state.copy(
            saved = session.saved,
            draft = session.draft,
            errors = report.errorsWithPersistence(state.errors),
            inactiveNodeIds = compiledDraft.inactiveNodeIds,
            inactiveProtections = compiledDraft.inactiveProtections,
            draftErrors = compiledDraft.errors.map { it.message },
        )
    }

    /** Persist the confirmed VPN path before stopping Simple. A stale prompt never replaces newer user rules. */
    fun prepareVpnHandover(expected: NetworkPolicy, target: PolicyTarget.Profile): Boolean {
        val current = report.value
        val idle = current.phase in setOf(ExpertSessionPhase.STOPPED, ExpertSessionPhase.FAILED) && current.tun == null && !current.applying
        if (!idle || session.saved != expected || !ExpertVpnHandover.available(session.saved, session.draft)) {
            val message = "Схема изменилась. Проверь основной путь и повтори включение."
            report.value = current.copy(errors = listOf(message))
            report.reason(ExpertReasonLevel.WARNING, message)
            return false
        }
        val next = expected.copy(
            revision = Math.addExact(expected.revision, 1),
            device = expected.device.copy(defaultTarget = target)
        )
        val program = PolicyProgramCompiler.compile(next, inventory, platform)
        if (!program.isValid) {
            report.value = current.copy(errors = program.errors.map { it.message })
            return false
        }
        try {
            persistence.persist(next, next)
        } catch (failure: Exception) {
            reportPersistenceFailure("Не удалось сохранить основной VPN-путь", failure)
            return false
        }
        check(session.replaceWorkspace(next, next)) { "Confirmed handover policy could not be adopted" }
        report.value = report.value.copy(draftPersistenceError = null)
        report.reason(ExpertReasonLevel.INFO, "Текущий VPN выбран основным путём Эксперта.")
        return true
    }

    /** Discarding or replacing a draft must leave the previous version recoverable on a failed write. */
    private fun replaceDraft(policy: NetworkPolicy) {
        val next = policy.normalizedFolderSelections().copy(revision = session.saved.revision)
        try {
            persistence.persist(session.saved, next)
            session.edit(next)
            report.value = report.value.copy(errors = emptyList(), draftPersistenceError = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = "Черновик остался без изменений. Не удалось записать замену. ${safeExpertMessage(failure)}"
            report.value = report.value.copy(errors = report.errorsWithPersistence(listOf(message)))
            report.reason(ExpertReasonLevel.ERROR, message)
        }
    }

    private fun persistDraft() {
        try {
            persistence.persist(session.saved, session.draft)
            report.value = report.value.copy(errors = emptyList(), draftPersistenceError = null)
        } catch (failure: Exception) {
            reportPersistenceFailure("Черновик в памяти; сохранение на диск не удалось", failure)
        }
    }

    private fun reportPersistenceFailure(prefix: String, failure: Exception) {
        val message = "$prefix: ${safeExpertMessage(failure)}"
        report.value = report.value.copy(errors = listOf(message), draftPersistenceError = message)
        report.reason(ExpertReasonLevel.ERROR, message)
    }
}
