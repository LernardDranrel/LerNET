package app.lernet.routing.policy

import app.lernet.routing.BoardShift
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Portable routing data. Display names and canvas positions never identify a destination. */
@Serializable
data class NetworkPolicy(
    val schemaVersion: Int = VERSION,
    val revision: Long = 0,
    val device: PolicyTree = PolicyTree(PolicyScope.Device),
    val trees: List<PolicyTree> = emptyList(),
    val channels: List<PolicyChannel> = emptyList(),
    val folderPolicies: List<FolderPolicy> = emptyList(),
    val profilePolicies: List<ProfileExitPolicy> = emptyList(),
    val health: PolicyHealthSettings = PolicyHealthSettings(),
    val dns: PolicyDnsSettings = PolicyDnsSettings(),
) {
    companion object {
        const val VERSION = 1
    }
}

/** Expert DNS is independent of the ordinary VPN's legacy direct DNS setting. */
@Serializable
enum class PolicyDnsMode { SYSTEM, CUSTOM }

enum class DnsIpv4PartIssue { MISSING, DIGITS, LEADING_ZERO, RANGE }

@Serializable
data class PolicyDnsSettings(
    val mode: PolicyDnsMode = PolicyDnsMode.SYSTEM,
    val server: String = "1.1.1.1",
) {
    fun isValid(): Boolean = server.length <= 64 &&
        (mode == PolicyDnsMode.SYSTEM || validServer(server))

    companion object {
        fun validServer(value: String): Boolean = validIpv4(value, unicastOnly = true)

        fun validIpv4(value: String, unicastOnly: Boolean = false): Boolean {
            val parts = value.split('.')
            return parts.size == 4 &&
                parts.withIndex().all { (index, part) ->
                    serverPartIssue(part, first = unicastOnly && index == 0) == null
                }
        }

        fun serverPartIssue(part: String, first: Boolean): DnsIpv4PartIssue? {
            if (part.isEmpty()) return DnsIpv4PartIssue.MISSING
            if (part.any { it !in '0'..'9' }) return DnsIpv4PartIssue.DIGITS
            if (part.length > 1 && part[0] == '0') return DnsIpv4PartIssue.LEADING_ZERO
            val range = if (first) 1..223 else 0..255
            val number = part.toIntOrNull()
            return if (part.length > 3 || number == null || number !in range) DnsIpv4PartIssue.RANGE else null
        }
    }
}

@Serializable
sealed interface PolicyScope {
    @Serializable
    @SerialName("device")
    data object Device : PolicyScope

    @Serializable
    @SerialName("profile")
    data class Profile(val id: String) : PolicyScope

    @Serializable
    @SerialName("folder")
    data class Folder(val id: String) : PolicyScope
}

@Serializable
data class PolicyTree(
    val scope: PolicyScope,
    val nodes: List<PolicyNode> = emptyList(),
    val defaultTarget: PolicyTarget = PolicyTarget.Direct,
    /** World coordinates. Reserved node IDs use PolicyCanvasKeys.node; positions never select a route. */
    val positions: Map<String, PolicyCanvasPoint> = emptyMap(),
)

@Serializable
data class PolicyCanvasPoint @JvmOverloads constructor(
    val x: Float,
    val y: Float,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val shift: BoardShift? = null,
) {
    // Older Android and Windows boards used different origins and axes. Keep x/y for
    // old readers, but a new pin follows its part across reordering and device changes.
    fun displacement(anchorX: Float, anchorY: Float, swapped: Boolean = false): BoardShift =
        shift ?: if (swapped) BoardShift(y - anchorY, x - anchorX) else BoardShift(x - anchorX, y - anchorY)

    fun isValid(): Boolean = x.isFinite() &&
        y.isFinite() &&
        x in -MAX_COORDINATE..MAX_COORDINATE &&
        y in -MAX_COORDINATE..MAX_COORDINATE &&
        (shift == null || (shift.x in -MAX_COORDINATE..MAX_COORDINATE && shift.y in -MAX_COORDINATE..MAX_COORDINATE))

    companion object {
        const val MAX_COORDINATE = 1_000_000f

        fun mounted(anchorX: Float, anchorY: Float, dx: Float, dy: Float, swapped: Boolean = false): PolicyCanvasPoint {
            fun coordinate(value: Float) = value.coerceIn(-MAX_COORDINATE, MAX_COORDINATE)
            return PolicyCanvasPoint(
                coordinate(anchorX + if (swapped) dy else dx),
                coordinate(anchorY + if (swapped) dx else dy), BoardShift(coordinate(dx), coordinate(dy))
            )
        }
    }
}

/** Keeps arbitrary imported node IDs distinct from the root and physical channel keys. */
object PolicyCanvasKeys {
    const val ROOT = "root"

    fun node(id: String): String = if (id == ROOT || id.startsWith("channel:") || id.startsWith("node:")) "node:$id" else id
    fun channel(id: String): String = "channel:$id"
    fun nodeId(key: String): String = if (key.startsWith("node:")) key.removePrefix("node:") else key
}

@Serializable
data class PolicyNode(
    val id: String,
    val parentId: String? = null,
    val sortIndex: Int = 0,
    val title: String = "",
    val enabled: Boolean = true,
    val conditions: RuleConditions = RuleConditions(),
    val target: PolicyTarget = PolicyTarget.Direct,
    val protected: Boolean = false,
    val redirect: DestinationRedirect? = null,
    /** Detached nodes remain editable but cannot execute. */
    val detached: Boolean = false,
    /** Last unconditional branch at this level; its children can form another complete level. */
    val otherwise: Boolean = false,
)

@Serializable
sealed interface PolicyTarget {
    @Serializable
    @SerialName("direct")
    data object Direct : PolicyTarget

    @Serializable
    @SerialName("block")
    data object Block : PolicyTarget

    /** Exit of the current profile/folder tree, not a lookup by name. */
    @Serializable
    @SerialName("current_exit")
    data object CurrentExit : PolicyTarget

    @Serializable
    @SerialName("profile")
    data class Profile(
        val id: String,
        val routeScope: PolicyScope? = null,
        val fallback: UnavailableFallback = UnavailableFallback.BLOCK,
    ) : PolicyTarget

    @Serializable
    @SerialName("folder")
    data class Folder(
        val id: String,
        val routeScope: PolicyScope? = PolicyScope.Folder(id),
        val fallback: UnavailableFallback = UnavailableFallback.BLOCK,
    ) : PolicyTarget

    @Serializable
    @SerialName("channel")
    data class Channel(val id: String) : PolicyTarget
}

@Serializable
enum class UnavailableFallback { BLOCK, DIRECT }

@Serializable
data class PolicyChannel(
    val id: String,
    val name: String,
    val owner: PolicyScope,
    val target: PolicyTarget = PolicyTarget.CurrentExit,
    val lifecycle: ExitLifecyclePolicy = ExitLifecyclePolicy(),
)

/** Destination rewriting is distinct from source address translation. */
@Serializable
data class DestinationRedirect(val address: String? = null, val port: Int? = null) {
    fun over(
        previous: DestinationRedirect?
    ): DestinationRedirect = DestinationRedirect(address ?: previous?.address, port ?: previous?.port)
}

@Serializable
enum class FolderSelection(internal val migrateToStable: Boolean = false) {
    /** The chosen profile while it works; neighbours only on failure. */
    PREFERRED,

    /**
     * Kept only so old saved policies still load. «Самый быстрый» is removed (ТСПУ / «только мёртвый»):
     * [normalized] maps it to [STABLE].
     */
    @Deprecated("Removed: use STABLE. Old files migrate via FolderSelection.normalized.")
    LOWEST_LATENCY(migrateToStable = true),

    /** «Самый стабильный»: keep a working exit; after a failure take the one with the cleanest record. */
    STABLE,

    /** Compare confirmed replies when a choice is required. A healthy selected exit stays in place. */
    LATENCY_AT_SELECTION,
}

/** «Самый быстрый» → «Самый стабильный»; other values unchanged. */
fun FolderSelection.normalized(): FolderSelection = if (migrateToStable) FolderSelection.STABLE else this

fun FolderPolicy.normalized(): FolderPolicy {
    val current = selection.normalized()
    return if (current == selection) this else copy(selection = current)
}

fun NetworkPolicy.normalizedFolderSelections(): NetworkPolicy =
    copy(folderPolicies = folderPolicies.map { it.normalized() })

@Serializable
data class FolderPolicy(
    val folderId: String,
    val selection: FolderSelection = FolderSelection.PREFERRED,
    val preferredProfileId: String? = null,
    val autoSwap: Boolean = false,
    val freshnessMs: Long = 45_000,
    val cooldownMs: Long = 30_000,
    val lifecycle: ExitLifecyclePolicy = ExitLifecyclePolicy(),
)

/** Applies only to standalone exits. Folders and final channels each own their lifecycle. */
@Serializable
data class ProfileExitPolicy(
    val profileId: String,
    val lifecycle: ExitLifecyclePolicy = ExitLifecyclePolicy(),
)

@Serializable
data class ExitLifecyclePolicy(
    val coldStart: Boolean = false,
    /** A cold exit sleeps after 30 minutes without user traffic (owner decision). */
    val idleTimeoutMs: Long = 30 * 60_000,
    val firstFlowTimeoutMs: Long = 30_000,
    val startupTimeoutMs: Long = 45_000,
    val maxPendingFlows: Int = 100,
)

/** Random active checks detect broken exits. Manual candidate checks retain their separate longer budget. */
@Serializable
data class PolicyHealthSettings(
    // Rare checks with a random spread (anti-DPI wave 1): a 3–7 s beat is visible on the wire.
    val minimumIntervalMs: Long = 20_000,
    val maximumIntervalMs: Long = 60_000,
    val activeTimeoutMs: Long = 4_000,
    val failedChecksBeforeRecovery: Int = 2,
) {
    fun isValid(): Boolean = minimumIntervalMs in 1_000..60_000 &&
        maximumIntervalMs in minimumIntervalMs..60_000 &&
        activeTimeoutMs in 1_000..15_000 &&
        failedChecksBeforeRecovery in 1..10
}

/** Inventory is supplied by repositories; the policy contains references, never credentials. */
data class PolicyInventory(
    val profileIds: Set<String>,
    val folderMembers: Map<String, List<String>>,
    val profilePlatformRequirements: Map<String, RoutePlatform> = emptyMap(),
)
