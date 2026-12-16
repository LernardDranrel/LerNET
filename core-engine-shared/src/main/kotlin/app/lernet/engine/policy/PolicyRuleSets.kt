package app.lernet.engine.policy

import app.lernet.routing.GeoRuleSets
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Only bundled, locally installed country data may enter a policy. */
internal object PolicyRuleSets {
    fun collect(conditions: List<JsonObject>, directory: String): List<JsonObject> {
        val tags = linkedSetOf<String>()
        conditions.forEach { visit(it, tags) }
        if (tags.isNotEmpty() && directory.isBlank()) throw AssemblyProblem("Не указан каталог наборов стран")
        return tags.map { localFile(directory, it) }
    }

    private fun visit(element: JsonElement, tags: MutableSet<String>) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                if (key == "rule_set") add(tags, value) else visit(value, tags)
            }
            is JsonArray -> element.forEach { visit(it, tags) }
            is JsonPrimitive -> Unit
        }
    }

    private fun add(tags: MutableSet<String>, value: JsonElement) {
        when (value) {
            is JsonArray -> value.forEach { tags += it.jsonPrimitive.content }
            is JsonPrimitive -> tags += value.content
            else -> throw AssemblyProblem("Некорректный набор стран")
        }
    }

    private fun localFile(directory: String, tag: String): JsonObject {
        if (!tag.startsWith("geoip-") || !GeoRuleSets.isBundled(tag.removePrefix("geoip-"))) {
            throw AssemblyProblem("Набор стран не поддерживается")
        }
        val file = File(directory, "$tag.srs")
        if (!file.isFile) throw AssemblyProblem("Файл набора стран отсутствует: $tag")
        return buildJsonObject {
            put("type", "local")
            put("tag", tag)
            put("format", "binary")
            put("path", file.path.replace('\\', '/'))
        }
    }
}
