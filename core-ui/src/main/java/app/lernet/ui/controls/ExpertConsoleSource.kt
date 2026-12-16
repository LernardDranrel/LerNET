package app.lernet.ui.controls

import app.lernet.engine.policy.ExitPhase
import app.lernet.routing.policy.PolicyTarget

data class ExpertConsoleSource(
    val target: PolicyTarget,
    val name: String,
    val label: String = when (target) {
        PolicyTarget.Direct -> "Через сеть устройства"
        PolicyTarget.Block -> "Закрыть путь без правила"
        PolicyTarget.CurrentExit -> "Выход определяется схемой"
        is PolicyTarget.Profile -> "Выход по умолчанию"
        is PolicyTarget.Folder -> "Выбор из папки"
        is PolicyTarget.Channel -> "Общий выход"
    },
    val phase: ExitPhase? = null,
    val latencyMs: Long? = null,
    val physicalName: String? = null,
    val coveredFailures: Int = 0,
)
