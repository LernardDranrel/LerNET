package app.lernet.engine.policy

import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.PolicyConfigAssembler.DIRECT_TAG
import app.lernet.engine.policy.PolicyConfigAssembler.digest
import app.lernet.engine.policy.PolicyConfigAssembler.identity
import app.lernet.engine.policy.PolicyConfigAssembler.physicalTag
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One assembly owns exactly one tag namespace for exits and their nested outbounds. */
internal class PolicyExits(
    workspace: PolicyWorkspace,
    private val platform: EnginePlatform,
    private val options: PolicyAssemblyOptions,
    private val notes: MutableSet<String>,
) {
    private val profiles = workspace.legacy.profiles.associateBy { it.id }
    private val folders = workspace.legacy.groups.associateBy { it.id }
    private val settings = PolicyExitSettings(workspace.saved)
    private val physical = linkedMapOf<String, PolicyPhysicalExit>()
    private val folderExits = linkedMapOf<String, PolicyFolderExit>()
    private val outbounds = linkedMapOf<String, JsonObject>()
    private val outboundTagsByExit = mutableMapOf<String, Map<String, String>>()
    private val unproxiedExitTags = mutableSetOf<String>()
    private val tcpOnlyExitTags = mutableSetOf<String>()
    private val unavailable = options.unavailableProfileIds
    val exits: List<PolicyPhysicalExit> get() = physical.values.toList()
    val selectors: List<PolicyFolderExit> get() = folderExits.values.toList()
    val compiled: JsonArray get() = JsonArray(outbounds.values.toList())

    init {
        outbounds[DIRECT_TAG] = buildJsonObject {
            put("type", "direct")
            put("tag", DIRECT_TAG)
            if (platform == EnginePlatform.WINDOWS) put("lernet_system_route", true)
        }
    }

    class Resolution(val tag: String?, val profile: TransferProfile? = null, val folder: Boolean = false) {
        fun rejects(protected: Boolean): Boolean = tag == null || protected && tag == DIRECT_TAG
    }

    fun folderMembers(tag: String): List<TransferProfile> = folderExits.getValue(tag).candidateTags.map {
        profiles.getValue(physical.getValue(it).profileId)
    }

    fun isTcpOnly(tag: String): Boolean = tag in tcpOnlyExitTags
    fun mayDialDirect(tag: String?): Boolean = tag != null && tag in unproxiedExitTags
    fun mappedTag(tag: String, outbound: String): String? = outboundTagsByExit[tag]?.get(outbound)

    fun resolve(exit: PolicyExit): Resolution {
        val channelPath = exit.physicalChannelPath
        return when (val target = exit.target) {
            PolicyTarget.Direct -> Resolution(DIRECT_TAG)
            PolicyTarget.Block -> Resolution(null)
            PolicyTarget.CurrentExit, is PolicyTarget.Channel -> throw AssemblyProblem("Не раскрыта ссылка на выход схемы")
            is PolicyTarget.Profile -> {
                if (unsupportedInterface(target.id)) {
                    Resolution(null)
                } else if (target.id in unavailable) {
                    fallback(target.fallback)
                } else {
                    profile(target.id, channelPath)
                }
            }
            is PolicyTarget.Folder -> folder(target, channelPath)
        }
    }

    private fun folder(target: PolicyTarget.Folder, channelPath: List<String>): Resolution {
        val members = folders[target.id]?.profileIds ?: throw AssemblyProblem("Папка выхода удалена")
        val policy = settings.folder(target.id)
        val requested = options.folderSelections[target.id]
        if (requested != null && requested !in members) throw AssemblyProblem("Выбранный выход не принадлежит папке")
        val preferred = requested ?: policy.preferredProfileId ?: members.firstOrNull()
        if (policy.lockedToPreferred && preferred != null) {
            if (unsupportedInterface(preferred)) return Resolution(null)
            if (preferred in unavailable) return fallback(target.fallback)
        }
        if (members.size > 64) throw AssemblyProblem("В одном динамическом выходе может быть не более 64 конфигов")
        val supported = members.filterNot(::unsupportedInterface)
        val eligible = supported.filterNot { it in unavailable }
        if (eligible.isEmpty()) {
            return if (supported.isEmpty() && members.isNotEmpty()) Resolution(null) else fallback(target.fallback)
        }
        return selector(target.id, channelPath, policy, preferred, eligible)
    }

    private val FolderPolicy.lockedToPreferred: Boolean
        get() = !autoSwap && selection == FolderSelection.PREFERRED

    private fun selector(
        folderId: String,
        channelPath: List<String>,
        policy: FolderPolicy,
        preferred: String?,
        eligible: List<String>,
    ): Resolution {
        val candidates = eligible.map { requireNotNull(profile(it, channelPath, folderId).tag) }
        val tag = "folder-" + digest(identity(folderId, channelPath))
        val selected = preferred?.takeIf { it in eligible }
        val preferredTag = selected?.let { physicalTag(it, channelPath, folderId) }
        folderExits[tag] = PolicyFolderExit(
            tag, folderId, channelPath, candidates, preferredTag, policy, settings.lifecycle(channelPath.lastOrNull(), folderId, preferred),
        )
        if (candidates.any { it in unproxiedExitTags }) unproxiedExitTags += tag
        if (candidates.any { it in tcpOnlyExitTags }) tcpOnlyExitTags += tag
        outbounds[tag] = buildJsonObject {
            put("type", "selector")
            put("tag", tag)
            put("outbounds", JsonArray(candidates.map(::JsonPrimitive)))
            preferredTag?.takeIf { it in candidates }?.let { put("default", it) }
            put("interrupt_exist_connections", false)
        }
        // The native folder gate chooses on first traffic; this is never a preselected single profile.
        val dnsProfile = selected ?: eligible.first()
        return Resolution(tag, profiles[dnsProfile], folder = true)
    }

    private fun fallback(fallback: UnavailableFallback) = Resolution(if (fallback == UnavailableFallback.DIRECT) DIRECT_TAG else null)

    private fun unsupportedInterface(id: String): Boolean {
        if (platform != EnginePlatform.ANDROID) return false
        val unsupported = profiles[id]?.let(ExternalExitProfiles::platformRequirement) == RoutePlatform.WINDOWS
        if (unsupported) notes += ExternalExitProfiles.ANDROID_INTERFACE_UNSUPPORTED
        return unsupported
    }

    private fun profile(id: String, channelPath: List<String>, folderId: String? = null): Resolution {
        val profile = profiles[id] ?: throw AssemblyProblem("Конфиг выхода удалён")
        val tag = physicalTag(id, channelPath, folderId)
        if (tag in physical) return Resolution(tag, profile)
        val lifecycle = settings.lifecycle(channelPath.lastOrNull(), folderId, id)
        physical[tag] = PolicyPhysicalExit(tag, id, channelPath, lifecycle, folderId)
        val graph = PolicyOutboundGraph(profile, tag, options.defaults, notes)
        outboundTagsByExit[tag] = graph.tags
        outbounds.putAll(graph.outbounds)
        if (graph.canDialDirect) unproxiedExitTags += tag
        if (graph.tcpOnly) tcpOnlyExitTags += tag
        return Resolution(tag, profile)
    }
}
