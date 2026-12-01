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
    modifier: Modifier = Modifier, folderName: String? = null,
) {
    // Imported connection strings may contain credentials. Keep drafts in memory.
    var input by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 510.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(folderName?.let { "Папка «$it»" } ?: HomeWords.NO_CONFIGS_TITLE,
                Modifier.testTag("home_no_configs"), style = MaterialTheme.typography.headlineSmall)
            Text(HomeWords.NO_CONFIGS_BODY, style = MaterialTheme.typography.bodyMedium, color = LightGuide.muted)
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Ссылка или JSON") },
                minLines = 2, maxLines = 4)
            LightGuideKey(HomeWords.ADD_CONFIG, { onImport(input) }, Modifier.fillMaxWidth(), primary = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LightGuideKey("Создать папку", { name = ""; creating = true }, Modifier.weight(1f))
                LightGuideKey("Восстановить из архива", onRestore, Modifier.weight(1f))
            }
        }
    }
    if (creating) AlertDialog(onDismissRequest = { creating = false }, title = { Text("Новая папка") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Название") }) },
        confirmButton = { LightGuideKey("Создать", { onCreateFolder(name.trim()); creating = false }, enabled = name.isNotBlank(), primary = true) },
        dismissButton = { LightGuideKey("Отмена", { creating = false }) })
}
