package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
fun RemoveLibraryItem(title: String, name: String, detail: String, dismiss: () -> Unit,
    confirm: () -> Unit, modifier: Modifier = Modifier) {
    InstrumentDialog(onDismissRequest = dismiss, modifier = modifier, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 13.dp, vertical = 7.dp),
                color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = LightGuide.muted)
        }
    }, dismissButton = { LightGuideKey("Отмена", dismiss) }, confirmButton = {
        InstrumentCommand(confirm, Modifier.testTag("library_confirm_delete"), colors = ButtonDefaults.buttonColors(
            containerColor = LightGuide.errorContainer, contentColor = LightGuide.onErrorContainer)) { Text("Удалить") }
    })
}

@Composable
fun MoveProfileDialog(name: String, currentFolder: String?, folders: List<Pair<String, String>>,
    dismiss: () -> Unit, move: (String?) -> Unit, choosePosition: (() -> Unit)? = null) {
    var selected by rememberSaveable(currentFolder) { mutableStateOf(currentFolder) }
    var search by rememberSaveable { mutableStateOf("") }
    val visible = remember(folders, search) {
        (listOf(null to "Без папки") + folders).filter { it.second.contains(search.trim(), ignoreCase = true) }
    }
    InstrumentDialog(onDismissRequest = dismiss, title = { Text("Переместить конфиг") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 13.dp, vertical = 6.dp),
                color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium)
            InstrumentSearch(search, { search = it }, "Найти папку", Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 276.dp).selectableGroup()) {
                items(visible, key = { (id, _) -> id?.let { "folder/$it" } ?: "root" }) { (id, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 45.dp).libraryObjectSurface(selected == id)
                        .selectable(selected == id, role = Role.RadioButton) { selected = id }
                        .padding(horizontal = 9.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        LibraryMediaGlyph(folder = true)
                        Text(label, Modifier.weight(1f))
                        if (currentFolder == id) Text("Сейчас", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                    }
                }
                if (visible.isEmpty()) item { Text("Совпадений нет", Modifier.padding(8.dp), color = LightGuide.muted) }
            }
            if (choosePosition != null) InstrumentAuxKey(choosePosition) { Text("Указать место в библиотеке") }
        }
    }, confirmButton = {
        SpringCommand("Отмена", "Переместить", selected != currentFolder && (selected == null || folders.any { it.first == selected }),
            dismiss) { move(selected) }
    })
}
