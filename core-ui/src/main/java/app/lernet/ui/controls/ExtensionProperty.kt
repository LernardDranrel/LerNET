package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.ProfileExtensions
import kotlinx.serialization.json.*

internal enum class PropertyType(val title: String) {
    TEXT("Текст"), NUMBER("Число"), FLAG("Да или нет"), STRUCTURE("JSON")
}

internal fun JsonElement.propertyType() = when {
    this !is JsonPrimitive || this == JsonNull -> PropertyType.STRUCTURE
    isString -> PropertyType.TEXT
    booleanOrNull != null -> PropertyType.FLAG
    else -> PropertyType.NUMBER
}

private val numeric = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

@Composable
internal fun ExtensionProperty(current: JsonObject, key: String?, close: () -> Unit, save: (String) -> Unit) {
    val old = key?.let { current[it] }
    val note = key == "note" && old == null
    var name by remember { mutableStateOf(key.orEmpty()) }
    var kind by remember { mutableStateOf(old?.propertyType() ?: PropertyType.TEXT) }
    var boolean by remember { mutableStateOf((old as? JsonPrimitive)?.booleanOrNull == true) }
    var raw by remember {
        mutableStateOf(when {
            old == null -> ""
            old is JsonPrimitive && old.isString -> old.content
            else -> old.toString()
        })
    }
    var deleting by remember { mutableStateOf(false) }
    val field = if (key == null) name.trim() else key
    val error = when {
        field.isEmpty() -> "Задайте имя свойства"
        key == null && field in current -> "Такое свойство уже есть"
        field in ProfileExtensions.managedKeys -> "Откройте настройки самого профиля"
        else -> null
    }
    val next = remember(kind, raw, boolean) {
        when (kind) {
            PropertyType.FLAG -> JsonPrimitive(boolean)
            PropertyType.TEXT -> JsonPrimitive(raw)
            PropertyType.NUMBER -> raw.trim().takeIf(numeric::matches)?.let { Json.parseToJsonElement(it) }
            PropertyType.STRUCTURE -> runCatching { Json.parseToJsonElement(raw) }.getOrNull()
        }
    }
    if (deleting && key != null) {
        InstrumentDialog({ deleting = false }, title = { Text("Убрать свойство?") },
            text = { Text("«" + key + "» исчезнет из черновика. Остальные свойства сохранятся.") },
            dismissButton = { InstrumentAuxKey({ deleting = false }) { Text("Отмена") } },
            confirmButton = { InstrumentCommand({ save(JsonObject(current - key).toString()) },
                Modifier.testTag("extension_remove_yes")) { Text("Убрать") } })
        return
    }
    InstrumentDialog(close, title = { Text(if (note) "Заметка на кассете" else if (key == null) "Новое свойство" else "Свойство профиля") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (key == null) InstrumentField(name, { name = it }, Modifier.fillMaxWidth().testTag("extension_name"),
                label = { Text("Имя свойства") }, singleLine = true, placeholder = { Text("Например, note") },
                isError = error != null && name.isNotEmpty(), supportingText = { if (name.isNotEmpty() && error != null) Text(error) })
            else if (!note) Text(key, style = MaterialTheme.typography.titleMedium)
            if (!note) InstrumentTabs(PropertyType.entries, kind, { it.title }, { kind = it }, tag = { "extension_" + it.name })
            if (kind == PropertyType.FLAG) InstrumentTabs(listOf(true, false), boolean, { if (it) "Да" else "Нет" },
                { boolean = it }, tag = { "extension_flag_" + it })
            else InstrumentField(raw, { raw = it }, Modifier.fillMaxWidth().testTag("extension_value"),
                label = { Text(if (note) "Текст заметки" else "Значение") }, minLines = if (kind == PropertyType.NUMBER) 1 else 3,
                maxLines = 10, isError = next == null && raw.isNotEmpty(),
                supportingText = {
                    when (kind) {
                        PropertyType.NUMBER -> Text(if (next == null && raw.isNotEmpty()) "Проверьте число. Дробная часть пишется через точку." else "Например, 2.5")
                        PropertyType.STRUCTURE -> Text(if (next == null && raw.isNotEmpty()) "Проверьте синтаксис JSON" else "Поддерживаются объекты и списки")
                        else -> Text(if (note) "Заметка попадёт в экспорт. Оставьте пароли за её пределами."
                            else "Кавычки и переносы строк сохранятся автоматически")
                    }
                })
            if (old != null) InstrumentAuxKey({ deleting = true }, Modifier.fillMaxWidth().testTag("extension_remove")) {
                Text("Убрать свойство", color = LightGuide.problem)
            }
        }
    }, dismissButton = { InstrumentAuxKey(close) { Text("Отмена") } },
        confirmButton = { InstrumentCommand({
            if (next != null) save(JsonObject(current + (field to next)).toString())
        }, Modifier.testTag("extension_apply"), enabled = error == null && next != null && (!note || raw.isNotBlank())) { Text("В черновик") } })
}
