@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.DirectFamilyPanel
import app.lernet.ui.controls.ExpertConnectionConsole
import app.lernet.ui.controls.ExpertConsoleSource
import app.lernet.ui.controls.ExpertConsoleState
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.ReadingKey

internal const val EMPTY_OVERVIEW_HINT =
    "Когда появится трафик, здесь будут видны приложения, адреса и сработавшие правила. " +
        "Уже сейчас можно проверить путь на примере без подключения."

@Composable
internal fun ExpertLiveOverview(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier,
    confirm: (ExpertIntent) -> Unit,
    openPage: (ExpertPage) -> Unit,
    editRule: (String) -> Unit,
) {
    ExpertScrollableColumn(modifier.fillMaxSize(), spacing = 8) {
        TunControl(state, onIntent, confirm) { openPage(ExpertPage.EXITS) }
        ExpertSummaryTiles(state, openPage)
        val tree = remember(state.draft.device) { PolicyBranchEditing.displayTree(state.draft.device) }
        val roots = remember(tree) {
            tree.nodes.filter { it.parentId == null && !it.detached }
                .sortedWith(compareBy({ it.sortIndex }, { it.id }))
        }
        ExpertPanel("Правила устройства", Modifier.fillMaxWidth(), trailing = {
            InstrumentAuxKey(onClick = { openPage(ExpertPage.ROUTES) }) { Text("Вся схема") }
        }) {
            if (state.hasDraftChanges || (state.appliedRevision != null && state.hasUnappliedChanges)) {
                Text(
                    if (state.hasDraftChanges) "Черновик" else "Сохранено · ждёт применения",
                    fontSize = 13.sp, color = ExpertColors.amber
                )
            }
            roots.take(3).forEach { node ->
                HorizontalDivider(color = ExpertColors.border)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !state.busy, onClickLabel = "Изменить правило") { editRule(node.id) }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        policyNodeTitle(node), Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = if (node.enabled) ExpertColors.text else ExpertColors.muted
                    )
                    Text(
                        policyNodeTargetLabel(node, tree, state), Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = ExpertColors.blue, fontSize = 13.sp
                    )
                    Text("›", color = ExpertColors.muted)
                }
            }
        }
    }
}

/** Three counters, each a link to the one page where the details live; no number is repeated elsewhere on the pult. */
@Composable
internal fun ExpertSummaryTiles(state: ExpertUiState, openPage: (ExpertPage) -> Unit) {
    val words = ExpertWords
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val readiness = state.exits.takeIf { it.isNotEmpty() }?.let { exits ->
            val ready = exits.count { it.phase == ExitPhase.READY }
            "Выходы готовы · $ready из ${exits.size}"
        }
        SummaryTile(
            words.TILE_EXITS,
            "${state.profiles.size} всего",
            Modifier.weight(1f).testTag("expert_exits_open"),
            detail = readiness
        ) {
            openPage(ExpertPage.EXITS)
        }
        SummaryTile(words.TILE_CONNECTIONS, words.connectionsValue(state.connections.count { it.active == true }), Modifier.weight(1f)) {
            openPage(ExpertPage.EVENTS)
        }
        val guarded = words.protectionOk(
            inactiveCount = state.inactiveReasons.size,
            failureGuardOk = state.protection.exitFailureEnforced,
            dnsGuardOk = state.protection.dnsFollowsPolicy,
        )
        SummaryTile(
            words.TILE_PROTECTION, words.protectionValue(guarded), Modifier.weight(1f),
            valueColor = if (guarded) ExpertColors.green else ExpertColors.amber,
        ) { openPage(ExpertPage.PROTECTION) }
    }
}

@Composable
private fun SummaryTile(
    title: String,
    value: String,
    modifier: Modifier,
    valueColor: Color = ExpertColors.text,
    detail: String? = null,
    onClick: () -> Unit,
) {
    ReadingKey(
        title, value, modifier.fillMaxHeight(),
        ink = valueColor, detail = detail, onClick = onClick
    )
}

@Composable
private fun TunControl(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    confirm: (ExpertIntent) -> Unit,
    openExits: () -> Unit,
) {
    val pult = state.pultStatus
    val running = ExpertPult.running(pult)
    val changing = state.phase in setOf(ExpertPhase.STARTING, ExpertPhase.STOPPING, ExpertPhase.APPLYING)
    val source = consoleSource(state, running)
    val templateId = if (state.applied != null && running) state.appliedTemplateId else state.selectedTemplateId
    val template = state.templateChoices.firstOrNull { it.id == templateId }?.name
    val label = template?.let { "Схема «$it»" }.orEmpty()
    val headline = state.networkReason?.takeIf { pult == PultStatus.PROBLEM } ?: ExpertPult.headline(pult, state.waitingForNetwork)
    val hint = state.networkReason?.takeUnless { it == headline || state.waitingForNetwork }
        ?: if (pult == PultStatus.OFF && state.protection.systemGuardEnforced) {
            "Защита Windows блокирует обычный выход"
        } else {
            label
        }
    ExpertConnectionConsole(
        ExpertConsoleState(
            status = pult,
            health = state.tunnelHealth,
            checked = state.desiredEnabled,
            enabled = !state.busy && !changing,
            runningSinceEpochMs = state.runningSinceEpochMs,
            statusText = headline,
            statusHint = hint,
        ),
        onCheckedChange = { enable -> if (enable) onIntent(ExpertIntent.Start) else confirm(ExpertIntent.Stop) },
        source = source,
        onOpenExits = openExits,
        reducedMotion = state.reducedMotion,
    )
    state.directNetwork?.takeIf { running }?.let { DirectFamilyPanel(it) }
    when (state.phase) {
        ExpertPhase.STARTING -> InstrumentKey(onClick = { onIntent(ExpertIntent.Stop) }) { Text("Отменить запуск") }
        ExpertPhase.FAILED -> InstrumentKey(onClick = { confirm(ExpertIntent.Stop) }, enabled = !state.busy) {
            Text("Завершить остановку")
        }
        else -> Unit
    }
}

private fun consoleSource(state: ExpertUiState, running: Boolean): ExpertConsoleSource {
    val policy = state.applied?.takeIf { running } ?: state.saved
    val observation = state.outputReading.takeIf { running }
    val target = observation?.target ?: policy.device.defaultTarget
    val sourceName = when (target) {
        is PolicyTarget.Profile -> state.profiles.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Folder -> state.folders.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Channel -> policy.channels.firstOrNull { it.id == target.id }?.name
        else -> null
    } ?: ExpertPolicyEditing.targetName(target, state)
    val physicalName = observation?.physical?.let { key ->
        state.profiles.firstOrNull { it.id == key.profileId }?.name ?: "Кассета из сеанса"
    }
    return ExpertConsoleSource(
        target, sourceName, phase = observation?.phase, latencyMs = observation?.latencyMs,
        physicalName = physicalName, coveredFailures = observation?.coveredFailures ?: 0,
    )
}
