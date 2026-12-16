package app.lernet.engine.boost

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.engine.policy.HandshakeKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Local configuration only. Eligibility never implies reachability or permission to send a probe. */
enum class BoostEligibility {
    READY,
    NO_SELECTION,
    TYPE,
    DAMAGED,
    DETOUR,
    INTERFACE,
    ADDRESS,
}

/** Use the exact same predicate for explaining a folder and for constructing the native selector. */
internal class BoostExitOptions private constructor(val eligibility: BoostEligibility, val options: JsonObject? = null) {
    override fun toString() = "BoostExitOptions($eligibility)"

    companion object {
        private val eligibleTypes = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria2", "tuic", "anytls", "socks", "http")

        fun inspect(member: NormalizedOutbound?): BoostExitOptions {
            if (member == null) return BoostExitOptions(BoostEligibility.NO_SELECTION)
            val type = member.type.lowercase()
            if (type !in eligibleTypes) return BoostExitOptions(BoostEligibility.TYPE)
            val options = runCatching { Json.parseToJsonElement(member.singBoxJson) as? JsonObject }.getOrNull()
            return when {
                options == null || (options["type"] as? JsonPrimitive)?.content != type -> BoostExitOptions(BoostEligibility.DAMAGED)
                "detour" in options -> BoostExitOptions(BoostEligibility.DETOUR)
                ExternalExitProfiles.INTERFACE_FIELD in options -> BoostExitOptions(BoostEligibility.INTERFACE)
                HandshakeKey.fromOutbound(options) == null -> BoostExitOptions(BoostEligibility.ADDRESS)
                else -> BoostExitOptions(BoostEligibility.READY, options)
            }
        }
    }
}

/** A comparison against the same immutable library snapshot as the folder UI. No raw proxy fields escape. */
class BoostInventory internal constructor(
    val entries: Map<String, BoostEligibility>,
    private val saved: Map<String, String?>,
    installed: BoostInstallation?,
) {
    val eligible = entries.values.count { it == BoostEligibility.READY }
    val total = entries.size
    val primaryId = installed?.primaryId
    val active = installed?.fingerprints.orEmpty().keys
    val changed = installed?.fingerprints.orEmpty().filter { (id, before) -> saved[id] != before }.keys
    val primaryChanged = primaryId != null && primaryId in changed
    val additional = if (installed == null || installed.memberIds.isEmpty()) {
        emptySet()
    } else {
        entries.filter { (id, state) -> state == BoostEligibility.READY && id !in active }.keys
    }

    /** A different folder in the same library need not invalidate an open confirmation. */
    fun sameSelection(other: BoostInventory?): Boolean =
        other != null &&
            entries == other.entries &&
            saved == other.saved &&
            primaryId == other.primaryId &&
            active == other.active &&
            changed == other.changed

    override fun toString() = "BoostInventory($eligible/$total)"
}
