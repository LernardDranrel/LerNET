package app.lernet.config.transfer

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.ProfileExtensions
import app.lernet.routing.BoardShift
import app.lernet.routing.ConditionCodec
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.PolicyCanvasPoint
import java.util.Locale
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Portable LerNET data. IDs are references inside the file, never database IDs on import. */
@Serializable
data class TransferBundle(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val scope: String,
    val groups: List<TransferGroup>,
    val profiles: List<TransferProfile>,
    val rules: List<TransferRule>,
    val selectedProfileId: String? = null,
    val selectedFolderId: String? = null,
) {
    override fun toString(): String = "TransferBundle(profiles=${profiles.size}, groups=${groups.size}, rules=${rules.size})"

    fun withSelection(profile: String?, folder: String?): TransferBundle {
        val selected = profile?.takeIf { id -> profiles.any { it.id == id } }
        val directory = groups.firstOrNull { it.id == folder && selected in it.profileIds }
        return copy(selectedProfileId = selected, selectedFolderId = directory?.id)
    }

    companion object {
        const val FORMAT = "lernet-transfer"
        const val VERSION = 1
    }
}

@Serializable
data class TransferGroup(
    val id: String,
    val name: String,
    val profileIds: List<String>,
    val autoSwap: Boolean = false,
    val canvasLayout: String? = null,
    /** Set when the folder is a live subscription. Absent in archives written before that. */
    val subscriptionUrl: String? = null,
    val connection: FolderConnection = FolderConnection(),
) {
    override fun toString(): String = "TransferGroup(profiles=${profileIds.size})"
}

@Serializable
data class TransferOutbound(val id: String, val tag: String, val type: String, val singBoxJson: String) {
    override fun toString(): String = "TransferOutbound(…)"
}

@Serializable
data class TransferProfile(
    val id: String,
    val name: String,
    val source: String,
    val outbounds: List<TransferOutbound>,
    val selectedOutboundId: String,
    val dnsJson: String? = null,
    val dnsPolicy: String = "UNDERLAY",
    val modeOverride: String? = null,
    val subscriptionUrl: String? = null,
    val canvasLayout: String? = null,
    val extensionsJson: String? = null,
) {
    override fun toString(): String = "TransferProfile(exits=${outbounds.size})"
}

@Serializable
data class TransferPoint @JvmOverloads constructor(
    val x: Float,
    val y: Float,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val shift: BoardShift? = null,
) {
    fun point() = PolicyCanvasPoint(x, y, shift)
}

@Serializable
data class TransferRule(
    val id: String,
    val ownerId: String,
    val parentId: String? = null,
    val enabled: Boolean = true,
    val sortIndex: Int,
    val action: String,
    val pipeName: String = "",
    val title: String = "",
    val join: String = "AND",
    val apps: List<String> = emptyList(),
    val processes: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val domainSuffixes: List<String> = emptyList(),
    val ipCidrs: List<String> = emptyList(),
    val geoip: List<String> = emptyList(),
    val blocksJson: String = "",
    val position: TransferPoint? = null,
)

object TransferCodec {
    private val validCountries = Locale.getISOCountries().toSet()

    /** Wire value for a saved branch detached from the active tree, not an actual rule id. */
    const val ORPHAN_PARENT = "orphan"
    private const val MAX_CHARS = 20_000_000
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isTransfer(raw: String): Boolean = raw.length <= MAX_CHARS &&
        runCatching {
            json.parseToJsonElement(raw).jsonObject["format"]?.jsonPrimitive?.content == TransferBundle.FORMAT
        }.getOrDefault(false)

    fun encode(bundle: TransferBundle): String {
        validate(bundle)
        val encoded = json.encodeToString(bundle)
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_CHARS) { "Архив LerNET больше 20 МБ" }
        return encoded
    }

    fun decode(raw: String): TransferBundle {
        val source = header(raw)
        return decode(source)
    }

    internal fun header(raw: String): JsonObject {
        require(raw.length <= MAX_CHARS && raw.toByteArray(Charsets.UTF_8).size <= MAX_CHARS) {
            "Архив LerNET больше 20 МБ"
        }
        return (json.parseToJsonElement(raw.removePrefix("\uFEFF")) as? JsonObject)
            ?: throw IllegalArgumentException("Для восстановления нужен архив LerNET в формате JSON")
    }

    internal fun decode(source: JsonObject): TransferBundle {
        // Defaults are useful to producers, but a regular sing-box file must never pass as an archive.
        require((source["format"] as? JsonPrimitive)?.content == TransferBundle.FORMAT) { "Это не архив LerNET" }
        require((source["version"] as? JsonPrimitive)?.intOrNull == TransferBundle.VERSION) {
            "Отсутствует или не поддерживается версия архива"
        }
        val bundle = json.decodeFromJsonElement<TransferBundle>(source)
        validate(bundle)
        return bundle
    }

    fun pointInLayout(raw: String?, ruleId: String): TransferPoint? = TransferBoard.RulePositions(TransferBoard.pointMap(raw)).point(ruleId)

    fun remapCanvasLayout(raw: String?, ruleIds: Map<String, String>): String? {
        if (raw.isNullOrBlank()) return raw
        return runCatching {
            val source = json.parseToJsonElement(raw).jsonObject
            val remapped = source.mapKeys { (key, _) -> TransferBoard.remap(key, ruleIds) }
            if (remapped == source) raw else JsonObject(remapped).toString()
        }.getOrDefault(raw)
    }

    /** A desktop archive can store rule coordinates separately from a partially populated canvas. */
    fun layoutWithPositions(raw: String?, rules: List<TransferRule>, ruleIds: Map<String, String>): String? {
        val layout = remapCanvasLayout(raw, ruleIds)
        if (rules.none { it.position != null }) return layout
        val base = if (layout.isNullOrBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { json.parseToJsonElement(layout).jsonObject }.getOrNull() ?: return layout
        }
        val result = base.toMutableMap()
        rules.forEach { rule ->
            val point = rule.position ?: return@forEach
            val key = "rule:${ruleIds.getValue(rule.id)}"
            val pin = "pin:$key"
            val value = Json.encodeToJsonElement(point)
            // Do not turn old automatic Android pixels into user pins, nor replace a newer dp pin.
            if (key !in base || "axis" !in base && pin !in base) result[key] = value
            if (pin !in base && ("axis" !in base || key !in base)) result[pin] = value
        }
        return if (result == base) layout else JsonObject(result).toString()
    }

    fun layoutFromPositions(rules: List<TransferRule>, ruleIds: Map<String, String>): String? = layoutWithPositions(null, rules, ruleIds)

    /** Missing local references also stay detached; copying must never promote them to root. */
    fun remapParentId(parentId: String?, ruleIds: Map<String, String>): String? = when (parentId) {
        null -> null
        ORPHAN_PARENT -> ORPHAN_PARENT
        else -> ruleIds[parentId] ?: ORPHAN_PARENT
    }

    fun remapOwnerIds(profileIds: Map<String, String>, groupIds: Map<String, String>): Map<String, String> =
        profileIds + groupIds.map { (old, fresh) -> "grp_$old" to "grp_$fresh" }

    fun validate(bundle: TransferBundle) {
        require(bundle.format == TransferBundle.FORMAT) { "Это не архив LerNET" }
        require(bundle.version == TransferBundle.VERSION) { "Неподдерживаемая версия архива: ${bundle.version}" }
        require(bundle.scope == "all" || bundle.scope == "group") { "Неизвестный тип архива" }
        require(bundle.groups.size <= 1_000 && bundle.profiles.size <= 10_000 && bundle.rules.size <= 100_000) {
            "Слишком много записей в архиве"
        }
        validateLibrary(bundle)
        bundle.profiles.forEachIndexed(::validateProfile)
        validateProfileOptions(bundle)
        val profileIds = bundle.profiles.mapTo(hashSetOf()) { it.id }
        val owners = validateOwners(bundle, profileIds)
        validateRules(bundle.rules, owners)
        validateSelection(bundle, profileIds)
    }

    private fun validateLibrary(bundle: TransferBundle) {
        val groupIds = bundle.groups.map { it.id }
        val profileIds = bundle.profiles.map { it.id }
        val ruleIds = bundle.rules.map { it.id }
        require(
            bundle.groups.all { group ->
                val members = group.profileIds.toSet()
                group.connection.countries.all { (id, country) -> id in members && country in validCountries }
            }
        ) { "Страна выхода должна относиться к конфигу этой папки и иметь код ISO 3166-1." }
        require(
            groupIds.size == groupIds.toSet().size && profileIds.size == profileIds.toSet().size && ruleIds.size == ruleIds.toSet().size
        ) {
            "Повторяющиеся идентификаторы в архиве"
        }
        require(bundle.groups.all { it.id.isNotBlank() && it.name.isNotBlank() }) { "Папка без названия" }
        require(
            bundle.groups.all { validSubscription(it.subscriptionUrl) } &&
                bundle.profiles.all { validSubscription(it.subscriptionUrl) }
        ) { "В архиве повреждена ссылка подписки" }
        require(bundle.groups.all { it.connection.boost.validationError() == null }) {
            "В архиве повреждены настройки сервисов Boost"
        }
    }

    private fun validSubscription(raw: String?) = raw.isNullOrBlank() ||
        (raw.startsWith("https://", ignoreCase = true) || raw.startsWith("http://", ignoreCase = true)) &&
        raw.none(Char::isISOControl) &&
        raw.toHttpUrlOrNull() != null

    private fun validateProfile(index: Int, profile: TransferProfile) {
        require(
            profile.extensionsJson == null ||
                runCatching {
                    ProfileExtensions.parse(profile.extensionsJson)
                }.isSuccess
        ) { "Проверьте дополнительные свойства конфига №${index + 1}" }
        require(profile.dnsJson == null || runCatching { json.parseToJsonElement(profile.dnsJson) is JsonObject }.getOrDefault(false)) {
            "Проверьте DNS конфига №${index + 1}"
        }
        require(
            profile.outbounds.all { outbound ->
                outbound.id.isNotBlank() &&
                    outbound.type.isNotBlank() &&
                    outbound.tag.isNotBlank() &&
                    runCatching { json.parseToJsonElement(outbound.singBoxJson) is JsonObject }.getOrDefault(false)
            }
        ) { "Проверьте параметры выхода в конфиге №${index + 1}" }
    }

    private fun validateProfileOptions(bundle: TransferBundle) {
        require(
            bundle.profiles.all { profile ->
                profile.id.isNotBlank() &&
                    profile.name.isNotBlank() &&
                    profile.outbounds.isNotEmpty() &&
                    profile.selectedOutboundId in profile.outbounds.map { it.id } &&
                    profile.outbounds.map { it.id }.distinct().size == profile.outbounds.size
            }
        ) { "Повреждён конфиг в архиве" }
        require(bundle.profiles.all { it.modeOverride == null || it.modeOverride in setOf("FULL_VPN", "PROXY") }) {
            "Неизвестный режим подключения в архиве"
        }
        // TUNNEL is the default on both platforms; «SYSTEM» is the older Windows «follow the global setting».
        val dnsPolicies = DnsPolicy.entries.map { it.name }.toSet() + "SYSTEM"
        require(bundle.profiles.all { it.dnsPolicy in dnsPolicies }) {
            "Неизвестный источник DNS в архиве"
        }
    }

    private fun validateOwners(bundle: TransferBundle, profileIds: Set<String>): Set<String> {
        require(bundle.groups.flatMap { it.profileIds }.let { it.size == it.toSet().size && it.all(profileIds::contains) }) {
            "Папка ссылается на отсутствующий или повторный конфиг"
        }
        val ownerIds = profileIds + bundle.groups.map { "grp_${it.id}" }
        require(ownerIds.size == profileIds.size + bundle.groups.size) { "Неоднозначные владельцы правил в архиве" }
        return ownerIds
    }

    private fun validateRules(rules: List<TransferRule>, ownerIds: Set<String>) {
        val ruleById = rules.associateBy { it.id }
        require(
            rules.all { rule ->
                rule.id.isNotBlank() &&
                    rule.id != ORPHAN_PARENT &&
                    rule.ownerId in ownerIds &&
                    rule.action.uppercase() in setOf("PROXY", "DIRECT", "BLOCK") &&
                    rule.join.uppercase() in setOf("AND", "OR") &&
                    (rule.position == null || rule.position.point().isValid()) &&
                    (rule.parentId == null || rule.parentId == ORPHAN_PARENT || ruleById[rule.parentId]?.ownerId == rule.ownerId)
            }
        ) { "Правило ссылается на отсутствующего владельца или родителя" }
        rules.filter { it.blocksJson.isNotBlank() }.forEach { rule ->
            require(runCatching { ConditionCodec.decodeStrict(rule.blocksJson) }.isSuccess) {
                "Повреждены блоки условий правила в архиве"
            }
        }
        RouteTree.hierarchyError(rules, { it.id }, { it.parentId })?.let {
            throw IllegalArgumentException(it.message)
        }
    }

    private fun validateSelection(bundle: TransferBundle, profileIds: Set<String>) {
        require(bundle.selectedProfileId == null || bundle.selectedProfileId in profileIds) { "Выбранный конфиг отсутствует" }
        require(
            bundle.selectedFolderId == null ||
                bundle.groups.any {
                    it.id == bundle.selectedFolderId && bundle.selectedProfileId in it.profileIds
                }
        ) { "Выбранный выход должен принадлежать выбранной папке" }
        if (bundle.scope == "group") {
            require(bundle.groups.size == 1 && bundle.profiles.size == bundle.groups.single().profileIds.size) {
                "Архив папки должен содержать одну папку и её конфиги"
            }
        }
    }
}
