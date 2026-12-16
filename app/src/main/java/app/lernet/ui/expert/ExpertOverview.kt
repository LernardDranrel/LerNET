package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.outputReading
import app.lernet.engine.policy.tunnelHealth
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.DirectFamilyPanel
import app.lernet.ui.controls.ExpertConnectionConsole
import app.lernet.ui.controls.ExpertConsoleSource
import app.lernet.ui.controls.ExpertConsoleState
import app.lernet.ui.controls.ExpertTemplatePicker
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentJackRow
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.ReadingKey
import app.lernet.ui.controls.TemplateChoices
import app.lernet.ui.routes.branchRuleCondition
import app.lernet.ui.routes.branchRuleTitle

@Composable
internal fun ExpertPages.Overview(sectionStates: SaveableStateHolder, reduced: Boolean) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (session.permissionDenied) {
            Text(stringResource(denial), color = MaterialTheme.colorScheme.error)
        }
        ExpertTemplatePicker(
            TemplateChoices(
                remember(state.templates) { state.templates.map { it.id to it.name } },
                selectedId = state.selectedTemplateId,
                protectedId = state.appliedTemplateId,
                catalog = state.templates,
            ),
            enabled = edits.onTemplateChange != null &&
                state.storageError == null &&
                !runtime.workspaceBusy,
            onChange = { action -> edits.onTemplateChange?.invoke(action) },
        )
        ExpertTemplateState(state, session.onIntent) { selectSection(ExpertSection.SCHEMA) }
        ExpertStatus(state, session.onIntent, session.onStart, reduced) {
            sectionStates.removeState(ExpertSection.EXITS)
            selectSection(ExpertSection.EXITS)
        }
        ExpertTiles(runtime, state, bundle.profiles.size) { next ->
            if (next == ExpertSection.EXITS) sectionStates.removeState(ExpertSection.EXITS)
            selectSection(next)
        }
        DeviceRuleOverview(
            runtime.draft, bundle, runtime.hasDraftChanges,
            runtime.appliedPolicy != null && runtime.appliedPolicy != runtime.saved
        ) { id ->
            details.requestedDeviceRule = id
            selectSection(ExpertSection.SCHEMA)
        }
        ExpertPultSettings(
            policy = runtime.draft,
            onOpenDns = { details.dnsEditor = runtime.draft.dns },
            onOpenHealth = { details.healthEditor = runtime.draft.health },
            dnsEnabled = edits.onSaveDns != null,
            healthEnabled = edits.onSaveHealth != null,
        )
    }
}

@Composable
private fun ExpertTemplateState(state: ExpertUiState, onIntent: (ExpertIntent) -> Unit, openSchema: () -> Unit) {
    val runtime = requireNotNull(state.runtime)
    val running = runtime.phase == ExpertSessionPhase.RUNNING
    val pending = running && runtime.hasPendingPolicy()
    if (!pending && !runtime.hasDraftChanges) return
    val active = state.templates.find { it.id == state.appliedTemplateId }?.name
    val capabilities = runtime.capabilities
    val live = capabilities.preservesTun && capabilities.atomicRules && capabilities.independentExits
    Column(Modifier.fillMaxWidth().testTag("expert_pult_schema")) {
        if (pending) ActivePolicyNotice(active, state.appliedTemplateId != state.selectedTemplateId)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            state.inventory?.let { ExpertReviewKey(runtime, it) }
            when {
                runtime.hasDraftChanges -> InstrumentAuxKey(openSchema) { Text(stringResource(R.string.expert_template_open_draft)) }
                pending && live -> InstrumentCommand({ onIntent(ExpertIntent.ApplySaved) }, enabled = !runtime.applying) {
                    Text(stringResource(if (runtime.applying) R.string.expert_applying else R.string.expert_template_apply))
                }
                pending -> ExpertHint(R.string.expert_hot_unavailable)
            }
        }
    }
}

@Composable
private fun ActivePolicyNotice(active: String?, otherTemplate: Boolean) {
    val text = if (active != null && otherTemplate) {
        stringResource(R.string.expert_template_active, active)
    } else {
        stringResource(R.string.expert_template_previous)
    }
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

private fun activeTemplateLabel(state: ExpertUiState, runtime: ExpertRuntimeState, running: Boolean): String {
    val templateId = if (runtime.appliedPolicy != null && running) state.appliedTemplateId else state.selectedTemplateId
    val template = state.templates.firstOrNull { it.id == templateId }?.name
    return template?.let { "Схема «$it»" }.orEmpty()
}

@Composable
private fun ExpertStatus(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    onStart: () -> Unit,
    reducedMotion: Boolean,
    openExits: () -> Unit,
) {
    val runtime = requireNotNull(state.runtime)
    val health = runtime.tunnelHealth
    val pult = ExpertPult.status(runtime)
    val enabled = !runtime.workspaceBusy
    val running = ExpertPult.running(pult)
    val label = activeTemplateLabel(state, runtime, running)
    val problem = runtime.networkReason ?: runtime.errors.firstOrNull() ?: stringResource(R.string.expert_lamp_error)
    val headline = if (pult == PultStatus.PROBLEM) {
        problem
    } else {
        ExpertPult.headline(pult, runtime.networkRecovering && runtime.networkReason != null)
    }
    val hint = runtime.networkReason?.takeUnless { it == headline || (runtime.networkRecovering && pult == PultStatus.CHECKING) } ?: label
    ExpertConnectionConsole(
        ExpertConsoleState(
            status = pult,
            health = health,
            checked = runtime.desiredEnabled,
            enabled = enabled,
            runningSinceEpochMs = runtime.runningSinceEpochMs,
            statusText = headline,
            statusHint = hint,
        ),
        onCheckedChange = { if (it) onStart() else onIntent(ExpertIntent.Stop) },
        source = consoleSource(runtime, requireNotNull(state.inventory), running),
        onOpenExits = openExits,
        reducedMotion = reducedMotion,
    )
    runtime.directNetwork?.takeIf { running }?.let { DirectFamilyPanel(it) }
    runtime.errors.filterNot { it == headline }.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
    state.restoreWarning?.let {
        Text(it, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
    }
    ExpertInactiveProtections(state)
    if (runtime.phase == ExpertSessionPhase.STARTING) {
        InstrumentKey({ onIntent(ExpertIntent.Stop) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.expert_cancel_start)) }
    }
    if (runtime.phase == ExpertSessionPhase.FAILED) {
        InstrumentCommand({ onIntent(ExpertIntent.Stop) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.expert_stop)) }
    }
}

@Composable
private fun consoleSource(runtime: ExpertRuntimeState, inventory: TransferBundle, running: Boolean): ExpertConsoleSource {
    val policy = runtime.appliedPolicy?.takeIf { running } ?: runtime.saved
    val observation = runtime.outputReading.takeIf { running }
    val target = observation?.target ?: policy.device.defaultTarget
    val sourceName = when (target) {
        is PolicyTarget.Profile -> inventory.profiles.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Folder -> inventory.groups.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Channel -> policy.channels.firstOrNull { it.id == target.id }?.name
        else -> null
    } ?: targetTitle(target, inventory, policy)
    val physicalName = observation?.physical?.let { key ->
        inventory.profiles.firstOrNull { it.id == key.profileId }?.name ?: "Кассета из сеанса"
    }
    return ExpertConsoleSource(
        target, sourceName, phase = observation?.phase, latencyMs = observation?.latencyMs,
        physicalName = physicalName, coveredFailures = observation?.coveredFailures ?: 0,
    )
}

@Composable
internal fun ExpertInactiveProtections(state: ExpertUiState) {
    val runtime = state.runtime ?: return
    val bundle = state.inventory ?: return
    val names = (listOf(runtime.draft.device) + runtime.draft.trees).flatMap { it.nodes }
        .associateBy { it.id }
    runtime.inactiveProtections.forEach { inactive ->
        Text(
            stringResource(
                R.string.expert_inactive_protection,
                names[inactive.nodeId]?.title?.ifBlank {
                    stringResource(R.string.expert_rule_unnamed)
                } ?: inactive.nodeId,
                scopeTitle(inactive.scope, bundle)
            ),
            color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun DeviceRuleOverview(
    policy: NetworkPolicy,
    bundle: TransferBundle,
    draft: Boolean,
    pending: Boolean,
    open: (String?) -> Unit,
) {
    val roots = remember(policy.device) {
        PolicyBranchEditing.displayTree(policy.device).nodes
            .filter { it.parentId == null && !it.detached }.sortedWith(compareBy({ it.sortIndex }, { it.id }))
    }
    InstrumentPlate(Modifier.testTag("pult_device_rules")) {
        Text("Правила устройства", style = MaterialTheme.typography.titleMedium)
        if (draft || pending) {
            Text(
                if (draft) "Черновик" else "Сохранено · ждёт применения",
                style = MaterialTheme.typography.labelMedium, color = LightGuide.hold
            )
        }
        roots.take(3).forEach { node ->
            InstrumentJackRow(
                branchRuleTitle(node),
                branchRuleCondition(node), targetTitle(node.target, bundle, policy),
                { open(node.id) }, Modifier.testTag("pult_rule_" + node.id)
            )
        }
        InstrumentAuxKey({ open(null) }, Modifier.fillMaxWidth()) { Text("Вся схема") }
    }
}

@Composable
private fun ExpertPultSettings(
    policy: NetworkPolicy,
    onOpenDns: () -> Unit,
    onOpenHealth: () -> Unit,
    dnsEnabled: Boolean,
    healthEnabled: Boolean,
) {
    Column(Modifier.fillMaxWidth().testTag("expert_pult_settings")) {
        ExpertLinkRow(
            stringResource(R.string.expert_dns_row),
            if (policy.dns.mode == PolicyDnsMode.SYSTEM) {
                stringResource(
                    R.string.expert_dns_system
                )
            } else {
                policy.dns.server
            },
            enabled = dnsEnabled, tag = "expert_pult_dns", onClick = onOpenDns,
        )
        HorizontalDivider()
        ExpertLinkRow(
            stringResource(R.string.expert_health_row),
            stringResource(
                R.string.expert_template_health_interval,
                expertSecondsInput(policy.health.minimumIntervalMs), expertSecondsInput(policy.health.maximumIntervalMs)
            ),
            enabled = healthEnabled, tag = "expert_pult_health", onClick = onOpenHealth,
        )
    }
}

/** Audit X1 (mockup m4): three tiles that lead to Конфиги, События and Защита instead of a long text link. */
@Composable
private fun ExpertTiles(
    runtime: ExpertRuntimeState,
    state: ExpertUiState,
    profileCount: Int,
    open: (ExpertSection) -> Unit
) {
    val active = runtime.connections.count { it.active == true }
    // The Windows overview uses the same protection status rule.
    val failureGuard = state.environment?.crashProtectionVerified == true
    val dnsGuard = true // The Android VPN service owns the policy DNS path.
    val protectionOk = ExpertWords.protectionOk(
        runtime.inactiveNodeIds.size, failureGuard, dnsGuard,
    )
    val words = ExpertWords
    val exitsReady = runtime.exits.takeIf { it.isNotEmpty() }?.let { exits ->
        stringResource(R.string.expert_panel_ready_exits, exits.count { it.phase == ExitPhase.READY }, exits.size)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val asRows = maxWidth < 280.dp || maxWidth / LocalDensity.current.fontScale < 280.dp
        val tiles: @Composable (Modifier) -> Unit = { tile ->
            ExpertTile(
                stringResource(R.string.expert_tile_exits), stringResource(R.string.expert_library_total, profileCount),
                tile.testTag("expert_tile_exits"), asRows, detail = exitsReady
            ) { open(ExpertSection.EXITS) }
            ExpertTile(
                stringResource(R.string.expert_tile_connections), words.connectionsValue(active),
                tile.testTag("expert_open_events"), asRows
            ) { open(ExpertSection.JOURNAL) }
            ExpertTile(
                stringResource(R.string.expert_tile_protection),
                if (state.environment == null) "Нет данных" else words.protectionValue(protectionOk),
                tile.testTag("expert_tile_safety"), asRows, warn = !protectionOk
            ) { open(ExpertSection.SAFETY) }
        }
        if (asRows) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tiles(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) { tiles(Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

@Composable
private fun ExpertTile(
    title: String,
    value: String,
    modifier: Modifier,
    asRow: Boolean,
    warn: Boolean = false,
    detail: String? = null,
    onClick: () -> Unit
) {
    ReadingKey(
        title, value, modifier, asRow,
        ink = if (warn) LightGuide.warning else LightGuide.ink,
        detail = detail, onClick = onClick
    )
}
