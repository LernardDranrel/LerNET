package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun FirstProfilePanel(
    onImport: (String) -> Unit, onCreateFolder: (String) -> Unit, onRestore: () -> Unit,
    modifier: Modifier = Modifier, folderName: String? = null, fileSlot: @Composable ((String) -> Unit) -> Unit,
) {
    // Imported connection strings may contain credentials. Keep drafts in memory.
    var input by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    val demo = remember { app.lernet.engine.site.ConnectionTape.demonstration() }
    val deck = remember { JournalTape() }
    Box(modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            InstrumentHeading(folderName?.let { "Добавить в папку «$it»" } ?: "Первый конфиг",
                modifier = Modifier.testTag("home_no_configs"))
            InstrumentPlate(fasteners = true) {
                val enter: @Composable (Modifier) -> Unit = { width ->
                    Column(width, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        InstrumentField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Ссылка или JSON") },
                            minLines = 2, maxLines = 4)
                        LightGuideKey("Проверить", { onImport(input) }, Modifier.fillMaxWidth().testTag("first_review"),
                            enabled = input.isNotBlank(), primary = true)
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 540.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Box(Modifier.weight(1f)) { fileSlot { input = it } }
                            enter(Modifier.weight(1f))
                        }
                    } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        fileSlot { input = it }
                        enter(Modifier.fillMaxWidth())
                    }
                }
            }
            InstrumentActions(listOf(
                InstrumentAction("Создать папку", { creating = true }, true, "first_folder"),
                InstrumentAction("Восстановить из архива", onRestore, true, "first_restore"),
            ))
            if (folderName == null && input.isEmpty()) TapeKey(demo, { deck.open(demo) })
        }
    }
    deck.position?.let { position ->
        androidx.compose.ui.window.Dialog(deck::close,
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.widthIn(max = 920.dp).heightIn(max = 850.dp)) {
                ConnectionTapePanel(position, deck::close, null)
            }
        }
    }
    if (creating) NameplateDialog("Новая папка", "", "Создать", { creating = false }) {
        onCreateFolder(it)
        creating = false
    }
}
