package app.lernet.ui.controls

import app.lernet.config.model.ProfileExtensions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal enum class PropertyType(val title: String) {
    TEXT("Текст"),
    NUMBER("Число"),
    FLAG("Да или нет"),
    STRUCTURE("JSON")
}

internal fun JsonElement.propertyType() = when {
    this !is JsonPrimitive || this == JsonNull -> PropertyType.STRUCTURE
    isString -> PropertyType.TEXT
    booleanOrNull != null -> PropertyType.FLAG
    else -> PropertyType.NUMBER
}

private val numeric = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

internal fun propertyNameError(current: JsonObject, key: String?, field: String): String? = when {
    field.isEmpty() -> "Задайте имя свойства"
    key == null && field.any(Char::isISOControl) -> "Используйте имя в одну строку"
    key == null && field in current -> "Такое свойство уже есть"
    field in ProfileExtensions.managedKeys -> "Откройте настройки самого профиля"
    else -> null
}

internal fun PropertyType.parseValue(raw: String, boolean: Boolean): JsonElement? = when (this) {
    PropertyType.FLAG -> JsonPrimitive(boolean)
    PropertyType.TEXT -> JsonPrimitive(raw)
    PropertyType.NUMBER -> raw.trim().takeIf(numeric::matches)?.let(::parseProperty)
    PropertyType.STRUCTURE -> parseProperty(raw)?.takeIf { it is JsonObject || it is JsonArray || it == JsonNull }
}

private fun parseProperty(raw: String): JsonElement? = try {
    Json.parseToJsonElement(raw)
} catch (_: IllegalArgumentException) {
    null
}
