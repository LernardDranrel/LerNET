package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.HealthEndpoint.Problem

private const val PROBE_SCOPE =
    "LerNET проверяет путь через выбранный выход. Сайт видит адрес выхода. " +
        "Даже при ошибке сайта ответ по HTTPS подтверждает связь."

/** Editing an address never sends a request. Nothing, including a valid partial address, is saved on blur. */
@Composable
fun HealthEndpointEditor(saved: String, active: String? = null, save: (String) -> Unit) {
    val focus = LocalFocusManager.current
    // Do not write drafts (they might be pasted credentials) to the Activity state bundle.
    var draft by remember(saved) { mutableStateOf(saved) }
    val entry = remember(draft) { HealthEndpoint.evaluate(draft) }
    val parsed = entry.endpoint
    val error = entry.problem?.message()
    val changed = parsed != null && parsed.url != saved
    val running = remember(active) { active?.let(HealthEndpoint::saved) }
    fun commit() {
        if (changed) {
            focus.clearFocus()
            save(parsed.url)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Адрес проверки связи", style = MaterialTheme.typography.titleMedium)
        Text(
            PROBE_SCOPE,
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
        InstrumentField(
            draft, { draft = it }, Modifier.fillMaxWidth().testTag("settings_health_url"),
            label = { Text("Адрес проверки") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            placeholder = { Text("example.org/check") }, isError = error != null, validationMessage = error,
            supportingText = {
                Text(
                    error ?: when {
                        parsed?.hasQuery == true -> "Параметры будут переданы сайту. Уберите ключи и данные подписки."
                        changed -> "Проверка через HTTPS · ${parsed.host}"
                        saved == HealthEndpoint.DEFAULT -> "По умолчанию · ${parsed?.host}"
                        else -> "Сохранён · ${parsed?.host}"
                    }
                )
            }
        )
        if (running != null && running.url != saved) {
            Text(
                "В текущем сеансе по-прежнему используется ${running.host}.",
                color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
            )
        }
        if (draft != saved) {
            if (parsed != null && parsed.url != draft && changed) {
                Text(
                    parsed.url, Modifier.testTag("settings_health_preview"),
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.ink
                )
            }
            if (changed) {
                InstrumentKey(::commit, Modifier.fillMaxWidth().testTag("settings_health_save")) {
                    Text("Сохранить адрес")
                }
            }
            InstrumentAuxKey(
                {
                    draft = saved
                    focus.clearFocus()
                },
                Modifier.fillMaxWidth().testTag("settings_health_cancel")
            ) { Text("Отменить ввод") }
        }
        if (draft != HealthEndpoint.DEFAULT && saved != HealthEndpoint.DEFAULT) {
            InstrumentAuxKey(
                {
                    draft = HealthEndpoint.DEFAULT
                    focus.clearFocus()
                },
                Modifier.fillMaxWidth().testTag("settings_health_reset")
            ) { Text("Вернуть адрес по умолчанию") }
        }
        Text(
            "Новый адрес действует при следующем подключении или применении схемы Эксперта.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
}

private fun Problem.message(): String = when (this) {
    Problem.EMPTY -> "Введите домен или IP. Например, example.org/check"
    Problem.LENGTH -> "В адресе может быть до 2048 знаков."
    Problem.CHARACTER -> "Уберите пробелы, обратные косые черты и невидимые символы."
    Problem.SCHEME -> "Проверка требует HTTPS. Можно ввести только имя сайта и путь."
    Problem.CREDENTIALS -> "Уберите логин и пароль. Для проверки нужен общедоступный адрес."
    Problem.FRAGMENT -> "Уберите знак # и часть адреса после него."
    Problem.HOST -> "Проверьте имя сайта или IP. Для IPv6 нужны квадратные скобки."
    Problem.PORT -> "Укажите порт от 1 до 65535 после двоеточия или уберите двоеточие."
    Problem.PATH -> "Проверьте путь после имени сайта и коды символов после %."
}

/** The saved value can arrive asynchronously while the user is still turning the control. */
@Composable
fun RecoveryNumber(label: String, value: Int, range: IntRange, help: String, onChange: (Int) -> Unit) {
    var draft by remember(label) { mutableStateOf(value.toString()) }
    var requested by remember(label) { mutableStateOf<Int?>(null) }
    var acknowledged by remember(label) { mutableIntStateOf(value) }
    LaunchedEffect(value) {
        if (requested == value) requested = null
        if (requested == null && draft == acknowledged.toString()) draft = value.toString()
        acknowledged = value
    }
    InstrumentNumberField(
        label, draft, { draft = it }, range, hint = help, initial = value,
        trailingKeys = true, onCommit = { raw ->
            val next = raw.toIntOrNull()?.takeIf { it in range }
            if (next != null) {
                draft = next.toString()
                if (next != (requested ?: value)) {
                    requested = next
                    onChange(next)
                }
            }
        }
    )
}
