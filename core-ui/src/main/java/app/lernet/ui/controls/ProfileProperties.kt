package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lernet.config.model.ProfileExtensions

enum class ProfileProperty(val screenId: String, val title: String) {
    DETAILS("profile-details", "Свойства профиля"),
    SERVER("profile-edit", "Сервер и транспорт"),
    DNS("dns-editor", "DNS профиля"),
    PREVIEW("config-preview", "Итоговая конфигурация"),
    EXTENSIONS("extensions", "Расширения профиля"),
}

@Composable
fun ProfileDirectory(open: (ProfileProperty) -> Unit, reading: (ProfileProperty) -> String) {
    InstrumentPlate {
        ProfileProperty.entries.filter { it != ProfileProperty.DETAILS }.forEach { page ->
            InstrumentJackRow(page.title, "", reading(page), { open(page) }, Modifier.testTag("profile_open_" + page.screenId))
        }
    }
}

@Composable
fun ProfileExtensionsEditor(value: String, change: (String) -> Unit) {
    val parsed = remember(value) { runCatching { ProfileExtensions.parse(value) } }
    InstrumentPlate {
        Text("Дополнительные свойства исходного JSON", style = MaterialTheme.typography.titleMedium)
        Text("Эти поля хранятся в профиле. Копирование и экспорт сохраняют их вместе с конфигом. Ядро получает значения из раздела «Итоговая конфигурация».",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        InstrumentField(value, change, Modifier.fillMaxWidth().testTag("profile_extensions_json"),
            label = { Text("Объект JSON") }, minLines = 4, maxLines = 12, isError = parsed.isFailure,
            supportingText = {
                Text(if (parsed.isSuccess) "Свойств: " + parsed.getOrThrow().size
                    else parsed.exceptionOrNull()?.takeIf { it is IllegalArgumentException && it.message?.startsWith("Эти поля") == true }?.message
                        ?: "Введите корректный объект JSON в фигурных скобках")
            })
    }
}
