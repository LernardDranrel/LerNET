package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.ProfileExtensions
import kotlinx.serialization.json.JsonObject

private const val PROPERTIES_SCOPE =
    "Свойства переносятся вместе с копией конфига и при экспорте. Они не меняют работу ядра. " +
        "Например, здесь удобно оставить заметку о назначении кассеты."

enum class ProfileProperty(val screenId: String, val title: String) {
    DETAILS("profile-details", "Свойства профиля"),
    SERVER("profile-edit", "Сервер и транспорт"),
    DNS("dns-editor", "DNS профиля"),
    PREVIEW("config-preview", "Итоговая конфигурация"),
    EXTENSIONS("extensions", "Расширения профиля"),
}

fun profileReading(
    part: ProfileProperty,
    server: String,
    dnsPolicy: String,
    dnsRows: Int,
    validPreview: Boolean,
    extensions: String,
    previewPending: Boolean = false
): String = when (part) {
    ProfileProperty.SERVER -> server.ifBlank { "Укажите адрес" }
    ProfileProperty.DNS -> when (dnsPolicy) {
        "PROFILE" -> "Серверов · " + dnsRows
        "UNDERLAY" -> "Сеть"
        else -> "Туннель"
    }
    ProfileProperty.PREVIEW -> if (previewPending) {
        "Сборка…"
    } else if (validPreview) {
        "Собрана"
    } else {
        "Проверить"
    }
    ProfileProperty.EXTENSIONS -> runCatching { ProfileExtensions.parse(extensions).size }
        .fold({ if (it == 0) "Нет" else it.toString() }, { "Ошибка" })
    ProfileProperty.DETAILS -> ""
}

@Composable
fun ProfileDirectory(open: (ProfileProperty) -> Unit, reading: (ProfileProperty) -> String) {
    InstrumentPlate(fasteners = true) {
        ProfileProperty.entries.filter { it != ProfileProperty.DETAILS }.forEach { page ->
            val hint = when (page) {
                ProfileProperty.SERVER -> "Адрес, порт и параметры соединения"
                ProfileProperty.DNS -> "Кто будет искать адреса сайтов"
                ProfileProperty.PREVIEW -> "Проверить значения перед запуском"
                ProfileProperty.EXTENSIONS -> "Свойства для копий и экспорта"
                ProfileProperty.DETAILS -> ""
            }
            InstrumentJackRow(page.title, hint, reading(page), { open(page) }, Modifier.testTag("profile_open_" + page.screenId))
            if (page != ProfileProperty.EXTENSIONS) PrintedDivider()
        }
    }
}

@Composable
fun ProfileExtensionsEditor(value: String, change: (String) -> Unit) {
    val parsed = remember(value) { runCatching { ProfileExtensions.parse(value) } }
    val data = parsed.getOrNull()
    var code by remember { mutableStateOf(data == null) }
    var property by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    fun close() {
        creating = false
        property = null
    }
    if (data != null && (creating || property != null)) {
        ExtensionProperty(data, property, ::close) {
            close()
            change(it)
        }
    }
    InstrumentPlate {
        Text("Дополнительные свойства", style = MaterialTheme.typography.titleMedium)
        Text(
            PROPERTIES_SCOPE,
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
        if (!code && data != null) {
            if (data.isEmpty()) {
                Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Пока нет свойств", color = LightGuide.ink)
                    Text(
                        "Добавьте заметку, где лучше работает эта кассета. При экспорте её увидит получатель.",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                    )
                }
                InstrumentKey({ property = "note" }, Modifier.fillMaxWidth().testTag("extension_note")) { Text("Написать заметку") }
            }
            PropertyDirectory(data) { property = it }
            InstrumentKey({ creating = true }, Modifier.fillMaxWidth().testTag("extension_add")) { Text("Добавить свойство") }
        } else {
            InstrumentField(
                value,
                change,
                Modifier.fillMaxWidth().testTag("profile_extensions_json"),
                input = FieldInput(maxLines = 12, minLines = 4),
                content = FieldContent(label = { Text("Объект JSON") }),
                feedback = FieldFeedback(
                    isError = parsed.isFailure,
                    supportingText = {
                        Text(
                            if (parsed.isSuccess) {
                                "Свойств: " + parsed.getOrThrow().size
                            } else {
                                parsed.exceptionOrNull()?.takeIf {
                                    it is IllegalArgumentException && it.message?.startsWith("Эти поля") == true
                                }?.message
                                    ?: "Введите корректный объект JSON в фигурных скобках"
                            }
                        )
                    },
                ),
            )
        }
        InstrumentAuxKey({ code = !code }, Modifier.fillMaxWidth().testTag("extensions_mode"), enabled = data != null) {
            Text(if (code || data == null) "К списку свойств" else "Редактировать JSON")
        }
    }
}

private fun propertyName(name: String, kind: PropertyType): String {
    if (name == "note" && kind == PropertyType.TEXT) return "Заметка"
    val label = name.take(96).map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
    return label.ifEmpty { "Без названия" } + if (name.length > 96) "…" else ""
}

@Composable
private fun PropertyDirectory(data: JsonObject, choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val entries = remember(data) { data.entries.toList() }

    @Composable fun field(index: Int) {
        val (name, entry) = entries[index]
        val kind = entry.propertyType()
        InstrumentJackRow(
            propertyName(name, kind), "", kind.title, {
                open = false
                choose(name)
            },
            Modifier.testTag("extension_row_" + index)
        )
    }
    if (entries.size <= 8) {
        entries.indices.forEach { field(it) }
        return
    }
    InstrumentJackRow(
        "Свойств · " + data.size, "Поиск по названию", "Открыть", { open = true },
        Modifier.testTag("extension_list")
    )
    if (!open) return
    var query by remember { mutableStateOf("") }
    val matching = remember(entries, query) {
        val text = query.trim()
        entries.indices.filter { index ->
            val item = entries[index]
            text.isEmpty() ||
                item.key.contains(text, ignoreCase = true) ||
                item.key == "note" &&
                propertyName(item.key, item.value.propertyType()).contains(text, ignoreCase = true)
        }
    }
    val close = { open = false }
    InstrumentDialog(close, title = { Text("Свойства · " + matching.size) }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentSearch(
                query, { query = it }, "Название свойства", Modifier.fillMaxWidth(),
                wellHeight = 46.dp, inputModifier = Modifier.testTag("extension_search")
            )
            key(query) {
                DialogList(
                    Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp)
                        .testTag("extension_rows"),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (matching.isEmpty()) item { Text("Совпадений нет", color = LightGuide.muted) }
                    items(matching.size, key = { matching[it] }) { field(matching[it]) }
                }
            }
        }
    }, confirmButton = { InstrumentAuxKey(close, Modifier.testTag("extension_list_close")) { Text("Назад") } })
}
