package app.lernet.desktop.expert

import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.LightGuide

/** The right-hand strip separates what is running from what the user is editing. */
internal fun expertInspection(state: ExpertUiState, open: (ExpertPage) -> Unit): List<InspectorReading> = buildList {
    val status = state.pultStatus
    val current = ExpertPult.running(status) && state.appliedRevision != null
    val live = state.templateChoices.find { it.id == state.appliedTemplateId }
    val chosen = state.templateChoices.find { it.id == state.selectedTemplateId }
    val tone = when (status) {
        PultStatus.WORKING -> LightGuide.success
        PultStatus.PROBLEM, PultStatus.HOLDING -> LightGuide.problem
        PultStatus.OFF -> LightGuide.muted
        else -> LightGuide.warning
    }
    add(InspectorReading("Туннель", ExpertPult.headline(status, state.waitingForNetwork), tone, state.networkReason ?: state.error))
    if (current) {
        val template = live?.name ?: if (state.applied == state.saved) chosen?.name else null
        add(
            InspectorReading(
                "В работе", listOfNotNull(template, "версия ${state.appliedRevision}").joinToString(" · "), tone,
                "Новые соединения идут по подтверждённой схеме. Уже открытые могут остаться на предыдущей версии."
            )
        )
    }
    draft(state, chosen?.name, current, open)
    if (current) exits(state, open)
    history(state, current, open)
    tools(state, open)
}

private fun MutableList<InspectorReading>.exits(state: ExpertUiState, open: (ExpertPage) -> Unit) {
    val exit = state.outputReading
    val trouble = state.exits.count { it.phase == ExitPhase.FAILED || it.phase == ExitPhase.DEGRADED }
    if (exit != null) {
        val name = exit.physical?.let { key -> state.profiles.find { it.id == key.profileId }?.name }
            ?: when (exit.target) {
                PolicyTarget.Direct -> "Напрямую"
                PolicyTarget.Block -> "Запрет"
                else -> "Выход пока не подтверждён"
            }
        add(
            InspectorReading(
                "По умолчанию", listOfNotNull(name, exit.latencyMs?.let { "HTTPS · $it мс" }).joinToString(" · "),
                if (exit.latencyMs != null) LightGuide.success else LightGuide.muted, open = { open(ExpertPage.EXITS) }
            )
        )
    }
    val working = state.exits.count { it.phase == ExitPhase.READY }
    val sleeping = state.exits.count { it.phase == ExitPhase.SLEEPING }
    val exits = if (state.exits.isEmpty()) {
        "Нет данных о выходах"
    } else {
        listOfNotNull(
            "Готовы · $working",
            "Спят · $sleeping".takeIf { sleeping > 0 }, "Сбой · $trouble".takeIf { trouble > 0 }
        ).joinToString("\n")
    }
    add(
        InspectorReading(
            "Выходы", exits, if (trouble > 0) LightGuide.hold else LightGuide.muted,
            open = { open(ExpertPage.EXITS) }
        )
    )
    state.directNetwork?.let { facts ->
        add(
            InspectorReading(
                "Сеть устройства", ExpertWords.directFamilies(facts),
                evidence =
                ExpertWords.directEvidence(facts)
            )
        )
    }
}

private fun MutableList<InspectorReading>.history(state: ExpertUiState, current: Boolean, open: (ExpertPage) -> Unit) {
    val active = state.connections.count { it.active == true }
    val retired = state.connections.count { it.active == true && it.policyRevision != null && it.policyRevision != state.appliedRevision }
    if (current || state.connections.isNotEmpty()) {
        val transmissions = listOfNotNull(
            if (current) "Активны · $active" else "В истории · ${state.connections.size}",
            "По прежней схеме · $retired".takeIf { current && retired > 0 },
            "Часть истории вытеснена".takeIf { state.connectionHistoryTruncated },
        )
        add(InspectorReading("Соединения", transmissions.joinToString("\n"), open = { open(ExpertPage.EVENTS) }))
    }
}

private fun MutableList<InspectorReading>.tools(state: ExpertUiState, open: (ExpertPage) -> Unit) {
    val guard = state.protection
    add(
        InspectorReading(
            "Защита Windows", if (guard.systemGuardEnforced) "Включена" else "Не подтверждена",
            if (guard.systemGuardEnforced) LightGuide.success else LightGuide.muted, open = { open(ExpertPage.PROTECTION) }
        )
    )
    if (state.workspaceReady) {
        add(InspectorReading("Проверить путь", "Расчёт без отправки пакета", open = { open(ExpertPage.PREVIEW) }))
    }
}

private fun MutableList<InspectorReading>.draft(
    state: ExpertUiState,
    chosen: String?,
    current: Boolean,
    open: (ExpertPage) -> Unit,
) {
    if (!current || state.hasDraftChanges || state.hasUnappliedChanges) {
        val label = when {
            state.hasDraftChanges -> "Черновик"
            current -> "Ждёт применения"
            else -> "Выбранный шаблон"
        }
        add(
            InspectorReading(
                label, chosen ?: "Не выбран",
                if (current || state.hasDraftChanges) LightGuide.hold else LightGuide.muted,
                open = { open(ExpertPage.ROUTES) }
            )
        )
    }
}
