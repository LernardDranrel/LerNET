package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.policy.HandshakeKey
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class BoostMember(val profileId: String, val outbound: NormalizedOutbound)

/** A folder explicitly selected for this connection, with its currently saved settings. */
data class BoostRequest(
    val folderId: String,
    val settings: FolderBoost,
    val countries: Map<String, String>,
    val primaryId: String,
    val members: List<BoostMember>,
    val automaticRuleDirectory: String? = null,
)

@Serializable
data class BoostPause(val folderId: String, val reason: String)

@Serializable
data class BoostCandidate(
    val profileId: String,
    val tag: String,
    val country: String?,
    val fingerprint: String,
    val handshake: HandshakeKey?,
) {
    fun matches(outbound: NormalizedOutbound?): Boolean =
        outbound != null && boostFingerprint(outbound.singBoxJson) == fingerprint
}

@Serializable
data class BoostServiceRoute(val service: BoostService, val selector: String)

@Serializable
data class BoostAutoExit(val outboundTag: String, val ruleSet: String, val file: String)

@Serializable
data class BoostAutoPlan(val ordinaryTag: String, val exits: List<BoostAutoExit>)

/** Tags are unique to the assembled connection, so a delayed switch cannot address a new selector. */
@Serializable
data class BoostPlan(
    val folderId: String,
    val routes: List<BoostServiceRoute>,
    val candidates: List<BoostCandidate>,
    val blockedTag: String,
    val preferSameCountry: Boolean,
    val automatic: BoostAutoPlan? = null,
) {
    val primary: BoostCandidate get() = candidates.first()

    /** A restored native config starts with a clean routing table for newly detected domains. */
    fun prepareAutomaticRoutes(): Boolean = BoostAutoRoutes.initialize(automatic)
}

class RestoredBoost internal constructor(val json: String, val plan: BoostPlan?, val pause: BoostPause?)

/** Storage for optional Boost must never prevent an otherwise valid stored session from resuming. */
fun prepareRestoredBoost(compiled: String, plan: BoostPlan?, pause: BoostPause?): RestoredBoost {
    val automatic = plan?.automatic ?: return RestoredBoost(compiled, plan, pause)
    if (plan.prepareAutomaticRoutes()) return RestoredBoost(compiled, plan, pause)
    val exits = automatic.exits.mapTo(HashSet()) { it.outboundTag }
    val declarations = automatic.exits.mapTo(HashSet()) { it.ruleSet }
    val targets = exits + plan.routes.map { it.selector }
    val root = Json.parseToJsonElement(compiled).jsonObject
    val route = root.getValue("route").jsonObject
    fun without(key: String, field: String, values: Set<String>) = JsonArray(
        (route[key] as? JsonArray).orEmpty().filterNot { it.jsonObject[field]?.jsonPrimitive?.content in values },
    )
    val ordinary = JsonObject(root + ("route" to JsonObject(route + mapOf(
        "rules" to without("rules", "outbound", targets),
        "rule_set" to without("rule_set", "tag", declarations),
    ))))
    return RestoredBoost(ordinary.toString(), null, BoostPause(plan.folderId,
        "Не удалось открыть хранилище автоматических маршрутов. Используется основной конфиг."))
}

internal fun boostFingerprint(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
