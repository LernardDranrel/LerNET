package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.config.parse.GuessedMode
import app.lernet.config.parse.ImportPlan
import app.lernet.engine.text.ImportWords

/** The destination is visible before accepting the input. Remote lists and archives own their folders. */
@Composable
fun ImportDestination(
    plan: ImportPlan?,
    selected: String?,
    folders: List<Pair<String, String>>,
    enabled: Boolean,
    choose: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val selectedName = folders.firstOrNull { it.first == selected }?.second
    val missing = selected != null && selectedName == null
    when {
        plan?.inspection?.archive == true -> Text(
            "Папки и порядок возьмём из архива.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
        plan?.inspection?.remote == true -> Text(
            "У подписки своя папка. Обычные папки останутся без изменений.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
        selected == null && folders.isEmpty() -> Unit
        else -> {
            InstrumentJackRow(
                "Куда добавить", if (missing) "Выберите папку или общий список." else "",
                selectedName ?: if (missing) "Папка недоступна" else "Без папки",
                { open = true }, Modifier.testTag("import_destination"), enabled,
                if (missing) LightGuide.problem else LightGuide.phosphor
            )
            if (open) {
                MoveProfileDialog(
                    "",
                    selected,
                    folders,
                    { open = false },
                    {
                        open = false
                        choose(it)
                    },
                    labels = DestinationLabels(title = "Куда добавить", confirmLabel = "Выбрать"),
                )
            }
        }
    }
}

@Composable
fun ImportSourceKeys(enabled: Boolean, paste: () -> Unit, file: () -> Unit, qr: () -> Unit) {
    @Composable fun button(title: String, tag: String, action: () -> Unit, modifier: Modifier) {
        InstrumentKey(action, modifier.heightIn(min = 48.dp).testTag(tag), enabled) { Text(title) }
    }
    val gap = Arrangement.spacedBy(7.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val available = maxWidth
        when {
            available >= 438.dp * scale -> Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                button(ImportWords.PASTE, "import_paste", paste, Modifier.weight(1.43f))
                button(ImportWords.FROM_FILE, "import_from_file", file, Modifier.weight(1f))
                button(ImportWords.FROM_QR, "import_from_qr", qr, Modifier.weight(1f))
            }
            else -> Column(Modifier.fillMaxWidth(), verticalArrangement = gap) {
                button(ImportWords.PASTE, "import_paste", paste, Modifier.fillMaxWidth())
                if (available >= 231.dp * scale) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
                        button(ImportWords.FROM_FILE, "import_from_file", file, Modifier.weight(1f))
                        button(ImportWords.FROM_QR, "import_from_qr", qr, Modifier.weight(1f))
                    }
                } else {
                    button(ImportWords.FROM_FILE, "import_from_file", file, Modifier.fillMaxWidth())
                    button(ImportWords.FROM_QR, "import_from_qr", qr, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Keep picker/clipboard credentials out of the text field until an explicit reveal.
 * Never ask the text renderer to lay out a multi-megabyte archive, even during the debounce. */
@Composable
fun ImportInput(
    value: String,
    enabled: Boolean,
    conceal: Boolean,
    error: Boolean,
    mode: GuessedMode?,
    change: (String) -> Unit,
    first: Boolean = false,
) {
    val large = value.length > 16_384
    var reveal by remember(conceal, large, if (conceal) value else null) { mutableStateOf(!conceal) }
    val hidden = value.isNotBlank() && (large || !reveal)
    if (!hidden) {
        InstrumentField(
            value,
            change,
            Modifier.fillMaxWidth().testTag("import_input"),
            input = FieldInput(
                enabled = enabled,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                maxLines = if (first) 4 else 6,
                minLines = if (first) 2 else 3,
            ),
            content = FieldContent(
                label = { Text(mode.inputLabel()) },
                placeholder = { Text(mode.inputExample()) },
            ),
            feedback = FieldFeedback(isError = error),
        )
    } else {
        Text(
            if (large) {
                "Большой документ · ${value.length} знаков. Проверим целиком без вывода текста на экран."
            } else {
                "Данные скрыты · ${value.length} знаков"
            },
            Modifier.fillMaxWidth().testTag("import_concealed").phosphorDisplay().padding(11.dp),
            color = LightGuide.phosphor, style = MaterialTheme.typography.bodySmall
        )
    }
    if (value.isNotEmpty()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!large && value.isNotBlank()) {
                InstrumentAuxKey(
                    { reveal = !reveal },
                    Modifier.weight(1f).testTag("import_reveal"), enabled = enabled
                ) { Text(if (hidden) "Показать" else "Скрыть") }
            }
            InstrumentAuxKey({ change("") }, Modifier.weight(1f).testTag("import_clear"), enabled = enabled) { Text("Убрать") }
        }
    }
}

private fun GuessedMode?.inputLabel(): String = when (this) {
    GuessedMode.VLESS -> "Ссылка на сервер"
    GuessedMode.JSON_URL -> "Адрес JSON"
    GuessedMode.JSON_PASTE -> "JSON"
    GuessedMode.SUBSCRIPTION -> "Адрес или список серверов"
    else -> "Ссылка или JSON"
}

private fun GuessedMode?.inputExample(): String = when (this) {
    GuessedMode.JSON_URL -> "https://…/config.json"
    GuessedMode.JSON_PASTE -> "Конфиг или один выход"
    GuessedMode.SUBSCRIPTION -> "https://…/sub"
    else -> ImportWords.INPUT_EXAMPLE
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportModeKeys(forced: GuessedMode?, enabled: Boolean, setMode: (GuessedMode?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val modes = listOf(
            null to "Авто", GuessedMode.VLESS to ImportWords.CHIP_VLESS,
            GuessedMode.JSON_PASTE to ImportWords.CHIP_JSON, GuessedMode.JSON_URL to ImportWords.CHIP_URL,
            GuessedMode.SUBSCRIPTION to ImportWords.CHIP_SUB
        )
        modes.forEach { (mode, title) ->
            InstrumentChoice(
                forced == mode, { setMode(mode) }, { Text(title) },
                Modifier.heightIn(min = 46.dp).testTag("import_" + (mode?.name?.lowercase() ?: "auto")), enabled
            )
        }
    }
}

@Composable
fun ImportName(plan: ImportPlan?, displayName: String, enabled: Boolean, setName: (String) -> Unit) {
    if (plan?.canName == false) {
        if (displayName.isNotBlank() && !plan.inspection.remote && !plan.inspection.archive) {
            Text(
                "При импорте списка каждую кассету назовём по данным из файла.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
        return
    }
    val error = displayName.any(Char::isISOControl)
    InstrumentField(
        displayName,
        setName,
        Modifier.fillMaxWidth().testTag("import_name"),
        input = FieldInput(enabled = enabled, singleLine = true),
        content = FieldContent(label = { Text(ImportWords.NAME) }),
        feedback = FieldFeedback(isError = error),
    )
    Text(
        if (error) "Уберите переносы строк и управляющие символы." else ImportWords.NAME_HINT,
        color = if (error) LightGuide.problem else LightGuide.muted, style = MaterialTheme.typography.bodySmall
    )
}

@Composable
fun DiscardImportDraft(
    title: String,
    body: String,
    stay: String,
    leave: String,
    cancel: () -> Unit,
    discard: () -> Unit,
) {
    val decision = rememberDialogDecision()
    val back = decision.once(cancel)
    InstrumentDialog(
        onDismissRequest = back,
        title = { Text(title) },
        scroll = rememberScrollState(),
        text = { Text(body) },
        confirmButton = {
            InstrumentAuxKey(decision.once(discard), Modifier.testTag("import_discard")) {
                Text(leave, color = LightGuide.problem)
            }
        },
        dismissButton = { InstrumentCommand(back, Modifier.testTag("import_stay")) { Text(stay) } },
    )
}
