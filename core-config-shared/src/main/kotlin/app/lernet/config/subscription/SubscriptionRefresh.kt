package app.lernet.config.subscription

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.parse.newId
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** What a config looked like when the subscription last wrote it, to tell the user's own edits apart. */
@Serializable
data class SubscriptionOrigin(val name: String, val hash: String)

class SubscriptionChanged : IllegalStateException("Подписка изменилась во время загрузки. Обновите её ещё раз.")
class SubscriptionInUse : IllegalStateException(DESCRIPTION) {
    companion object {
        const val DESCRIPTION = "Источник убрал работающую кассету. Обновление отложено. Смените кассету или отключитесь и обновите список."
    }
}
class RefreshInProgress : IllegalStateException("Уже обновляем эту подписку.")

/** One config of a subscription as the platform stores it now. The remote list owns it. */
data class SubscribedConfig(
    val id: String,
    val name: String,
    val outbounds: List<NormalizedOutbound>,
    val selectedOutboundId: String,
    val extensionsJson: String? = null,
    val dnsJson: String? = null,
) {
    val selectedOutbound: NormalizedOutbound? get() = outbounds.firstOrNull { it.id == selectedOutboundId } ?: outbounds.firstOrNull()
    override fun toString() = "SubscribedConfig(outbounds=${outbounds.size})"
}

/** New server data for a config that stays (same id, so its rules, folder and selection stay too). */
data class ConfigUpdate(
    val id: String,
    /** New name, or null when the remote name matches what is already stored. */
    val name: String?,
    val outbounds: List<NormalizedOutbound>,
    val selectedOutboundId: String,
    val extensionsJson: String? = null,
    val dnsJson: String? = null,
) {
    override fun toString() = "ConfigUpdate(outbounds=${outbounds.size})"
}

data class RefreshPlan(
    /** A fetch can outlive a folder. Never apply the answer to a newly imported or edited library. */
    private val before: Map<String, SubscribedConfig>,
    val updates: List<ConfigUpdate> = emptyList(),
    val adds: List<ImportedProfileDraft> = emptyList(),
    val removes: List<String> = emptyList(),
    /** Removal was skipped as a whole: the answer is much shorter than before (an error page, an expired plan). */
    val removalHeld: Boolean = false,
    val incomplete: Boolean = false,
    /** Origins of the configs that stay, by id. Added configs get theirs from [originOf] once they have an id. */
    val origins: Map<String, SubscriptionOrigin> = emptyMap(),
    val unchanged: Int = 0,
    val certificates: List<CertificateChange> = emptyList(),
) {
    val changed: Int get() = updates.size

    fun requireCurrent(configs: List<SubscribedConfig>) {
        if (configs.size != before.size || configs.any { before[it.id] != it }) throw SubscriptionChanged()
    }

    override fun toString() = "RefreshPlan(updates=${updates.size}, adds=${adds.size}, removes=${removes.size})"

    /** One line for the screen: what happened, in plain words. */
    fun summary(skippedText: String?): String = buildList {
        add(
            if (updates.isEmpty() && adds.isEmpty() && removes.isEmpty()) {
                "Подписка обновлена, изменений нет"
            } else {
                "Подписка обновлена: изменено ${updates.size}, добавлено ${adds.size}, удалено ${removes.size}"
            },
        )
        if (removalHeld) {
            add(
                if (incomplete) {
                    "часть списка не удалось прочитать, поэтому старые конфиги не удалены"
                } else {
                    "подписка вернула намного меньше серверов, чем было, поэтому старые конфиги не удалены"
                }
            )
        }
        if (updates.isNotEmpty()) add("изменения вступят в силу при следующем подключении")
        skippedText?.let(::add)
    }.joinToString(". ") { part -> part.replaceFirstChar { it.uppercaseChar() } }.trimEnd('.') + "."
}

/**
 * Plans a subscription refresh without touching storage, the same way on Android and Windows.
 * The folder mirrors the remote list: match by name+server, then name, then server; keep ids;
 * take remote name and server data; add new servers; remove gone ones (unless the answer is
 * much shorter than before — then removal is held as a whole).
 */
object SubscriptionRefresh {
    private val json = Json { ignoreUnknownKeys = true }

    fun plan(
        existing: List<SubscribedConfig>,
        fresh: List<ImportedProfileDraft>,
        origins: Map<String, SubscriptionOrigin>,
        incomplete: Boolean = false,
    ): RefreshPlan {
        val matched = ProfileMatches(existing, fresh, origins)
        val updates = mutableListOf<ConfigUpdate>()
        val certificates = mutableListOf<CertificateChange>()
        val newOrigins = mutableMapOf<String, SubscriptionOrigin>()
        var unchanged = 0
        existing.forEach { config ->
            val index = matched.index[config.id] ?: return@forEach
            val draft = fresh[index]
            val freshHash = matched.freshKeys[index]
            newOrigins[config.id] = SubscriptionOrigin(draft.name, freshHash)
            if (freshHash == matched.oldKeys[config.id] && config.sameMetadata(draft)) {
                unchanged++
                return@forEach
            }
            val (outbounds, selectedId) = retainOutboundIds(config, draft)
            certificates += CertificateChange.compare(index + 1, config, outbounds)
            updates += ConfigUpdate(
                config.id, draft.name.takeUnless { it == config.name }, outbounds, selectedId,
                draft.extensionsJson, draft.dnsJson
            )
        }

        if (existing.isNotEmpty()) {
            matched.remaining.forEach { index ->
                certificates += CertificateChange.compare(index + 1, null, fresh[index].outbounds)
            }
        }
        val gone = existing.filter { it.id !in matched.index }
        // An answer under half the old size is more likely an error page or an expired plan than a real change.
        val removalHeld = gone.isNotEmpty() && (incomplete || fresh.size * 2 < existing.size)
        val removes = if (removalHeld) emptyList() else gone.map { it.id }
        if (removalHeld) {
            gone.forEach { config -> origins[config.id]?.let { newOrigins[config.id] = it } }
        }
        return RefreshPlan(
            before = existing.associateBy { it.id },
            updates = updates,
            adds = matched.remaining.map { fresh[it] },
            removes = removes,
            removalHeld = removalHeld,
            incomplete = incomplete,
            origins = newOrigins,
            unchanged = unchanged,
            certificates = certificates.sortedBy { it.cassette },
        )
    }

    // The hash covers outbound settings. Tags, presentation and per-profile settings are stored separately.
    private fun SubscribedConfig.sameMetadata(draft: ImportedProfileDraft): Boolean =
        name == draft.name && extensionsJson == draft.extensionsJson && dnsJson == draft.dnsJson &&
            outbounds.map { it.tag } == draft.outbounds.map { it.tag }

    /** Assign each fresh row at most once, from strongest to weakest evidence. */
    private class ProfileMatches(
        private val existing: List<SubscribedConfig>,
        fresh: List<ImportedProfileDraft>,
        origins: Map<String, SubscriptionOrigin>,
    ) {
        val remaining = fresh.indices.toMutableSet()
        val index = mutableMapOf<String, Int>()
        val oldKeys = existing.associate { it.id to hashOf(it.outbounds) }
        val freshKeys = fresh.map { hashOf(it.outbounds) }

        init {
            val freshEndpoint = fresh.map {
                endpointOf(it.outbounds.firstOrNull { o -> o.id == it.selectedOutboundId } ?: it.outbounds.firstOrNull())
            }
            fun originName(config: SubscribedConfig) = origins[config.id]?.name ?: config.name
            val endpoints = existing.associate { it.id to endpointOf(it.selectedOutbound) }
            // Two credentials for the same host can be returned in reverse order. Match content first.
            pass(exact = true, key = { fresh[it].name to freshKeys[it] }) { originName(it) to oldKeys.getValue(it.id) }
            pass(key = { fresh[it].name to freshEndpoint[it] }) { originName(it) to endpoints[it.id] }
            pass(key = { fresh[it].name }) { originName(it) }
            pass(key = { freshEndpoint[it] }) { endpoints[it.id] }
        }

        private fun <K : Any> pass(exact: Boolean = false, key: (Int) -> K?, keyOfExisting: (SubscribedConfig) -> K?) {
            val candidates = remaining.groupBy(key)
            existing.filter { it.id !in index }.groupBy(keyOfExisting).forEach { (wanted, items) ->
                if (wanted == null) return@forEach
                val found = candidates[wanted] ?: return@forEach
                if (!exact && items.size > 1 && found.size > 1) return@forEach
                items.zip(found).forEach { (config, chosen) ->
                    index[config.id] = chosen
                    remaining.remove(chosen)
                }
            }
        }
    }

    /** Keep a route referring to a concrete exit attached across provider order, tag or credential changes.
     * Reserve the selected ID first. Only unique matches can claim each of the other local IDs. */
    private fun retainOutboundIds(config: SubscribedConfig, draft: ImportedProfileDraft): Pair<List<NormalizedOutbound>, String> {
        val fresh = draft.outbounds
        val old = config.outbounds
        val selected = config.selectedOutbound
        val ids = arrayOfNulls<String>(fresh.size)
        val unused = old.indices.toMutableSet()
        val open = fresh.indices.toMutableSet()
        val oldKeys = old.map { canonical(it.singBoxJson) }
        val freshKeys = fresh.map { canonical(it.singBoxJson) }
        val chosen = selectedIndex(selected, draft, freshKeys)
        if (selected != null) {
            ids[chosen] = selected.id
            unused.remove(old.indexOfFirst { it.id == selected.id })
            open.remove(chosen)
        }
        fun <K : Any> match(before: (Int) -> K?, after: (Int) -> K?) {
            val candidates = unused.groupBy(before)
            open.groupBy(after).forEach { (key, indexes) ->
                if (key == null) return@forEach
                val current = indexes.singleOrNull() ?: return@forEach
                val previous = candidates[key]?.singleOrNull() ?: return@forEach
                ids[current] = old[previous].id
                unused.remove(previous)
                open.remove(current)
            }
        }
        match({ oldKeys[it] }, { freshKeys[it] })
        match({ old[it].type to old[it].tag }, { fresh[it].type to fresh[it].tag })
        match({ endpointOf(old[it]) }, { endpointOf(fresh[it]) })
        val outbounds = fresh.mapIndexed { index, outbound -> outbound.copy(id = ids[index] ?: newId()) }
        return outbounds to outbounds[chosen].id
    }

    private fun selectedIndex(selected: NormalizedOutbound?, draft: ImportedProfileDraft, freshKeys: List<String>): Int {
        val fresh = draft.outbounds
        val selectedKey = selected?.let { canonical(it.singBoxJson) }
        val selectedEndpoint = endpointOf(selected)
        return selected?.let { target ->
            fresh.indices.singleOrNull { freshKeys[it] == selectedKey }
                ?: fresh.indices.singleOrNull { fresh[it].type == target.type && fresh[it].tag == target.tag }
                ?: selectedEndpoint?.let { endpoint -> fresh.indices.singleOrNull { endpointOf(fresh[it]) == endpoint } }
        } ?: fresh.indices.firstOrNull { fresh[it].id == draft.selectedOutboundId } ?: 0
    }

    /** Null when this address has no configs yet — the platform should do a first import instead. */
    fun planIfPresent(
        existing: List<SubscribedConfig>,
        fresh: List<ImportedProfileDraft>,
        origins: Map<String, SubscriptionOrigin>,
        incomplete: Boolean = false,
    ): RefreshPlan? = if (existing.isEmpty()) null else plan(existing, fresh, origins, incomplete)

    /** Origin to remember for a config the refresh has just added. */
    fun originOf(draft: ImportedProfileDraft): SubscriptionOrigin = SubscriptionOrigin(draft.name, hashOf(draft.outbounds))

    /** Stable fingerprint of server data: JSON with keys in order, without the outbound tag. */
    fun hashOf(outbounds: List<NormalizedOutbound>): String {
        val text = outbounds.joinToString("\n") { canonical(it.singBoxJson) }
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val digits = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val value = byte.toInt() and 255
                append(digits[value ushr 4])
                append(digits[value and 15])
            }
        }
    }

    private fun canonical(raw: String): String {
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return raw
        return sorted(element, top = true).toString()
    }

    private fun sorted(
        element: JsonElement,
        top: Boolean = false
    ): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.filterKeys { !(top && it == "tag") }.toSortedMap().mapValues { sorted(it.value) })
        is JsonArray -> JsonArray(element.map { sorted(it) })
        else -> element
    }

    private fun endpointOf(outbound: NormalizedOutbound?): String? {
        outbound ?: return null
        val obj = runCatching { json.parseToJsonElement(outbound.singBoxJson).jsonObject }.getOrNull() ?: return null
        val server = (obj["server"] as? JsonPrimitive)?.contentOrNull ?: return null
        val port = (obj["server_port"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return "${outbound.type}|${server.lowercase()}|$port"
    }
}
