package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@Composable
internal fun ExtensionProperty(current: JsonObject, key: String?, close: () -> Unit, save: (String) -> Unit) {
    val old = key?.let { current[it] }
    val note = key == "note" && old == null
    var name by remember { mutableStateOf(key.orEmpty()) }
    var kind by remember { mutableStateOf(old?.propertyType() ?: PropertyType.TEXT) }
    var boolean by remember { mutableStateOf((old as? JsonPrimitive)?.booleanOrNull == true) }
    var raw by remember { mutableStateOf(propertyText(old)) }
    var deleting by remember { mutableStateOf(false) }
    val field = key ?: name.trim()
    val error = propertyNameError(current, key, field)
    val next = remember(kind, raw, boolean) { kind.parseValue(raw, boolean) }
    val ready = error == null && next != null && (!note || raw.isNotBlank())
    if (deleting && key != null) {
        RemoveProperty(key, { deleting = false }) { save(JsonObject(current - key).toString()) }
        return
    }
    InstrumentDialog(
        close, title = { Text(propertyTitle(key, note)) },
        scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PropertyHeading(key, note, name, error) { name = it }
                if (!note) PropertyKind(kind) { kind = it }
                if (kind == PropertyType.FLAG) {
                    PropertyFlag(boolean) { boolean = it }
                } else {
                    PropertyValue(kind, raw, note, next == null && raw.isNotEmpty()) { raw = it }
                }
                if (old != null) {
                    InstrumentAuxKey({ deleting = true }, Modifier.fillMaxWidth().testTag("extension_remove")) {
                        Text("Убрать свойство", color = LightGuide.problem)
                    }
                }
            }
        }, dismissButton = { InstrumentAuxKey(close, Modifier.testTag("extension_cancel")) { Text("Отмена") } },
        confirmButton = {
            InstrumentCommand(
                {
                    if (next != null) save(JsonObject(current + (field to next)).toString())
                }, Modifier.testTag("extension_apply"),
                enabled = ready
            ) { Text("В черновик") }
        }
    )
}

private fun propertyText(value: JsonElement?): String = when {
    value == null -> ""
    value is JsonPrimitive && value.isString -> value.content
    else -> value.toString()
}

private fun propertyTitle(key: String?, note: Boolean) = when {
    note -> "Заметка на кассете"
    key == null -> "Новое свойство"
    else -> "Свойство профиля"
}

@Composable
private fun PropertyFlag(boolean: Boolean, change: (Boolean) -> Unit) {
    InstrumentTabs(
        listOf(true, false),
        boolean,
        { if (it) "Да" else "Нет" },
        change,
        options = TabOptions(tag = { "extension_flag_" + it }),
    )
}

@Composable
private fun RemoveProperty(key: String, cancel: () -> Unit, remove: () -> Unit) {
    InstrumentDialog(
        cancel, title = { Text("Убрать свойство?") },
        scroll = rememberScrollState(), text = { Text("«" + key + "» исчезнет из черновика. Остальные свойства сохранятся.") },
        dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("extension_remove_cancel")) { Text("Отмена") } },
        confirmButton = {
            InstrumentCommand(
                remove,
                Modifier.testTag("extension_remove_yes")
            ) { Text("Убрать") }
        }
    )
}

@Composable
private fun PropertyName(name: String, error: String?, set: (String) -> Unit) {
    InstrumentField(
        name,
        set,
        Modifier.fillMaxWidth().testTag("extension_name"),
        input = FieldInput(singleLine = true),
        content = FieldContent(
            label = { Text("Имя свойства") },
            placeholder = { Text("Например, note") },
        ),
        feedback = FieldFeedback(
            isError = error != null && name.isNotEmpty(),
            supportingText = { if (name.isNotEmpty() && error != null) Text(error) },
        ),
    )
}

@Composable
private fun PropertyKind(kind: PropertyType, select: (PropertyType) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val split = maxWidth < 338.dp * LocalDensity.current.fontScale
        val lines = if (split) PropertyType.entries.chunked(2) else listOf(PropertyType.entries)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            lines.forEach { options ->
                InstrumentTabs(
                    options,
                    kind,
                    { it.title },
                    select,
                    options = TabOptions(tag = { "extension_" + it.name }),
                    layout = TabLayout(minKeyWidth = if (split) 80.dp else 58.dp),
                )
            }
        }
    }
}

@Composable
private fun PropertyValue(kind: PropertyType, raw: String, note: Boolean, invalid: Boolean, set: (String) -> Unit) {
    InstrumentField(
        raw,
        set,
        Modifier.fillMaxWidth().testTag("extension_value"),
        input = FieldInput(
            singleLine = kind == PropertyType.NUMBER,
            maxLines = if (kind == PropertyType.NUMBER) 1 else 10,
            minLines = if (kind == PropertyType.NUMBER) 1 else 3,
        ),
        content = FieldContent(label = { Text(if (note) "Текст заметки" else "Значение") }),
        feedback = FieldFeedback(
            isError = invalid,
            supportingText = { Text(kind.inputHint(invalid, note)) },
        ),
    )
}

private fun PropertyType.inputHint(invalid: Boolean, note: Boolean) = when (this) {
    PropertyType.NUMBER -> if (invalid) "Проверьте число. Дробная часть пишется через точку." else "Например, 2.5"
    PropertyType.STRUCTURE -> if (invalid) "Введите объект, список или null в формате JSON" else "Объект, список или null"
    else -> if (note) {
        "Заметка попадёт в экспорт. Оставьте пароли за её пределами."
    } else {
        "Кавычки и переносы строк сохранятся автоматически"
    }
}

@Composable
private fun PropertyHeading(key: String?, note: Boolean, name: String, error: String?, change: (String) -> Unit) {
    if (key == null) {
        PropertyName(name, error, change)
    } else if (!note) {
        Text(key, style = MaterialTheme.typography.titleMedium)
    }
}
