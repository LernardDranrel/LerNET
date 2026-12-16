package app.lernet.engine.policy

import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.PolicyConfigAssembler.DIRECT_TAG
import app.lernet.engine.policy.PolicyConfigAssembler.IPV6_TUN_ADDRESS
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.normalized
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The persistent TUN is configured separately from each switchable policy generation. */
internal object PolicyNativeDocuments {
    fun ingress(platform: EnginePlatform, defaults: EngineDefaults, underlay: String?): JsonObject = buildJsonObject {
        put(
            "inbounds",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("type", "tun")
                        put("tag", "tun-in")
                        if (platform == EnginePlatform.WINDOWS) put("interface_name", ConfigAssembler.WINDOWS_TUN_INTERFACE)
                        put(
                            "address",
                            buildJsonArray {
                                add(JsonPrimitive(ConfigAssembler.TUN_ADDRESS))
                                add(JsonPrimitive(IPV6_TUN_ADDRESS))
                            }
                        )
                        put("mtu", defaults.tunMtu.coerceIn(1280, 9000))
                        put("stack", ConfigAssembler.TUN_STACK)
                        put("auto_route", true)
                        put("strict_route", platform == EnginePlatform.WINDOWS)
                        // Keep Windows DNS Client/NRPT/DoH selection. Queries still enter routing.
                        if (platform == EnginePlatform.WINDOWS) put("dns_mode", "disabled")
                    }
                )
            }
        )
        // Generations borrow this ingress network manager. Bind here as well as in policy options
        // so a newly installed default TUN route cannot become the physical egress interface.
        putJsonObject("route") {
            put("auto_detect_interface", platform == EnginePlatform.WINDOWS && underlay == null)
            underlay?.let { put("default_interface", it) }
        }
        putJsonObject("log") {
            put("level", "info")
            put("timestamp", true)
        }
    }

    fun manifest(
        exits: List<PolicyPhysicalExit>,
        folders: List<PolicyFolderExit>,
        guardedOwner: Boolean,
        probeSchedule: ExpertProbeSchedule,
        probeUrl: String,
    ): JsonObject = buildJsonObject {
        put("direct_tag", DIRECT_TAG)
        put("probe_url", probeUrl)
        put("require_app_attribution", guardedOwner)
        putJsonObject("health") {
            put("probe_min_interval_ms", probeSchedule.minimumIntervalMs)
            put("probe_max_interval_ms", probeSchedule.maximumIntervalMs)
            put("active_probe_timeout_ms", probeSchedule.activeTimeoutMs)
            put("failed_checks_before_recovery", probeSchedule.failedChecksBeforeRecovery)
        }
        put("exits", JsonArray(exits.map(::physical)))
        put("folders", JsonArray(folders.map { folder(it, probeSchedule) }))
    }

    private fun physical(exit: PolicyPhysicalExit): JsonObject = buildJsonObject {
        put("tag", exit.tag)
        put("profile_id", exit.profileId)
        exit.folderId?.let { put("folder_id", it) }
        put("channel_path", JsonArray(exit.channelPath.map(::JsonPrimitive)))
        put("mode", if (exit.lifecycle.coldStart) "cold" else "warm")
        put("idle_timeout_ms", exit.lifecycle.idleTimeoutMs)
        put("first_flow_timeout_ms", exit.lifecycle.firstFlowTimeoutMs)
        put("startup_timeout_ms", exit.lifecycle.startupTimeoutMs)
        put("max_pending_flows", exit.lifecycle.maxPendingFlows)
    }

    private fun folder(folder: PolicyFolderExit, probeSchedule: ExpertProbeSchedule): JsonObject = buildJsonObject {
        put("tag", folder.tag)
        put("folder_id", folder.folderId)
        put("channel_path", JsonArray(folder.channelPath.map(::JsonPrimitive)))
        put("candidate_tags", JsonArray(folder.candidateTags.map(::JsonPrimitive)))
        folder.preferredTag?.let { put("preferred_tag", it) }
        put("auto_swap", folder.policy.autoSwap)
        val selection = folder.policy.selection.normalized()
        // Native "fastest" compares candidates at admission. Only strategy "fast" can move a healthy exit.
        put("selection", if (selection == FolderSelection.LATENCY_AT_SELECTION) "fastest" else "preferred")
        when (selection) {
            FolderSelection.STABLE -> put("strategy", "stable")
            FolderSelection.PREFERRED, FolderSelection.LOWEST_LATENCY, FolderSelection.LATENCY_AT_SELECTION -> Unit
        }
        // Backups are checked always (also on mobile data), one at a time, never waking a cold exit.
        put("backup_checks", folder.candidateTags.size > 1)
        put("probe_timeout_ms", probeSchedule.candidateTimeoutMs.coerceAtMost(folder.lifecycle.firstFlowTimeoutMs))
        put("active_probe_timeout_ms", probeSchedule.activeTimeoutMs)
        put("probe_min_interval_ms", probeSchedule.minimumIntervalMs)
        put("probe_max_interval_ms", probeSchedule.maximumIntervalMs)
        put("failed_checks_before_recovery", probeSchedule.failedChecksBeforeRecovery)
        put("cooldown_ms", folder.policy.cooldownMs)
        put("health_ttl_ms", folder.policy.freshnessMs)
        put("max_pending_flows", folder.lifecycle.maxPendingFlows)
        put("first_flow_timeout_ms", folder.lifecycle.firstFlowTimeoutMs)
    }
}
