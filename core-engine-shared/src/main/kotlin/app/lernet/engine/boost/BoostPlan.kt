package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.DisplayNames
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

/** Snapshot of one selected folder. Never persist this check or poll a database on the scheduler. */
class BoostSource(
    val folderId: String,
    private val settings: FolderBoost,
    members: List<BoostMember>,
    names: Map<String, String> = emptyMap(),
) {
    private val names = DisplayNames.indexed(names.filterValues { it.isNotBlank() })
    private val exits = members.associate { it.profileId to it.outbound }

    @Volatile private var last: Pair<BoostPlan, String?>? = null

    /** Names are UI-only and bound to the exact outbounds that own these per-launch tags. */
    fun labelsFor(plan: BoostPlan): Map<String, String> {
        if (plan.folderId != folderId || names.isEmpty()) return emptyMap()
        return plan.candidates.mapNotNull { candidate ->
            names[candidate.profileId]?.takeIf { it.isNotBlank() && candidate.matches(exits[candidate.profileId]) }
                ?.let { candidate.tag to it }
        }.toMap()
    }

    fun pauseReason(plan: BoostPlan): String? {
        last?.let { if (it.first === plan) return it.second }
        val reason = when {
            folderId != plan.folderId || !settings.enabled -> OFF
            plan.automatic != null && !settings.discoversDomains ->
                "Автоопределение выключено. Переподключитесь для проверки заданных сервисов."
            plan.routes.any { installed ->
                settings.services.none { saved ->
                    val old = installed.service
                    saved.id == old.id && saved.probeUrl == old.probeUrl && saved.domains == old.domains
                }
            } -> "Список сервисов изменился. Переподключитесь, чтобы применить его."
            plan.candidates.any { !it.matches(exits[it.profileId]) } -> EXITS_CHANGED
            else -> null
        }
        last = plan to reason
        return reason
    }

    companion object {
        const val OFF = "Папка не выбрана источником или Boost выключен в её настройках."
        const val EXITS_CHANGED = "Выход изменён или удалён из папки. Проверки остановлены до переподключения с актуальными кассетами."
    }
}

/** A folder explicitly selected for this connection, with its currently saved settings. */
data class BoostRequest(
    val folderId: String,
    val settings: FolderBoost,
    val countries: Map<String, String>,
    val primaryId: String,
    val members: List<BoostMember>,
    val automaticRuleDirectory: String? = null,
    /** Include cassettes with no selected outbound, even though the compiler cannot use those as exits. */
    val folderMemberIds: Set<String> = emptySet(),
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
    val memberIds: Set<String> = emptySet(),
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
    val ordinary = JsonObject(
        root + (
            "route" to JsonObject(
                route + mapOf(
                    "rules" to without("rules", "outbound", targets),
                    "rule_set" to without("rule_set", "tag", declarations),
                )
            )
            )
    )
    return RestoredBoost(
        ordinary.toString(), null,
        BoostPause(
            plan.folderId,
            "Не удалось открыть хранилище автоматических маршрутов. Используется основной конфиг."
        )
    )
}

internal fun boostFingerprint(value: String): String {
    val hex = "0123456789abcdef"
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return buildString(bytes.size * 2) {
        for (byte in bytes) {
            append(hex[(byte.toInt() ushr 4) and 15])
            append(hex[byte.toInt() and 15])
        }
    }
}
