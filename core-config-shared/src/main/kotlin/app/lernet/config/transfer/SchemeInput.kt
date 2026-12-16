package app.lernet.config.transfer

import app.lernet.config.parse.ImportText
import java.io.InputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** Only these diagnostics may cross the file picker boundary. Codec exceptions can echo document text. */
enum class SchemeIssue(val label: String) {
    FORMAT("Это не файл схемы LerNET. Выберите JSON, созданный командой «Выгрузить схему»."),
    VERSION("Версия схемы отсутствует или не поддерживается."),
    ELEMENTS("Слишком много правил или каналов. Разделите схему на несколько частей."),
    WRITE("Запись черновика не подтверждена. Проверьте текущую схему перед повтором."),
    SIZE("Схема больше 8 МБ."),
    ENCODING("Файл пуст или сохранён в другой кодировке. Нужен JSON в UTF-8."),
    MALFORMED("Не удалось разобрать схему. Проверьте, что файл целый и содержит только одну схему."),
    DUPLICATE("В схеме есть повторяющиеся поля. Проверьте исходный файл."),
    CONTENT("В файле смешаны режимы или отсутствуют правила схемы."),
    LAYOUT("Некорректное положение узла или ссылка на удалённое правило."),
    RULES("Не удалось восстановить связи правил. Проверьте условия, вложенность и порядок ветвей."),
    CHANNEL("В схеме отсутствует нужный канал или канал принадлежит другой схеме."),
    EXIT("Выхода из этой схемы нет в библиотеке. Сначала добавьте соответствующую кассету или папку."),
    SCOPE("Эти правила ссылаются на другую схему. Проверьте выбранную папку, кассету и дочерние схемы."),
    DEVICE("У схемы устройства нет текущего VPN-выхода. Выберите схему папки или кассеты."),
    VPN("Выберите схему режима VPN."),
    EXPERT("Выберите схему режима «Эксперт»."),
    CHANGED("Схема изменилась во время переноса. Откройте её заново и проверьте изменения."),
}

class InvalidScheme(val issue: SchemeIssue) : IllegalArgumentException(issue.label)

internal fun schemeCheck(valid: Boolean, issue: SchemeIssue) {
    if (!valid) throw InvalidScheme(issue)
}

internal fun parseScheme(raw: String, json: Json, limit: Int): RouteScheme {
    schemeCheck(raw.length <= limit && raw.toByteArray(Charsets.UTF_8).size <= limit, SchemeIssue.SIZE)
    val source = raw.removePrefix("\uFEFF")
    val fields = countSourceFields(source)
    val element = json.parseToJsonElement(source) as? JsonObject ?: throw InvalidScheme(SchemeIssue.FORMAT)
    schemeCheck(countParsedFields(element) == fields, SchemeIssue.DUPLICATE)
    schemeCheck(element["format"] == JsonPrimitive(RouteScheme.FORMAT), SchemeIssue.FORMAT)
    schemeCheck(element["version"] == JsonPrimitive(1), SchemeIssue.VERSION)
    return json.decodeFromJsonElement<RouteScheme>(element)
}

/** A JsonObject already hid duplicate property names. Count separators outside strings before parsing
 * and compare with the resulting tree. Also bound nesting before the serializer walks the input. */
private fun countSourceFields(source: String): Int {
    var inString = false
    var escaped = false
    var depth = 0
    var fields = 0
    for (c in source) {
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
                c.code < 32 -> throw InvalidScheme(SchemeIssue.MALFORMED)
            }
        } else {
            when (c) {
                '"' -> inString = true
                ':' -> fields++
                '{', '[' -> schemeCheck(++depth <= 64, SchemeIssue.MALFORMED)
                '}', ']' -> schemeCheck(--depth >= 0, SchemeIssue.MALFORMED)
            }
        }
    }
    schemeCheck(!inString && depth == 0, SchemeIssue.MALFORMED)
    return fields
}

private fun countParsedFields(node: JsonElement): Int = when (node) {
    is JsonObject -> node.size + node.values.sumOf { countParsedFields(it) }
    is JsonArray -> node.sumOf { countParsedFields(it) }
    is JsonPrimitive -> 0
}

internal fun readSchemeText(input: InputStream, limit: Int): String = try {
    ImportText.read(input, limit)
} catch (_: ImportText.TooLarge) {
    throw InvalidScheme(SchemeIssue.SIZE)
} catch (_: ImportText.Unreadable) {
    throw InvalidScheme(SchemeIssue.ENCODING)
}
