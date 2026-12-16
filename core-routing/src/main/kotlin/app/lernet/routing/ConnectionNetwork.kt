package app.lernet.routing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Match the operating system's physical uplink. Empty optional fields impose no constraint. */
@Serializable
data class ConnectionNetworkSelector(
    val transport: String,
    val ssid: String = "",
    val adapter: String = "",
    val profile: String = "",
    val simSlot: Int? = null,
    val subscription: String = "",
    val adapterName: String = "",
    val profileName: String = "",
    val subscriptionName: String = "",
) {
    private fun validId(id: String) = id.isEmpty() || (id.trim().trim('{', '}').isNotBlank() && !id.any(Char::isISOControl))

    private fun wifiFieldsValid() = ssid.toByteArray(Charsets.UTF_8).size <= 32 &&
        !ssid.any(Char::isISOControl) &&
        adapter.isEmpty() &&
        profile.isEmpty() &&
        simSlot == null &&
        subscription.isEmpty()

    fun valid(): Boolean {
        if (!validId(adapter) || !validId(profile) || !validId(subscription)) return false
        return when (transport) {
            "wifi" -> wifiFieldsValid()
            "ethernet" -> ssid.isEmpty() && simSlot == null && subscription.isEmpty()
            "cellular" -> ssid.isEmpty() && adapter.isEmpty() && profile.isEmpty() && (simSlot == null || simSlot > 0)
            else -> false
        }
    }

    fun matches(facts: ConnectionNetworkFacts): Boolean = valid() &&
        transport == facts.transport &&
        (ssid.isEmpty() || ssid == facts.ssid) &&
        (
            adapter.isEmpty() ||
                adapter == facts.adapter ||
                (
                    guid.matches(adapter.trim('{', '}')) &&
                        adapter.trim('{', '}').equals(facts.adapter.trim('{', '}'), ignoreCase = true)
                    )
            ) &&
        (
            profile.isEmpty() ||
                (facts.profile.isNotEmpty() && profile.trim('{', '}').equals(facts.profile.trim('{', '}'), ignoreCase = true))
            ) &&
        (simSlot == null || simSlot == facts.simSlot) &&
        (subscription.isEmpty() || subscription == facts.subscription)

    fun caption(): String = when (transport) {
        "wifi" -> listOfNotNull("Wi-Fi", ssid.ifEmpty { null })
        "ethernet" -> listOfNotNull("Ethernet", identity(adapter, adapterName), identity(profile, profileName))
        "cellular" -> listOfNotNull("Мобильная сеть", identity(subscription, subscriptionName), simSlot?.let { "Слот SIM $it" })
        else -> listOf("Сеть неизвестна")
    }.distinct().joinToString(" · ")

    private fun identity(id: String, name: String): String? =
        id.takeIf { it.isNotBlank() }?.let { ConnectionNetworkChoice(it, name).title }

    fun runtimeJson(): JsonObject = buildJsonObject {
        put("transport", transport)
        if (ssid.isNotEmpty()) put("ssid", ssid)
        if (adapter.isNotEmpty()) put("adapter", adapter)
        if (profile.isNotEmpty()) put("profile", profile)
        if (simSlot != null) put("sim_slot", simSlot)
        if (subscription.isNotEmpty()) put("subscription", subscription)
    }

    companion object {
        const val FIELD = "lernet_network"
        private val guid = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        private val keys = setOf("transport", "ssid", "adapter", "profile", "sim_slot", "subscription")

        fun fromRuntime(value: JsonObject): ConnectionNetworkSelector? {
            if (value.keys.any { it !in keys }) return null
            if (value.any { (key, v) -> key != "sim_slot" && (v !is JsonPrimitive || !v.isString || v.content.isEmpty()) }) return null
            fun field(key: String) = (value[key] as? JsonPrimitive)?.content.orEmpty()
            val slot = observedSlot(value["sim_slot"])
            if ("sim_slot" in value && slot == null) return null
            return ConnectionNetworkSelector(
                field("transport"), field("ssid"), field("adapter"), field("profile"),
                slot, field("subscription")
            ).takeIf { it.valid() }
        }
    }
}

/** Empty or redacted identities stay unknown, even when other networks are visible. */
@Serializable
data class ConnectionNetworkFacts(
    val transport: String = "",
    val ssid: String = "",
    val adapter: String = "",
    val profile: String = "",
    val simSlot: Int? = null,
    val subscription: String = "",
    val adapterName: String = "",
    val profileName: String = "",
    val subscriptionName: String = "",
) {
    /** Bind a rule to the card, if known. A packet observation instead retains both card and slot. */
    fun asObservation(): ConnectionNetworkSelector = asSelector().copy(simSlot = simSlot)

    fun asSelector(): ConnectionNetworkSelector = when (transport) {
        "wifi" -> ConnectionNetworkSelector(transport, ssid = ssid)
        "ethernet" -> ConnectionNetworkSelector(
            transport, adapter = adapter, profile = profile,
            adapterName = if (adapter.isEmpty()) "" else adapterName,
            profileName = if (profile.isEmpty()) "" else profileName
        )
        "cellular" -> ConnectionNetworkSelector(
            transport, subscription = subscription,
            subscriptionName = if (subscription.isEmpty()) "" else subscriptionName,
            simSlot = simSlot.takeIf { subscription.isEmpty() }
        )
        else -> ConnectionNetworkSelector("")
    }

    companion object {
        /** A missing observation in an older history record differs from an observed, unidentified uplink. */
        fun fromNative(raw: JsonElement?): ConnectionNetworkFacts? {
            if (raw !is JsonObject) return null
            fun field(key: String) = (raw[key] as? JsonPrimitive)?.takeIf { it.isString && !it.content.any(Char::isISOControl) }
                ?.content?.take(256).orEmpty()
            return ConnectionNetworkFacts(
                field("transport"), field("ssid"), field("adapter"), field("profile"),
                observedSlot(raw["sim_slot"]), field("subscription"),
                field("name"), field("profile_name"), field("subscription_name")
            )
        }
    }
}

private fun observedSlot(value: JsonElement?): Int? =
    (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }

data class ConnectionNetworkChoice(val id: String, val label: String) {
    val shortId: String get() = if (id.length <= 12) id else "…" + id.takeLast(8)
    val title: String get() = if (label.isBlank() || label == id) shortId else label
}

data class ConnectionNetworkInventory(
    val current: ConnectionNetworkFacts = ConnectionNetworkFacts(),
    val adapters: List<ConnectionNetworkChoice> = emptyList(),
    val profiles: List<ConnectionNetworkChoice> = emptyList(),
    val subscriptions: List<ConnectionNetworkChoice> = emptyList(),
    val identityHint: String = "",
    val accessHints: Map<String, String> = emptyMap(),
)
