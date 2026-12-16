package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.lernet.engine.site.ConnectionTape

@Composable
fun FirstProfilePanel(
    onImport: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
    folderName: String? = null,
    leading: (@Composable () -> Unit)? = null,
    fileSlot: @Composable ((String) -> Unit) -> Unit,
) {
    // Imported connection strings may contain credentials. Keep drafts in memory.
    var input by remember { mutableStateOf("") }
    var fromFile by remember { mutableStateOf(false) }
    var revision by remember { mutableLongStateOf(0L) }
    val version = revision
    val takeFile: (String) -> Unit = { picked ->
        if (revision == version) {
            input = picked
            fromFile = true
            revision++
        }
    }
    var creating by remember { mutableStateOf(false) }
    val demo = remember { ConnectionTape.demonstration() }
    val deck = remember { JournalTape() }
    Box(
        modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState()).padding(16.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            leading?.invoke()
            InstrumentHeading(
                folderName?.let { "Добавить в папку «$it»" } ?: "Первый конфиг",
                modifier = Modifier.testTag("home_no_configs")
            )
            InstrumentPlate(fasteners = true) {
                val enter: @Composable (Modifier) -> Unit = { width ->
                    Column(width, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        ImportInput(
                            input, enabled = true, conceal = fromFile, error = false,
                            mode = null, change = {
                                input = it
                                fromFile = false
                                revision++
                            }, first = true
                        )
                        LightGuideKey(
                            "Проверить", {
                                onImport(input)
                                input = ""
                                fromFile = false
                                revision++
                            },
                            Modifier.fillMaxWidth().testTag("first_review"),
                            enabled = input.isNotBlank(), primary = true
                        )
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 540.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Box(Modifier.weight(1f)) { fileSlot(takeFile) }
                            enter(Modifier.weight(1f))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            fileSlot(takeFile)
                            enter(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            InstrumentActions(
                listOf(
                    InstrumentAction("Создать папку", { creating = true }, true, "first_folder"),
                    InstrumentAction("Восстановить из архива", onRestore, true, "first_restore"),
                )
            )
            if (folderName == null && input.isEmpty()) TapeKey(demo, { deck.open(demo) })
        }
    }
    deck.position?.let { position ->
        InstrumentWindow(
            deck::close,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(Modifier.widthIn(max = 920.dp).heightIn(max = 850.dp)) {
                ConnectionTapePanel(position, deck::close, null)
            }
        }
    }
    if (creating) {
        NameplateDialog("Новая папка", "", "Создать", { creating = false }) {
            onCreateFolder(it)
            creating = false
        }
    }
}
