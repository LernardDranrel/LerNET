package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.ProfileExtensions

enum class ProfileProperty(val screenId: String, val title: String) {
    DETAILS("profile-details", "Свойства профиля"),
    SERVER("profile-edit", "Сервер и транспорт"),
    DNS("dns-editor", "DNS профиля"),
    PREVIEW("config-preview", "Итоговая конфигурация"),
    EXTENSIONS("extensions", "Расширения профиля"),
}

fun profileReading(part: ProfileProperty, server: String, dnsPolicy: String, dnsRows: Int, validPreview: Boolean,
    extensions: String): String = when (part) {
    ProfileProperty.SERVER -> server.ifBlank { "Укажите адрес" }
    ProfileProperty.DNS -> when (dnsPolicy) {
        "PROFILE" -> "Серверов · " + dnsRows
        "UNDERLAY" -> "Сеть"
        else -> "Туннель"
    }
    ProfileProperty.PREVIEW -> if (validPreview) "Собрана" else "Проверить"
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
    fun close() { creating = false; property = null }
    if (data != null && (creating || property != null)) {
        ExtensionProperty(data, property, ::close) { close(); change(it) }
    }
    InstrumentPlate {
        Text("Дополнительные свойства", style = MaterialTheme.typography.titleMedium)
        Text("Свойства переносятся вместе с копией конфига и при экспорте. Они не меняют работу ядра. Например, здесь удобно оставить заметку о назначении кассеты.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        if (!code && data != null) {
            if (data.isEmpty()) {
                Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Пока нет свойств", color = LightGuide.ink)
                    Text("Добавьте заметку, где лучше работает эта кассета. При экспорте её увидит получатель.",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                }
                InstrumentKey({ property = "note" }, Modifier.fillMaxWidth().testTag("extension_note")) { Text("Написать заметку") }
            }
            data.entries.forEachIndexed { index, (name, entry) ->
                InstrumentJackRow(if (name == "note" && entry.propertyType() == PropertyType.TEXT) "Заметка" else name,
                    "", entry.propertyType().title, { property = name },
                    Modifier.testTag("extension_row_" + index))
            }
            InstrumentKey({ creating = true }, Modifier.fillMaxWidth().testTag("extension_add")) { Text("Добавить свойство") }
        } else InstrumentField(value, change, Modifier.fillMaxWidth().testTag("profile_extensions_json"),
            label = { Text("Объект JSON") }, minLines = 4, maxLines = 12, isError = parsed.isFailure,
            supportingText = {
                Text(if (parsed.isSuccess) "Свойств: " + parsed.getOrThrow().size
                    else parsed.exceptionOrNull()?.takeIf { it is IllegalArgumentException && it.message?.startsWith("Эти поля") == true }?.message
                        ?: "Введите корректный объект JSON в фигурных скобках")
            })
        InstrumentAuxKey({ code = !code }, Modifier.fillMaxWidth().testTag("extensions_mode"), enabled = data != null) {
            Text(if (code || data == null) "К списку свойств" else "Редактировать JSON")
        }
    }
}
