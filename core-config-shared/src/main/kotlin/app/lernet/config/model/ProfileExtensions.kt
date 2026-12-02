package app.lernet.config.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Source-level properties kept in archives and copies, independently of the executable configuration. */
object ProfileExtensions {
    val managedKeys = setOf("outbounds", "dns", "name", "tag")

    fun fromSource(source: JsonElement): String? {
        val root = source as? JsonObject ?: return null
        if (root["outbounds"] !is JsonArray) return null
        return JsonObject(root.filterKeys { it !in managedKeys }).takeIf { it.isNotEmpty() }?.toString()
    }

    fun parse(input: String): JsonObject {
        val value = Json.parseToJsonElement(input) as? JsonObject ?: error("Введите объект JSON в фигурных скобках")
        val reserved = value.keys.intersect(managedKeys)
        require(reserved.isEmpty()) { "Эти поля редактируются в свойствах профиля: " + reserved.sorted().joinToString() }
        return value
    }

    fun stored(input: String): String? = parse(input).takeIf { it.isNotEmpty() }?.toString()
}
