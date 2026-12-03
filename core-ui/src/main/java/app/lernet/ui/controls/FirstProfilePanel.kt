package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.text.HomeWords

@Composable
fun FirstProfilePanel(
    onImport: (String) -> Unit, onCreateFolder: (String) -> Unit, onRestore: () -> Unit,
    modifier: Modifier = Modifier, folderName: String? = null, fileSlot: @Composable ((String) -> Unit) -> Unit,
) {
    // Imported connection strings may contain credentials. Keep drafts in memory.
    var input by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    Box(modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            InstrumentHeading("Начало работы", "Подключение")
            InstrumentPlate(fasteners = true) {
                Text(folderName?.let { "Добавить в папку «$it»" } ?: "Первый конфиг",
                    Modifier.testTag("home_no_configs"), style = MaterialTheme.typography.headlineSmall)
                Text("Выберите файл или вставьте ссылку на сервер.", style = MaterialTheme.typography.bodyMedium, color = LightGuide.muted)
                fileSlot { input = it }
                InstrumentField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Ссылка или JSON") },
                    minLines = 2, maxLines = 4)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    LightGuideKey("Проверить", { onImport(input) }, Modifier.widthIn(min = 128.dp).testTag("first_review"),
                        enabled = input.isNotBlank(), primary = true)
                }
            }
            InstrumentActions(listOf(
                InstrumentAction("Создать папку", { creating = true }, true, "first_folder"),
                InstrumentAction("Восстановить из архива", onRestore, true, "first_restore"),
            ))
        }
    }
    if (creating) NameplateDialog("Новая папка", "", "Создать", { creating = false }) {
        onCreateFolder(it)
        creating = false
    }
}
