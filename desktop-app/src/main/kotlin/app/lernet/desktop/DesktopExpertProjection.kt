package app.lernet.desktop

import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.desktop.expert.ExpertConnection
import app.lernet.desktop.expert.ExpertExit
import app.lernet.desktop.expert.ExpertExternalProfile
import app.lernet.desktop.expert.ExpertFolder
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertProfile
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.expert.description
import app.lernet.desktop.expert.displayId
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.outputReading
import app.lernet.engine.policy.tunnelHealth
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.map

/** Project an immutable observation without reading files or querying the native core. */
internal class DesktopExpertProjection(
    private val snapshot: ExpertRuntimeState,
    private val config: PolicyAssembledConfig?,
    private val acknowledged: DesktopExpertAck?,
    private val externalError: String?,
) {
    private val running = snapshot.phase == ExpertSessionPhase.RUNNING

    fun present(previous: ExpertUiState) = previous.copy(
        workspaceReady = true,
        workspaceError = null,
        saved = snapshot.saved, draft = snapshot.draft,
        nativeTunnel = snapshot.tun, draftErrors = snapshot.draftErrors.distinct(),
        policyHistory = snapshot.policyHistory,
        applied = snapshot.appliedPolicy, appliedRevision = snapshot.appliedRevision,
        outputReading = snapshot.outputReading, appliedProgram = snapshot.appliedProgram,
        appliedTemplateId = acknowledged?.takeIf { it.revision == snapshot.appliedRevision }?.templateId,
        tunnelIdentity = snapshot.tun?.let { "${it.instanceId} · ${it.interfaceId}" },
        capabilities = snapshot.capabilities,
        phase = if (snapshot.applying) ExpertPhase.APPLYING else ExpertPhase.valueOf(snapshot.phase.name),
        desiredEnabled = snapshot.desiredEnabled,
        runningSinceEpochMs = snapshot.runningSinceEpochMs,
        networkReason = snapshot.networkReason,
        tunnelHealth = snapshot.tunnelHealth,
        busy = snapshot.applying,
        error = externalError ?: projectedRuntimeError(snapshot),
        inactiveReasons = snapshot.inactiveNodeIds.associateWith(::inactiveReason),
        exits = exits(previous),
        connections = connections(),
        connectionHistoryLimit = snapshot.connectionHistoryLimit,
        historyClearing = snapshot.historyClearing, historyClearIssue = snapshot.historyClearIssue,
        historyChange = snapshot.historyChange,
        connectionHistoryTruncated = snapshot.connectionHistoryTruncated,
        connectionDroppedCount = snapshot.connectionDroppedCount,
        directNetwork = snapshot.directNetwork,
        events = snapshot.reasons,
        protection = previous.protection.copy(
            exitFailureEnforced = running && snapshot.appliedRevision != null,
            dnsFollowsPolicy = config?.dnsSafetyErrors?.isEmpty() == true && running,
            ipv6Covered = config != null && running
        ),
    )

    private fun inactiveReason(id: String): String =
        if (snapshot.inactiveProtections.any { it.nodeId == id }) {
            "Защита этой ветки здесь не действует: условие предназначено для другой платформы. " +
                "Ветка сохранена и не выполняется в Windows."
        } else {
            "Эта ветка предназначена для другой платформы или выключена вместе с родителем. " +
                "Она сохранена и не выполняется в Windows."
        }

    private fun exits(previous: ExpertUiState): List<ExpertExit> {
        val physicalExits = config?.exits?.associateBy { it.key }.orEmpty()
        val channels = snapshot.appliedPolicy?.channels.orEmpty().associate { it.id to it.name }
        val profiles = previous.profiles.associate { it.id to it.name }
        val folders = previous.folders.associate { it.id to it.name }
        return snapshot.exits.map { exit ->
            val physical = physicalExits[exit.key]
            val selected = snapshot.evidence.selected(exit.key)
            ExpertExit(
                id = exit.key.displayId(),
                name = profiles[exit.key.profileId] ?: exit.key.profileId,
                targetDescription = exit.key.description(channels, folders, selected),
                phase = exit.phase, profileId = exit.key.profileId, channelId = exit.key.channelId,
                latencyMs = exit.latencyMs, activeFlows = exit.activeFlows, pendingFlows = exit.pendingFlows,
                coldStart = physical?.lifecycle?.coldStart == true, reason = exit.reason,
                lastCheck = exit.lastCheckMs?.let { timeFormat.format(Instant.ofEpochMilli(it)) },
                canWake = physical != null && exit.canWake && !snapshot.applying,
                canSleep = physical != null && exit.canSleep && !snapshot.applying,
                folderId = exit.key.folderId, chosen = selected,
                drainingFlows = exit.drainingFlows,
            )
        }
    }

    private fun connections() = snapshot.connections.map { flow ->
        ExpertConnection(
            "${flow.identity?.instanceId.orEmpty()}:${flow.id}",
            flow.application?.takeIf { it.isNotBlank() }?.let(WindowsProcessIdentity::observationLabel)
                ?: "Владелец не определён ядром",
            flow.destination, flow.protocol, flow.decision,
            if (flow.nodeIds.isEmpty()) {
                "Ядро не передало путь по узлам для этого соединения."
            } else {
                "Ядро сопоставило соединение с ${flow.nodeIds.size} узлами " +
                    "версии ${flow.policyRevision ?: "не определена"}."
            },
            flow.nodeIds, flow.exit?.displayId(), flow.uploadedBytes, flow.downloadedBytes, flow.active,
            snapshot.protectedRule(flow),
            policyRevision = flow.policyRevision,
            startedAtMs = flow.startedAtMs,
            domain = flow.domain, destinationIp = flow.destinationIp, destinationPort = flow.destinationPort,
            sourceIp = flow.sourceIp, sourcePort = flow.sourcePort, processName = flow.processName,
            processPath = flow.application,
            network = flow.network, sniffedProtocol = flow.sniffedProtocol, geoCountry = flow.geoCountry,
            physicalNetwork = flow.physicalNetwork,
            observedAtMs = flow.observedAtMs, closedAtMs = flow.closedAtMs,
            errorReason = flow.errorReason, state = flow.state, lastUpdateAtMs = flow.lastUpdateAtMs,
            errorStage = flow.errorStage,
            closeReason = flow.closeReason,
            inspection = flow.inspection, detailsLimited = flow.detailsLimited,
            path = flow.path,
            countersKnown = flow.countersKnown, identity = flow.identity,
        )
    }

    companion object {
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
    }
}

internal fun ExpertUiState.withInventory(workspace: PolicyWorkspace, inventoryChanged: Boolean): ExpertUiState {
    val folderIndex = PolicyMigration.folderIndex(workspace.legacy)
    val suggestedTrees = PolicyMigration.effectiveScopes(workspace.legacy, folderIndex)
    return copy(
        workspaceReady = true,
        workspaceError = null,
        inventoryRevision = if (inventoryChanged) inventoryRevision + 1 else inventoryRevision,
        selectedTemplateId = workspace.selectedTemplateId,
        templateChoices = workspace.templateChoices,
        profiles = workspace.legacy.profiles.map { profile ->
            ExpertProfile(
                profile.id, profile.name, folderIndex[profile.id],
                profile.outbounds.firstOrNull { outbound -> outbound.id == profile.selectedOutboundId }?.type.orEmpty(),
                interfaceBinding = ExternalExitProfiles.binding(profile),
                subscriptionUrl = profile.subscriptionUrl,
                requiredPlatform = ExternalExitProfiles.platformRequirement(profile),
                suggestedTree = suggestedTrees.getValue(profile.id),
            )
        },
        folders = workspace.legacy.groups.map { group ->
            ExpertFolder(group.id, group.name, group.subscriptionUrl, group.profileIds)
        },
        externalProfiles = workspace.legacy.profiles.mapNotNull { profile ->
            ExternalExitProfiles.describe(profile)?.let { request ->
                ExpertExternalProfile(profile.id, request, ExternalExitProfiles.fingerprint(profile))
            }
        }
    )
}

/** Window actions may clear their own error, never acknowledge an unwritten runtime draft. */
internal fun projectedRuntimeError(snapshot: ExpertRuntimeState?): String? = snapshot?.let {
    (it.errors + it.draftErrors + listOfNotNull(it.draftPersistenceError))
        .distinct().takeIf { messages -> messages.isNotEmpty() }?.joinToString("\n")
}
